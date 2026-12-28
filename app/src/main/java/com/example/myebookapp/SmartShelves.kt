package com.example.myebookapp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A saved filter that behaves like a shelf without moving any book.
 * Empty/null criteria are ignored, so a smart shelf can be as narrow as
 * "Unread · EPUB · series: X" or as broad as one tag.
 */
data class SmartShelf(
    val id: String,
    val name: String,
    val status: String? = null,
    val format: String? = null,
    val series: String? = null,
    val tag: String? = null,
    val query: String? = null
) {
    val isEmptyCriteria: Boolean
        get() = status.isNullOrBlank() && format.isNullOrBlank() && series.isNullOrBlank() &&
            tag.isNullOrBlank() && query.isNullOrBlank()

    fun summary(): String {
        val parts = ArrayList<String>()
        status?.takeIf { it.isNotBlank() }?.let { parts += SmartShelves.statusLabel(it) }
        format?.takeIf { it.isNotBlank() }?.let { parts += it }
        series?.takeIf { it.isNotBlank() }?.let { parts += "series: $it" }
        tag?.takeIf { it.isNotBlank() }?.let { parts += "tag: $it" }
        query?.takeIf { it.isNotBlank() }?.let { parts += "\"$it\"" }
        return parts.joinToString(" · ").ifBlank { "All books" }
    }
}

internal object SmartShelves {
    private const val PREF = "smart_shelves_v1"
    private const val KEY = "shelves"

    val STATUS_OPTIONS: List<Pair<String, String>> = listOf(
        "" to "Any",
        "NEW" to "Unread",
        "TBR" to "To Read",
        "READING" to "Reading",
        "FINISHED" to "Finished"
    )
    val FORMAT_OPTIONS: List<Pair<String, String>> = listOf(
        "" to "Any",
        "EPUB" to "EPUB",
        "PDF" to "PDF",
        "MOBI" to "MOBI",
        "AZW3" to "AZW3",
        "CBZ" to "CBZ",
        "CBR" to "CBR"
    )

    fun statusLabel(status: String?): String =
        STATUS_OPTIONS.firstOrNull { it.first == status }?.second ?: status.orEmpty()

    fun newId(): String = UUID.randomUUID().toString()

    fun load(context: Context): List<SmartShelf> = runCatching {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val array = JSONArray(raw)
        val result = ArrayList<SmartShelf>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
            val name = obj.optString("name").takeIf { it.isNotBlank() } ?: continue
            fun opt(key: String): String? = obj.optString(key).takeIf { it.isNotBlank() }
            result += SmartShelf(
                id = id,
                name = name,
                status = opt("status"),
                format = opt("format"),
                series = opt("series"),
                tag = opt("tag"),
                query = opt("query")
            )
        }
        result
    }.getOrDefault(emptyList())

    fun save(context: Context, shelves: List<SmartShelf>) {
        val array = JSONArray()
        for (shelf in shelves) {
            array.put(JSONObject().apply {
                put("id", shelf.id)
                put("name", shelf.name)
                shelf.status?.takeIf { it.isNotBlank() }?.let { put("status", it) }
                shelf.format?.takeIf { it.isNotBlank() }?.let { put("format", it) }
                shelf.series?.takeIf { it.isNotBlank() }?.let { put("series", it) }
                shelf.tag?.takeIf { it.isNotBlank() }?.let { put("tag", it) }
                shelf.query?.takeIf { it.isNotBlank() }?.let { put("query", it) }
            })
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }

    /** Adds a new shelf, or updates an existing one in place without changing its position. */
    fun add(context: Context, shelf: SmartShelf): List<SmartShelf> {
        val current = load(context)
        val index = current.indexOfFirst { it.id == shelf.id }
        return if (index >= 0) {
            current.toMutableList().also { it[index] = shelf }
        } else {
            current + shelf
        }
    }

    fun remove(context: Context, id: String): List<SmartShelf> =
        load(context).filter { it.id != id }
}
