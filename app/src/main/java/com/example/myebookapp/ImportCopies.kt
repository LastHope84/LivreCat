package com.example.myebookapp

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File

/**
 * Keeps a user-visible copy of files added with Add File or opened from another
 * app. The library keeps using the private working copy; this is a convenience
 * copy the user can find in Downloads/MyEbookApp.
 */
object ImportCopies {
    private const val FOLDER = "MyEbookApp"
    private val UNSAFE_SEGMENT = Regex("[\\\\/:*?\"<>|\\x00-\\x1F]")

    /**
     * Saves a convenience copy in Downloads/MyEbookApp. [folderParts] adds
     * subfolders below that, so books extracted from a ZIP bundle keep their
     * archive folder (and any nested folders) instead of landing loose.
     */
    fun save(context: Context, source: File, folderParts: List<String> = emptyList()): Boolean = runCatching {
        val folder = folderParts.mapNotNull { raw ->
            UNSAFE_SEGMENT.replace(raw, "_").trim().takeIf { it.isNotEmpty() && it != "." && it != ".." }
        }.joinToString("/")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveToDownloads(context, source, folder)
        } else {
            saveToExternalFiles(context, source, folder)
        }
    }.getOrDefault(false)

    private fun saveToDownloads(context: Context, source: File, folder: String): Boolean {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER" + if (folder.isEmpty()) "" else "/$folder"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, source.name)
            put(MediaStore.Downloads.MIME_TYPE, mimeType(source.name))
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().buffered().use { it.copyTo(out) }
            } ?: error("No output stream")
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                null,
                null
            )
            true
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    }

    // Android 9 has no MediaStore Downloads collection; use the app's external
    // folder, which needs no permission and is visible to file managers there.
    private fun saveToExternalFiles(context: Context, source: File, folder: String): Boolean {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return false
        val dir = (if (folder.isEmpty()) File(base, FOLDER) else File(File(base, FOLDER), folder)).apply { mkdirs() }
        var target = File(dir, source.name)
        val stem = source.name.substringBeforeLast('.')
        val extension = source.name.substringAfterLast('.', "")
        var index = 2
        while (target.exists()) {
            target = File(dir, if (extension.isEmpty()) "${stem}_$index" else "${stem}_$index.$extension")
            index++
        }
        source.inputStream().buffered().use { input ->
            target.outputStream().buffered().use { input.copyTo(it) }
        }
        return target.isFile && target.length() == source.length()
    }

    private fun mimeType(name: String): String =
        MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
}
