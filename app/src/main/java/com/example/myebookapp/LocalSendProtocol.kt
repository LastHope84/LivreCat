package com.example.myebookapp

import org.json.JSONObject
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * LocalSend protocol v2.2 data and message helpers. JSON only; every function
 * here is plain Kotlin so the wire format can be unit-tested without Android
 * or the network.
 */
internal object LocalSendProtocol {
    const val VERSION = "2.2"
    const val DEFAULT_PORT = 53317
    const val MULTICAST_GROUP = "224.0.0.167"
    const val ALIAS = "LivreCat"
    const val DEVICE_TYPE = "mobile"
    const val MAX_FILE_BYTES = 2L * 1024 * 1024 * 1024

    data class LocalSendDevice(
        val alias: String,
        val version: String = VERSION,
        val deviceModel: String? = null,
        val deviceType: String? = DEVICE_TYPE,
        val fingerprint: String,
        val ip: String = "",
        val port: Int = DEFAULT_PORT,
        val protocol: String = "https",
        val download: Boolean = false
    ) {
        val isHttps: Boolean get() = protocol.equals("https", true)
    }

    data class LocalSendFileDto(
        val id: String,
        val fileName: String,
        val size: Long,
        val fileType: String,
        val sha256: String? = null,
        val preview: String? = null,
        val modified: String? = null
    )

    data class LocalSendPrepareUpload(
        val info: LocalSendDevice,
        val files: List<LocalSendFileDto>
    )

    data class LocalSendMulticast(
        val device: LocalSendDevice,
        val announce: Boolean
    )

    data class LocalSendUploadSession(
        val sessionId: String,
        val files: Map<String, String>
    )

    fun normalizeProtocol(raw: String?): String =
        if (raw.equals("http", ignoreCase = true)) "http" else "https"

    fun isSupportedVersion(raw: String?): Boolean = raw?.trim()?.startsWith("2.") == true

    fun deviceObject(
        alias: String,
        deviceModel: String?,
        fingerprint: String,
        port: Int?,
        protocol: String?,
        download: Boolean
    ): JSONObject = JSONObject().apply {
        put("alias", alias)
        put("version", VERSION)
        if (!deviceModel.isNullOrBlank()) put("deviceModel", deviceModel)
        put("deviceType", DEVICE_TYPE)
        put("fingerprint", fingerprint)
        if (port != null) put("port", port)
        if (protocol != null) put("protocol", normalizeProtocol(protocol))
        put("download", download)
    }

    fun multicastAnnouncementJson(
        alias: String,
        deviceModel: String?,
        fingerprint: String,
        port: Int
    ): String = JSONObject().apply {
        put("alias", alias)
        put("version", VERSION)
        if (!deviceModel.isNullOrBlank()) put("deviceModel", deviceModel)
        put("deviceType", DEVICE_TYPE)
        put("fingerprint", fingerprint)
        put("port", port)
        put("protocol", "https")
        put("download", false)
        put("announce", true)
    }.toString()

    fun registerInfoJson(
        alias: String,
        deviceModel: String?,
        fingerprint: String,
        port: Int
    ): String = deviceObject(alias, deviceModel, fingerprint, port, "https", download = false).toString()

    fun registerResponseJson(
        alias: String,
        deviceModel: String?,
        fingerprint: String
    ): String = deviceObject(alias, deviceModel, fingerprint, port = null, protocol = null, download = false).toString()

    fun infoJson(
        alias: String,
        deviceModel: String?,
        fingerprint: String
    ): String = deviceObject(alias, deviceModel, fingerprint, port = null, protocol = null, download = false).toString()

    fun parseDevice(
        obj: JSONObject,
        remoteIp: String,
        defaultPort: Int = DEFAULT_PORT,
        defaultProtocol: String = "https"
    ): LocalSendDevice? {
        fun cleanString(name: String): String {
            val raw = obj.optString(name).trim()
            return if (raw == "null") "" else raw
        }
        val alias = cleanString("alias")
        if (alias.isEmpty()) return null
        val version = obj.optString("version").trim().ifBlank { "2.0" }
        if (!isSupportedVersion(version)) return null
        val port = obj.optInt("port", defaultPort).takeIf { it in 1..65535 } ?: defaultPort
        val protocol = normalizeProtocol(obj.optString("protocol", defaultProtocol).ifBlank { defaultProtocol })
        val model = cleanString("deviceModel").takeIf { it.isNotEmpty() }
        val type = cleanString("deviceType").lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
        val fingerprint = cleanString("fingerprint")
        val download = obj.optBoolean("download", false)
        return LocalSendDevice(
            alias = alias,
            version = version,
            deviceModel = model,
            deviceType = type ?: DEVICE_TYPE,
            fingerprint = fingerprint,
            ip = remoteIp,
            port = port,
            protocol = protocol,
            download = download
        )
    }

    fun parseMulticast(json: String, senderIp: String): LocalSendMulticast? {
        return runCatching {
            val obj = JSONObject(json)
            val device = parseDevice(obj, senderIp) ?: return@runCatching null
            LocalSendMulticast(device = device, announce = obj.optBoolean("announce", false))
        }.getOrNull()
    }

    fun parseRegister(json: String, remoteIp: String): LocalSendDevice? = runCatching {
        parseDevice(JSONObject(json), remoteIp)
    }.getOrNull()

    fun parseRegisterResponse(json: String, peer: LocalSendDevice): LocalSendDevice? = runCatching {
        val obj = JSONObject(json)
        fun cleanString(name: String): String {
            val raw = obj.optString(name).trim()
            return if (raw == "null") "" else raw
        }
        val alias = cleanString("alias").ifBlank { peer.alias }
        val version = cleanString("version").ifBlank { peer.version }
        val model = cleanString("deviceModel").takeIf { it.isNotEmpty() } ?: peer.deviceModel
        val type = cleanString("deviceType").lowercase(Locale.ROOT).takeIf { it.isNotEmpty() } ?: peer.deviceType
        val reportedFingerprint = cleanString("fingerprint")
        val fingerprint = if (peer.isHttps) {
            peer.fingerprint.ifBlank { reportedFingerprint }
        } else {
            reportedFingerprint.ifBlank { peer.fingerprint }
        }
        peer.copy(
            alias = alias,
            version = if (isSupportedVersion(version)) version else peer.version,
            deviceModel = model,
            deviceType = type ?: DEVICE_TYPE,
            fingerprint = fingerprint,
            download = obj.optBoolean("download", peer.download)
        )
    }.getOrNull()

    fun parsePrepareUpload(json: String, remoteIp: String): LocalSendPrepareUpload? {
        return runCatching {
            val root = JSONObject(json)
            val info = root.optJSONObject("info") ?: return@runCatching null
            val device = parseDevice(info, remoteIp) ?: return@runCatching null
            val filesObj = root.optJSONObject("files") ?: return@runCatching null
            val files = ArrayList<LocalSendFileDto>()
            val keys = filesObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val file = filesObj.optJSONObject(key) ?: continue
                val id = file.optString("id").trim().ifBlank { key }
                val fileName = file.optString("fileName").trim().ifBlank { "file" }
                val size = file.optLong("size", -1L)
                if (size < 0 || size > MAX_FILE_BYTES) return@runCatching null
                val rawType = file.optString("fileType").trim()
                val fileType = if (rawType.isEmpty() || rawType == "null") mimeTypeFor(fileName) else rawType
                val sha = file.optString("sha256").trim().takeIf { it.isNotEmpty() && it != "null" }
                val preview = file.optString("preview").trim().takeIf { it.isNotEmpty() && it != "null" }
                val modified = file.optJSONObject("metadata")?.optString("modified")?.trim()
                    ?.takeIf { it.isNotEmpty() && it != "null" }
                files += LocalSendFileDto(id, fileName, size, fileType, sha, preview, modified)
            }
            if (files.isEmpty()) return@runCatching null
            LocalSendPrepareUpload(device, files)
        }.getOrNull()
    }

    fun prepareUploadRequestJson(
        alias: String,
        deviceModel: String?,
        fingerprint: String,
        port: Int,
        file: LocalSendFileDto
    ): String {
        val info = deviceObject(alias, deviceModel, fingerprint, port, "https", download = false)
        val fileObj = JSONObject().apply {
            put("id", file.id)
            put("fileName", file.fileName)
            put("size", file.size)
            put("fileType", file.fileType.ifBlank { mimeTypeFor(file.fileName) })
            if (file.sha256.isNullOrBlank()) put("sha256", JSONObject.NULL) else put("sha256", file.sha256)
            if (file.preview.isNullOrBlank()) put("preview", JSONObject.NULL) else put("preview", file.preview)
            val metadata = JSONObject().apply {
                if (file.modified.isNullOrBlank()) put("modified", JSONObject.NULL) else put("modified", file.modified)
                put("accessed", JSONObject.NULL)
            }
            put("metadata", metadata)
        }
        val files = JSONObject().put(file.id, fileObj)
        return JSONObject().apply {
            put("info", info)
            put("files", files)
        }.toString()
    }

    fun parsePrepareUploadResponse(json: String): LocalSendUploadSession? {
        return runCatching {
            val root = JSONObject(json)
            val sessionId = root.optString("sessionId").trim()
            if (sessionId.isEmpty()) return@runCatching null
            val tokens = LinkedHashMap<String, String>()
            val files = root.optJSONObject("files")
            if (files != null) {
                val keys = files.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val token = files.optString(key)
                    if (token.isNotEmpty()) tokens[key] = token
                }
            }
            LocalSendUploadSession(sessionId, tokens)
        }.getOrNull()
    }

    fun prepareUploadResponseJson(sessionId: String, files: Map<String, String>): String {
        val map = JSONObject()
        for ((id, token) in files) map.put(id, token)
        return JSONObject().apply {
            put("sessionId", sessionId)
            put("files", map)
        }.toString()
    }

    fun splitTarget(target: String): Pair<String, Map<String, String>> {
        val index = target.indexOf('?')
        val rawPath = if (index >= 0) target.substring(0, index) else target
        val path = if (rawPath.startsWith("http://") || rawPath.startsWith("https://")) {
            runCatching { java.net.URI(rawPath).rawPath }.getOrNull() ?: rawPath
        } else rawPath
        val query = LinkedHashMap<String, String>()
        if (index >= 0) {
            val rawQuery = target.substring(index + 1)
            for (part in rawQuery.split('&')) {
                if (part.isEmpty()) continue
                val eq = part.indexOf('=')
                val key = decode(if (eq >= 0) part.substring(0, eq) else part)
                val value = decode(if (eq >= 0) part.substring(eq + 1) else "")
                if (key.isNotEmpty()) query[key] = value
            }
        }
        return path to query
    }

    private fun decode(value: String): String = runCatching {
        URLDecoder.decode(value, "UTF-8")
    }.getOrDefault(value)

    fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace('\\', '_').replace('/', '_')
            .replace(Regex("[\\x00-\\x1F\\x7F]"), "_")
            .trim().trim('.')
        if (cleaned.isEmpty() || cleaned.all { it == '_' || it == '.' }) return "file"
        if (cleaned.length <= 180) return cleaned
        val dot = cleaned.lastIndexOf('.')
        val ext = if (dot > 0 && cleaned.length - dot <= 16) cleaned.substring(dot) else ""
        val base = if (ext.isEmpty()) cleaned else cleaned.substring(0, dot)
        return base.take(maxOf(1, 180 - ext.length)) + ext
    }

    fun mimeTypeFor(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "epub" -> "application/epub+zip"
            "pdf" -> "application/pdf"
            "cbz" -> "application/vnd.comicbook+zip"
            "cbr" -> "application/vnd.comicbook-rar"
            "zip" -> "application/zip"
            "mobi", "azw" -> "application/x-mobipocket-ebook"
            "azw3" -> "application/vnd.amazon.mobi8-ebook"
            "txt", "text" -> "text/plain"
            "html", "htm", "xhtml" -> "text/html"
            "fb2" -> "application/x-fictionbook+xml"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "doc" -> "application/msword"
            "rtf" -> "application/rtf"
            "odt" -> "application/vnd.oasis.opendocument.text"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            else -> "application/octet-stream"
        }
    }

    fun isoTime(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(millis))

    fun fileSizeText(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun errorMessageForStatus(code: Int, body: String): String {
        val detail = body.trim().take(200).takeIf { it.isNotEmpty() && !it.startsWith("{") && !it.startsWith("<") }
        return when (code) {
            401 -> "The receiver asks for a PIN (or the PIN is wrong)."
            403 -> if (detail == null || detail.equals("Rejected", ignoreCase = true)) {
                "The receiver declined the transfer."
            } else detail
            409 -> "The receiver is busy with another transfer."
            429 -> "The receiver is receiving too many requests right now."
            422 -> "The file did not arrive intact (checksum mismatch)."
            400 -> detail ?: "The receiver did not understand the request."
            else -> detail ?: "The transfer failed (HTTP $code)."
        }
    }

    fun hostForUrl(ip: String): String =
        if (ip.contains(':') && !ip.startsWith("[")) "[${ip.replace("%", "%25")}]" else ip

    fun baseUrl(device: LocalSendDevice): String =
        "${if (device.isHttps) "https" else "http"}://${hostForUrl(device.ip)}:${device.port}"
}
