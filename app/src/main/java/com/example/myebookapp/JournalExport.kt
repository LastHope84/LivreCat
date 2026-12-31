package com.example.myebookapp

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Exports the reading journal two ways: a plain CSV for the data (title,
 * rating, notes, quotes) and a small keepsake PDF with one warm paper page per
 * book and its cover.
 */
internal object JournalExport {
    private fun safeName(raw: String): String {
        val cleaned = raw.map { ch -> if (ch.isLetterOrDigit() || ch in " -_.,()[]") ch else '_' }.joinToString("").trim()
        return cleaned.ifBlank { "reading-journal" }.take(70)
    }

    private suspend fun writeExport(context: Context, suggestedName: String, write: (File) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, suggestedName)
        write(file)
        runCatching { ImportCopies.save(context, file) }
        file
    }

    private fun startShare(context: Context, file: File, mime: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, file.name, uri)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }

    private suspend fun loadJournal(context: Context, dao: BookDao): Pair<List<BookEntity>, Map<Long, List<QuoteEntity>>> = withContext(Dispatchers.IO) {
        val showConverted = context.getSharedPreferences("library_visibility", Context.MODE_PRIVATE)
            .getBoolean("show_converted_originals", false)
        val hiddenSources = if (showConverted) emptySet() else dao.getAllConversionLinksOnce().map { it.sourceBookId }.toSet()
        val books = dao.getAllBooksOnce()
            .filter { it.inJournal && it.id !in hiddenSources }
            .sortedBy { it.title.lowercase(Locale.ROOT) }
        books to dao.getAllQuotesOnce().groupBy { it.bookId }
    }

    internal fun journalCsv(books: List<BookEntity>, quotesByBook: Map<Long, List<QuoteEntity>>): String {
        val rows = ArrayList<List<String>>()
        rows += listOf("Title", "Author", "Rating", "Status", "Progress %", "Notes", "Thoughts & opinions", "Favorite quotes")
        for (book in books) {
            val quotes = quotesByBook[book.id].orEmpty()
            rows += listOf(
                book.title,
                book.author,
                if (book.rating > 0) book.rating.toString() else "",
                journalStatusLabel(book),
                displayedProgressPercent(book).toString(),
                book.journalNotes.orEmpty(),
                book.journalOpinion.orEmpty(),
                quotes.joinToString(" | ") { quote ->
                    val base = "\u201C${quote.text.replace('"', '\'')}\u201D"
                    if (!quote.note.isNullOrBlank()) "$base — note: ${quote.note}" else base
                }
            )
        }
        return rows.joinToString("\r\n") { row -> row.joinToString(",") { csvCell(it) } } + "\r\n"
    }

    private fun csvCell(raw: String): String {
        val escaped = raw.replace("\"", "\"\"")
        return if (raw.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"$escaped\"" else escaped
    }

    suspend fun shareCsv(context: Context, dao: BookDao) {
        val (books, quotesByBook) = loadJournal(context, dao)
        val content = "\uFEFF" + journalCsv(books, quotesByBook)
        val file = writeExport(context, "reading-journal-${NotesFormat.todayIso()}.csv") { it.writeText(content, Charsets.UTF_8) }
        withContext(Dispatchers.Main) { startShare(context, file, "text/csv", "Share reading journal (CSV)") }
    }

    suspend fun sharePdf(context: Context, dao: BookDao, darkPaper: Boolean = false) {
        val (books, quotesByBook) = loadJournal(context, dao)
        val name = if (darkPaper) "reading-journal-dark-${NotesFormat.todayIso()}.pdf" else "reading-journal-${NotesFormat.todayIso()}.pdf"
        val file = writeExport(context, name) { output ->
            val doc = buildPdf(books, quotesByBook, darkPaper)
            try {
                FileOutputStream(output).use { out -> doc.writeTo(out) }
            } finally {
                doc.close()
            }
        }
        val chooser = if (darkPaper) "Share reading journal (dark PDF)" else "Share reading journal (PDF)"
        withContext(Dispatchers.Main) { startShare(context, file, "application/pdf", chooser) }
    }

    // ---- PDF keepsake ----

    private data class PdfPalette(
        val ink: Int,
        val muted: Int,
        val amber: Int,
        val paper: Int,
        val frame: Int,
        val placeholder: Int,
        val shadow: Int,
        val footer: Int,
        val label: Int
    )

    private val CREAM_PALETTE = PdfPalette(
        ink = 0xFF332C24.toInt(),
        muted = 0xFF7C6F5E.toInt(),
        amber = 0xFFD97706.toInt(),
        paper = 0xFFFBF6EA.toInt(),
        frame = 0xFFE3D7C0.toInt(),
        placeholder = 0xFFF0E7D5.toInt(),
        shadow = 0x22000000,
        footer = 0xFF8A7D6B.toInt(),
        label = 0xFF9C8E7A.toInt()
    )

    private val DARK_PALETTE = PdfPalette(
        ink = 0xFFF5EBDC.toInt(),
        muted = 0xFFB3A18B.toInt(),
        amber = 0xFFF59E0B.toInt(),
        paper = 0xFF1C1917.toInt(),
        frame = 0xFF3D342A.toInt(),
        placeholder = 0xFF2C251F.toInt(),
        shadow = 0x55000000,
        footer = 0xFFA69783.toInt(),
        label = 0xFFB7A892.toInt()
    )

    private fun buildPdf(books: List<BookEntity>, quotesByBook: Map<Long, List<QuoteEntity>>, darkPaper: Boolean = false): PdfDocument {
        val pal = if (darkPaper) DARK_PALETTE else CREAM_PALETTE
        val doc = PdfDocument()
        val writer = PdfWriter(doc, 420, 595, pal)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); textSize = 19f; color = pal.ink
        }
        val authorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SERIF; textSize = 11.5f; color = pal.muted }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9.5f; color = pal.muted }
        val starsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SERIF; textSize = 16f; color = pal.amber }
        val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); textSize = 13f; color = pal.ink
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL); textSize = 10.5f; color = pal.ink
        }
        val quotePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC); textSize = 10.5f; color = pal.ink
        }
        val faintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC); textSize = 10f; color = pal.muted
        }
        val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL; color = pal.placeholder
        }
        val placeholderText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); textSize = 9f; color = pal.muted; textAlign = Paint.Align.CENTER
        }
        val shadowPaint = Paint().apply { color = pal.shadow }

        for (book in books) {
            val label = "Reading journal  ·  ${book.title.take(64)}"
            writer.start(label)
            val top = writer.y
            val coverLeft = 32f
            val coverWidth = 104f
            val coverHeight = 150f
            val canvas = writer.activeCanvas
            if (canvas != null) {
                canvas.drawRoundRect(
                    RectF(coverLeft + 3f, top + 3f, coverLeft + coverWidth + 3f, top + coverHeight + 3f),
                    4f, 4f, shadowPaint
                )
                val cover = loadCover(book.coverPath, (coverWidth * 3).toInt(), (coverHeight * 3).toInt())
                if (cover != null) {
                    val dest = RectF(coverLeft, top, coverLeft + coverWidth, top + coverHeight)
                    canvas.drawBitmap(cover, centerCropRect(cover, coverWidth / coverHeight), dest, Paint(Paint.FILTER_BITMAP_FLAG))
                    cover.recycle()
                } else {
                    canvas.drawRoundRect(RectF(coverLeft, top, coverLeft + coverWidth, top + coverHeight), 4f, 4f, placeholderPaint)
                    canvas.drawText("NO COVER", coverLeft + coverWidth / 2f, top + coverHeight / 2f + 3f, placeholderText)
                }
            }

            val colX = coverLeft + coverWidth + 18f
            val colWidth = (420f - 32f) - colX
            var cy = top
            cy = writer.drawBlockAt(book.title, titlePaint, colX, colWidth, cy, 22f, maxLines = 4)
            cy += 2f
            cy = writer.drawBlockAt(book.author.ifBlank { "Unknown" }, authorPaint, colX, colWidth, cy, 14.5f, maxLines = 2)
            cy += 4f
            cy = writer.drawBlockAt(journalStatusLabel(book), metaPaint, colX, colWidth, cy, 13f, maxLines = 1)
            cy += 4f
            val starLine = if (book.rating > 0) "★".repeat(book.rating) + "☆".repeat(5 - book.rating) else "Not rated yet"
            cy = writer.drawBlockAt(starLine, if (book.rating > 0) starsPaint else metaPaint, colX, colWidth, cy, 20f, maxLines = 1)

            writer.setY(maxOf(top + coverHeight, cy) + 16f)

            writer.ensureRoom(48f)
            writer.paragraph("Notes", headingPaint, 18f, spaceAfter = 3f)
            val notes = book.journalNotes.orEmpty().trim()
            if (notes.isEmpty()) {
                writer.paragraph("No notes yet.", faintPaint, 14f, spaceAfter = 12f)
            } else {
                writer.paragraph(notes, bodyPaint, 14.5f, spaceAfter = 12f)
            }

            writer.ensureRoom(48f)
            writer.paragraph("Thoughts & opinions", headingPaint, 18f, spaceAfter = 3f)
            val opinion = book.journalOpinion.orEmpty().trim()
            if (opinion.isEmpty()) {
                writer.paragraph("No thoughts yet.", faintPaint, 14f, spaceAfter = 12f)
            } else {
                writer.paragraph(opinion, bodyPaint, 14.5f, spaceAfter = 12f)
            }

            val quotes = quotesByBook[book.id].orEmpty()
            if (quotes.isNotEmpty()) {
                writer.ensureRoom(48f)
                writer.paragraph("Favorite quotes", headingPaint, 18f, spaceAfter = 4f)
                for (quote in quotes) {
                    var line = "\u201C${quote.text}\u201D"
                    if (!quote.note.isNullOrBlank()) line += " — ${quote.note}"
                    writer.paragraph(line, quotePaint, 14f, indent = 6f, spaceAfter = 6f)
                }
            } else if (notes.isEmpty() && opinion.isEmpty() && book.rating == 0) {
                writer.space(4f)
                writer.paragraph("An empty page, waiting for your thoughts.", faintPaint, 14f, spaceAfter = 6f)
            }
        }
        writer.finish()
        return doc
    }

    private class PdfWriter(private val doc: PdfDocument, private val pageWidth: Int, private val pageHeight: Int, private val pal: PdfPalette) {
        private var page: PdfDocument.Page? = null
        private var canvas: Canvas? = null
        private var pageNumber = 0
        private var continuation = ""
        val margin = 32f
        val contentWidth get() = pageWidth - margin * 2
        private val contentBottom get() = pageHeight - 44f
        var y = margin
            private set
        val activeCanvas: Canvas? get() = canvas

        private val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pal.footer; textSize = 8.5f; textAlign = Paint.Align.CENTER
        }
        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.1f; color = pal.frame
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pal.label; textSize = 8.5f
        }

        fun start(label: String) {
            closePage()
            continuation = label
            val p = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, ++pageNumber).create())
            page = p
            val c = p.canvas
            canvas = c
            c.drawColor(pal.paper)
            c.drawRoundRect(RectF(14f, 14f, pageWidth - 14f, pageHeight - 14f), 12f, 12f, framePaint)
            c.drawText(label, margin, margin + 2f, labelPaint)
            y = margin + 20f
        }

        private fun closePage() {
            val c = canvas
            val p = page
            if (c != null && p != null) {
                c.drawText(pageNumber.toString(), pageWidth / 2f, pageHeight - 22f, footerPaint)
                doc.finishPage(p)
            }
            page = null
            canvas = null
        }

        fun finish() { closePage() }

        private fun ensure(height: Float) {
            if (canvas == null || y + height > contentBottom) start(continuation)
        }

        fun ensureRoom(height: Float) = ensure(height)
        fun space(amount: Float) { y += amount }
        fun setY(value: Float) { y = value }

        private fun wrap(text: String, paint: Paint, width: Float): List<String> {
            val out = ArrayList<String>()
            for (paragraph in text.split('\n')) {
                if (paragraph.isBlank()) { out += ""; continue }
                var rest = paragraph.trimEnd()
                while (rest.isNotEmpty()) {
                    val fit = paint.breakText(rest, true, width, null).coerceAtLeast(1)
                    var cut = fit
                    if (cut < rest.length) {
                        val space = rest.lastIndexOf(' ', cut - 1)
                        if (space > 0) cut = space
                    }
                    out += rest.substring(0, cut).trimEnd()
                    rest = rest.substring(cut).trimStart()
                }
            }
            return out
        }

        fun drawBlockAt(text: String, paint: Paint, x: Float, width: Float, startY: Float, lineHeight: Float, maxLines: Int = 0): Float {
            val c = canvas ?: return startY
            val lines = wrap(text, paint, width).let { if (maxLines > 0) it.take(maxLines) else it }
            var yy = startY
            for (line in lines) {
                c.drawText(line, x, yy - paint.fontMetrics.ascent, paint)
                yy += lineHeight
            }
            return yy
        }

        fun paragraph(
            text: String,
            paint: Paint,
            lineHeight: Float,
            x: Float = margin,
            width: Float = contentWidth,
            spaceAfter: Float = 0f,
            indent: Float = 0f
        ) {
            val lines = wrap(text, paint, width - indent)
            for (line in lines) {
                ensure(lineHeight)
                val c = canvas ?: return
                c.drawText(line, x + indent, y - paint.fontMetrics.ascent, paint)
                y += lineHeight
            }
            y += spaceAfter
        }
    }

    private fun loadCover(path: String?, targetWidth: Int, targetHeight: Int): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= targetWidth && bounds.outHeight / (sample * 2) >= targetHeight) sample *= 2
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    private fun centerCropRect(bitmap: Bitmap, targetAspect: Float): Rect {
        val width = bitmap.width
        val height = bitmap.height
        val aspect = width.toFloat() / height
        return if (aspect > targetAspect) {
            val cropWidth = (height * targetAspect).toInt().coerceAtLeast(1)
            val left = (width - cropWidth) / 2
            Rect(left, 0, left + cropWidth, height)
        } else {
            val cropHeight = (width / targetAspect).toInt().coerceAtLeast(1)
            val top = (height - cropHeight) / 2
            Rect(0, top, width, top + cropHeight)
        }
    }
}