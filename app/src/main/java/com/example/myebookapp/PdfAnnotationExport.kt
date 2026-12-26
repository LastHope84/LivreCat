package com.example.myebookapp

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Writes a copy of a PDF with the app's annotations drawn into the page content
 * streams. The original file is never changed: the annotated copy is what Share
 * and Send to Kindle use. Page rotation, crop boxes and existing vector text
 * stay intact because annotations are appended rather than rasterised.
 */
internal object PdfAnnotationExport {
    private const val ELLIPSE_KAPPA = 0.5522848f

    fun export(
        context: Context,
        source: File,
        annotations: List<PdfAnnotation>,
        destination: File
    ): Boolean = runCatching {
        if (annotations.isEmpty()) {
            source.copyTo(destination, overwrite = true)
            return@runCatching true
        }
        PDFBoxResourceLoader.init(context.applicationContext)
        val tempDir = File(context.cacheDir, "pdfbox").apply { mkdirs() }
        val document = PDDocument.load(
            source,
            MemoryUsageSetting.setupMixed(32L * 1024 * 1024).setTempDir(tempDir)
        )
        try {
            val byPage = annotations.groupBy { it.pageIndex }
            val font = if (annotations.any { it.payload is PdfAnnotationPayload.TextBox }) {
                loadFont(context, document)
            } else null
            for ((pageIndex, pageAnnotations) in byPage) {
                if (pageIndex !in 0 until document.numberOfPages) continue
                drawPage(document, document.getPage(pageIndex), pageAnnotations, font)
            }
            destination.parentFile?.mkdirs()
            document.save(destination)
        } finally {
            runCatching { document.close() }
        }
        true
    }.getOrDefault(false)

    private fun drawPage(
        document: PDDocument,
        page: PDPage,
        annotations: List<PdfAnnotation>,
        font: PDFont?
    ) {
        val map = PageMap(page)
        PDPageContentStream(
            document,
            page,
            PDPageContentStream.AppendMode.APPEND,
            true,
            true
        ).use { stream ->
            stream.saveGraphicsState()
            stream.setLineJoinStyle(1)
            stream.setLineCapStyle(1)
            for (annotation in annotations) {
                stream.saveGraphicsState()
                val graphics = PDExtendedGraphicsState()
                graphics.setStrokingAlphaConstant(annotation.opacity.coerceIn(0f, 1f))
                graphics.setNonStrokingAlphaConstant(annotation.opacity.coerceIn(0f, 1f))
                stream.setGraphicsStateParameters(graphics)
                val r = (annotation.color shr 16) and 0xFF
                val g = (annotation.color shr 8) and 0xFF
                val b = annotation.color and 0xFF
                stream.setStrokingColor(r, g, b)
                stream.setNonStrokingColor(r, g, b)
                when (val payload = annotation.payload) {
                    is PdfAnnotationPayload.Strokes -> drawStrokes(stream, map, annotation, payload)
                    is PdfAnnotationPayload.Shape -> drawShape(stream, map, annotation, payload)
                    is PdfAnnotationPayload.TextBox -> if (font != null) {
                        drawText(stream, map, annotation, payload, font)
                    }
                }
                stream.restoreGraphicsState()
            }
            stream.restoreGraphicsState()
        }
    }

    private fun drawStrokes(
        stream: PDPageContentStream,
        map: PageMap,
        annotation: PdfAnnotation,
        payload: PdfAnnotationPayload.Strokes
    ) {
        stream.setLineWidth(annotation.width * map.unit)
        for (path in payload.paths) {
            if (path.isEmpty()) continue
            val first = map.toUser(path.first())
            stream.moveTo(first.first, first.second)
            if (path.size == 1) {
                // A single tap should still leave a dot.
                val dot = max(annotation.width * map.unit * 0.5f, 0.5f)
                stream.lineTo(first.first + dot, first.second)
            } else {
                for (point in path.drop(1)) {
                    val user = map.toUser(point)
                    stream.lineTo(user.first, user.second)
                }
            }
            stream.stroke()
        }
    }

    private fun drawShape(
        stream: PDPageContentStream,
        map: PageMap,
        annotation: PdfAnnotation,
        payload: PdfAnnotationPayload.Shape
    ) {
        val width = annotation.width * map.unit
        stream.setLineWidth(width)
        val left = min(payload.x1, payload.x2)
        val right = max(payload.x1, payload.x2)
        val top = min(payload.y1, payload.y2)
        val bottom = max(payload.y1, payload.y2)
        when (annotation.kind) {
            PdfAnnotationKind.RECT -> {
                val corners = listOf(
                    PdfPoint(left, top),
                    PdfPoint(right, top),
                    PdfPoint(right, bottom),
                    PdfPoint(left, bottom)
                ).map { map.toUser(it) }
                stream.moveTo(corners[0].first, corners[0].second)
                for (corner in corners.drop(1)) stream.lineTo(corner.first, corner.second)
                stream.closeAndStroke()
            }
            PdfAnnotationKind.ELLIPSE -> {
                val center = map.toUser(PdfPoint((left + right) * 0.5f, (top + bottom) * 0.5f))
                val edge = map.toUser(PdfPoint(right, bottom))
                val rx = abs(edge.first - center.first)
                val ry = abs(edge.second - center.second)
                if (rx > 0.2f && ry > 0.2f) {
                    val kx = rx * ELLIPSE_KAPPA
                    val ky = ry * ELLIPSE_KAPPA
                    val cx = center.first
                    val cy = center.second
                    stream.moveTo(cx + rx, cy)
                    stream.curveTo(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry)
                    stream.curveTo(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy)
                    stream.curveTo(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry)
                    stream.curveTo(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy)
                    stream.closeAndStroke()
                }
            }
            PdfAnnotationKind.ARROW -> {
                val start = map.toUser(PdfPoint(payload.x1, payload.y1))
                val end = map.toUser(PdfPoint(payload.x2, payload.y2))
                val dx = end.first - start.first
                val dy = end.second - start.second
                val length = hypot(dx, dy)
                if (length < 0.2f) return
                stream.moveTo(start.first, start.second)
                stream.lineTo(end.first, end.second)
                stream.stroke()
                val head = min(length * 0.22f, max(width * 4f, map.unit * 0.035f))
                val angle = atan2(dy.toDouble(), dx.toDouble())
                val spread = Math.toRadians(30.0)
                val ax = end.first - head * cos(angle - spread).toFloat()
                val ay = end.second - head * sin(angle - spread).toFloat()
                val bx = end.first - head * cos(angle + spread).toFloat()
                val by = end.second - head * sin(angle + spread).toFloat()
                stream.moveTo(ax, ay)
                stream.lineTo(end.first, end.second)
                stream.lineTo(bx, by)
                stream.stroke()
            }
            else -> Unit
        }
    }

    private fun drawText(
        stream: PDPageContentStream,
        map: PageMap,
        annotation: PdfAnnotation,
        payload: PdfAnnotationPayload.TextBox,
        font: PDFont
    ) {
        val fontSize = annotation.width * map.unit
        if (fontSize <= 0.1f) return
        val anchor = map.toUser(PdfPoint(payload.x, payload.y))
        // Stored rotation is clockwise in the base display; the page's own
        // /Rotate turns content clockwise too, so undo that for PDF user space.
        val theta = Math.toRadians((map.rotation - payload.rotation * 90).toDouble())
        val sinT = sin(theta).toFloat()
        val cosT = cos(theta).toFloat()
        val lineHeight = fontSize * 1.25f
        val firstBaseline = fontSize * 0.82f
        val lines = payload.text.split('\n')
        stream.beginText()
        stream.setFont(font, fontSize)
        for ((index, raw) in lines.withIndex()) {
            val line = safeText(font, raw)
            if (line.isEmpty()) continue
            val localY = -(firstBaseline + index * lineHeight)
            val lineX = anchor.first - sinT * localY
            val lineY = anchor.second + cosT * localY
            stream.setTextMatrix(Matrix.getRotateInstance(theta, lineX, lineY))
            stream.showText(line)
        }
        stream.endText()
    }

    private fun safeText(font: PDFont, text: String): String {
        if (text.isEmpty()) return text
        val result = StringBuilder()
        var i = 0
        while (i < text.length) {
            val codePoint = text.codePointAt(i)
            val piece = String(Character.toChars(codePoint))
            i += Character.charCount(codePoint)
            val supported = runCatching { font.getStringWidth(piece) }.isSuccess
            result.append(if (supported) piece else "?")
        }
        return result.toString()
    }

    private fun loadFont(context: Context, document: PDDocument): PDFont {
        PDFBoxResourceLoader.init(context.applicationContext)
        val candidates = listOf(
            "/system/fonts/Roboto-Regular.ttf",
            "/system/fonts/NotoSans-Regular.ttf",
            "/system/fonts/DroidSans.ttf"
        )
        for (path in candidates) {
            val file = File(path)
            if (!file.isFile) continue
            try {
                return PDType0Font.load(document, file)
            } catch (_: Exception) {
                // Try the next installed font.
            }
        }
        val assets = listOf(
            "readium/readium-css/fonts/iAWriterDuospace-Regular.ttf",
            "readium/fonts/OpenDyslexic-Regular.otf"
        )
        for (name in assets) {
            try {
                context.assets.open(name).use { input ->
                    return PDType0Font.load(document, input)
                }
            } catch (_: Exception) {
                // Try the next bundled font.
            }
        }
        return PDType1Font.HELVETICA
    }

    private class PageMap(page: PDPage) {
        private val crop = page.cropBox ?: page.mediaBox
        private val llx: Float = crop.lowerLeftX
        private val lly: Float = crop.lowerLeftY
        val rotation: Int = ((page.rotation % 360) + 360) % 360
        private val width: Float = crop.width
        private val height: Float = crop.height
        val unit: Float = min(width, height).coerceAtLeast(1f)

        fun toUser(point: PdfPoint): Pair<Float, Float> {
            // Stored coordinates are in the base display orientation, after the
            // page's own /Rotate. Undo that rotation first, then map top-left
            // points into PDF's bottom-left user space.
            val unrotated = when (rotation) {
                90 -> PdfPoint(point.y, 1f - point.x)
                180 -> PdfPoint(1f - point.x, 1f - point.y)
                270 -> PdfPoint(1f - point.y, point.x)
                else -> point
            }
            val x = llx + unrotated.x * width
            val y = lly + (1f - unrotated.y) * height
            return x to y
        }
    }
}
