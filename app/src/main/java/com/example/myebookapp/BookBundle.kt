package com.example.myebookapp

import java.util.Locale

/**
 * Pure rules for a ZIP archive that holds several books. The archive becomes a
 * custom shelf named after the ZIP, and each book becomes an ordinary library
 * entry; this object only decides what counts as a bundle entry and builds safe
 * relative paths for extracted files and their Downloads copies.
 */
internal object BookBundle {
    const val MAX_EPUB_BYTES = 4L * 1024 * 1024 * 1024
    const val MAX_TOTAL_BYTES = 16L * 1024 * 1024 * 1024
    const val MIN_FREE_SPACE_BYTES = 128L * 1024 * 1024

    private val UNSAFE = Regex("[\\\\/:*?\"<>|\\x00-\\x1F]")
    // Android and browsers rename a second download of the same file
    // "Name (1).zip"; that should still find the shelf made by the first copy.
    private val DUPLICATE_SUFFIX = Regex("\\s*\\(\\d+\\)$")
    private val BOOK_EXTENSIONS = setOf("epub", "pdf", "cbz", "cbr", "mobi", "azw3", "azw", "prc")

    fun shelfName(fileName: String): String = fileName.substringBeforeLast('.').trim()
        .replace(Regex("\\s+"), " ")
        .take(80)
        .ifBlank { "Imported archive" }

    /** The shelf name without a downloaded-duplicate suffix such as " (1)". */
    fun baseShelfName(shelfName: String): String =
        DUPLICATE_SUFFIX.replace(shelfName, "").trim().ifBlank { shelfName }

    /** A folder-safe form of a shelf name, for app storage and Downloads. */
    fun folderForShelf(shelfName: String): String = UNSAFE.replace(shelfName, "_")
        .trim('.', ' ')
        .ifBlank { "archive" }

    /** A folder-safe form of [shelfName] for app storage and Downloads. */
    fun folderName(fileName: String): String = folderForShelf(shelfName(fileName))

    /** The file name of a shared shelf archive, named after the shelf. */
    fun zipName(shelfName: String): String = folderForShelf(shelfName) + ".zip"

    /**
     * Normalized relative path pieces for a ZIP entry, or empty for hidden
     * files, macOS metadata and anything trying to climb out of the target
     * folder with "..".
     */
    fun safeRelativeParts(rawName: String): List<String> {
        val normalized = rawName.replace('\\', '/').trimStart('/')
        if (normalized.isEmpty()) return emptyList()
        val rawParts = normalized.split('/').filter { it.isNotBlank() }
        if (rawParts.isEmpty()) return emptyList()
        if (rawParts.first().equals("__MACOSX", ignoreCase = true)) return emptyList()
        if (rawParts.any { it == "." || it == ".." || it.startsWith(".") }) return emptyList()
        return rawParts.map { segment ->
            UNSAFE.replace(segment, "_").trim().ifBlank { "_" }
        }
    }

    private fun entriesWith(names: List<String>, accepted: Set<String>): List<String> = names.mapNotNull { raw ->
        val normalized = raw.replace('\\', '/').trimStart('/')
        val parts = safeRelativeParts(normalized)
        if (parts.isEmpty()) return@mapNotNull null
        if (parts.last().substringAfterLast('.', "").lowercase(Locale.ROOT) !in accepted) return@mapNotNull null
        parts.joinToString("/")
    }

    /** Normalized EPUB entries in a ZIP, in archive order. */
    fun epubEntries(names: List<String>): List<String> = entriesWith(names, setOf("epub"))

    /** Normalized supported book entries (EPUB, PDF, comics, MOBI/AZW3) in a ZIP, in archive order. */
    fun bookEntries(names: List<String>): List<String> = entriesWith(names, BOOK_EXTENSIONS)

    /** A safe entry name for a book inside a shared shelf archive. */
    fun zipEntryName(fileName: String, title: String, format: String): String {
        val extension = format.lowercase(Locale.ROOT).ifBlank { "book" }
        var name = fileName.trim().replace(UNSAFE, "_").trim('.', ' ')
        if (name.isBlank()) name = title.trim().replace(UNSAFE, "_").trim('.', ' ')
        if (name.isBlank()) name = "book"
        if (!name.contains('.')) name = "$name.$extension"
        return name
    }

    /** Adds a numeric suffix when two books in a shared archive have the same name. */
    fun uniqueZipEntryName(candidate: String, used: MutableSet<String>): String {
        var name = candidate
        var index = 2
        while (!used.add(name.lowercase(Locale.ROOT))) {
            val base = candidate.substringBeforeLast('.')
            val ext = candidate.substringAfterLast('.', "")
            name = if (ext.isNotEmpty()) "${base}_$index.$ext" else "${base}_$index"
            index++
        }
        return name
    }

    /** The relative folder under Downloads/MyEbookApp for an extracted EPUB. */
    fun downloadsFolder(archiveFolder: String, parts: List<String>): List<String> {
        if (parts.size <= 1) return listOf(archiveFolder)
        return listOf(archiveFolder) + parts.dropLast(1)
    }

    /**
     * Null while an EPUB of [epubBytes] and a running total of [totalBytes]
     * still fit; otherwise the message to show. The fixed ceilings are only a
     * guard against absurdly large archives; the real limit is the device's
     * free space, keeping [MIN_FREE_SPACE_BYTES] in reserve.
     */
    fun extractionError(epubBytes: Long, totalBytes: Long, usableBytes: Long): String? = when {
        epubBytes > MAX_EPUB_BYTES ->
            "One of the EPUB files is too large to extract from this ZIP archive."
        totalBytes > MAX_TOTAL_BYTES ->
            "This ZIP archive is too large to extract."
        usableBytes <= MIN_FREE_SPACE_BYTES || totalBytes > usableBytes - MIN_FREE_SPACE_BYTES ->
            "Not enough free space to extract this ZIP archive. Free up some space and try again."
        else -> null
    }
}
