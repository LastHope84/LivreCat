package com.example.myebookapp

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection

internal open class LocalSendException(message: String) : Exception(message)

internal class LocalSendPinRequiredException(message: String) : LocalSendException(message)

/** Outgoing LocalSend v2.2 requests: register with a peer and send one book. */
internal object LocalSendClient {
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val REGISTER_READ_TIMEOUT_MS = 8_000
    private const val PREPARE_READ_TIMEOUT_MS = 180_000
    private const val UPLOAD_READ_TIMEOUT_MS = 120_000
    private const val UPLOAD_CHUNK = 64 * 1024

    /** Answers a peer's announcement and learns its registered device information. */
    fun registerWithPeer(
        peer: LocalSendProtocol.LocalSendDevice,
        identity: LocalSendIdentity,
        alias: String,
        deviceModel: String?,
        localPort: Int
    ): LocalSendProtocol.LocalSendDevice {
        val url = LocalSendProtocol.baseUrl(peer) + "/api/localsend/v2/register"
        val payload = LocalSendProtocol.registerInfoJson(alias, deviceModel, identity.fingerprint, localPort)
            .toByteArray(Charsets.UTF_8)
        val connection = open(url, identity, expectedFingerprint(peer), CONNECT_TIMEOUT_MS, REGISTER_READ_TIMEOUT_MS)
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val (code, response) = readResponse(connection)
            val text = response.toString(Charsets.UTF_8)
            if (code != 200) {
                throw LocalSendException(LocalSendProtocol.errorMessageForStatus(code, text))
            }
            val updated = LocalSendProtocol.parseRegisterResponse(text, peer)
                ?: throw LocalSendException("The device sent an unexpected reply.")
            return updated
        } catch (e: LocalSendException) {
            throw e
        } catch (e: Exception) {
            throw LocalSendException("Could not reach ${peer.alias} on this Wi-Fi.")
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Probes one address with POST /api/localsend/v2/register, used by the
     * subnet-scan fallback when multicast cannot cross the network. The peer is
     * not known yet, so HTTPS accepts any valid LocalSend certificate and the
     * certificate fingerprint becomes the device identity.
     */
    fun discoverAt(
        host: String,
        port: Int,
        protocol: String,
        identity: LocalSendIdentity,
        alias: String,
        deviceModel: String?,
        localPort: Int,
        connectTimeoutMs: Int = 600,
        readTimeoutMs: Int = 900
    ): LocalSendProtocol.LocalSendDevice? {
        val normalized = LocalSendProtocol.normalizeProtocol(protocol)
        val https = normalized == "https"
        val probe = LocalSendProtocol.LocalSendDevice(
            alias = host,
            fingerprint = "",
            ip = host,
            port = port,
            protocol = normalized
        )
        val url = LocalSendProtocol.baseUrl(probe) + "/api/localsend/v2/register"
        val payload = LocalSendProtocol.registerInfoJson(alias, deviceModel, identity.fingerprint, localPort)
            .toByteArray(Charsets.UTF_8)
        val connection = open(url, identity, expectedFingerprint = null, connectTimeoutMs, readTimeoutMs)
        return try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val (code, response) = readResponse(connection)
            if (code != 200) {
                null
            } else {
                val parsed = LocalSendProtocol.parseRegisterResponse(
                    response.toString(Charsets.UTF_8), probe
                )
                val certFingerprint = if (https) {
                    runCatching {
                        val cert = (connection as? HttpsURLConnection)
                            ?.serverCertificates?.firstOrNull() as? X509Certificate
                        cert?.let { LocalSendIdentity.fingerprintOf(it) }
                    }.getOrNull()
                } else null
                val fingerprint = certFingerprint ?: parsed?.fingerprint.orEmpty()
                if (parsed == null || fingerprint.isBlank() ||
                    fingerprint.equals(identity.fingerprint, ignoreCase = true)
                ) {
                    null
                } else {
                    parsed.copy(
                        alias = parsed.alias.ifBlank { host },
                        ip = host,
                        port = port,
                        protocol = normalized,
                        fingerprint = fingerprint
                    )
                }
            }
        } catch (e: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Sends [file] to [peer]. Returns the upload session, or null when the
     * receiver answered 204 (nothing needed). [pin] is retried after
     * [LocalSendPinRequiredException].
     */
    fun sendFile(
        peer: LocalSendProtocol.LocalSendDevice,
        identity: LocalSendIdentity,
        alias: String,
        deviceModel: String?,
        localPort: Int,
        file: File,
        fileId: String = "file1",
        pin: String? = null,
        onProgress: (Long) -> Unit = {}
    ): LocalSendProtocol.LocalSendUploadSession? {
        require(file.isFile) { "The book file could not be read." }
        val sha = LocalSendIdentity.sha256Hex(file, uppercase = false)
        val dto = LocalSendProtocol.LocalSendFileDto(
            id = fileId,
            fileName = file.name,
            size = file.length(),
            fileType = LocalSendProtocol.mimeTypeFor(file.name),
            sha256 = sha,
            modified = LocalSendProtocol.isoTime(file.lastModified())
        )
        val payload = LocalSendProtocol.prepareUploadRequestJson(
            alias, deviceModel, identity.fingerprint, localPort, dto
        ).toByteArray(Charsets.UTF_8)
        val base = LocalSendProtocol.baseUrl(peer)
        val pinQuery = pin?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "?pin=" + URLEncoder.encode(it, "UTF-8") }
            .orEmpty()
        val prepareUrl = "$base/api/localsend/v2/prepare-upload$pinQuery"
        val pinned = expectedFingerprint(peer)
        val prepare = open(prepareUrl, identity, pinned, CONNECT_TIMEOUT_MS, PREPARE_READ_TIMEOUT_MS)
        val session: LocalSendProtocol.LocalSendUploadSession?
        try {
            prepare.requestMethod = "POST"
            prepare.doOutput = true
            prepare.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            prepare.setRequestProperty("Accept", "application/json")
            prepare.setFixedLengthStreamingMode(payload.size)
            prepare.outputStream.use { it.write(payload) }
            val (code, response) = readResponse(prepare)
            val text = response.toString(Charsets.UTF_8)
            if (code == 204) return null
            if (code == 401) throw LocalSendPinRequiredException(LocalSendProtocol.errorMessageForStatus(code, text))
            if (code != 200) throw LocalSendException(LocalSendProtocol.errorMessageForStatus(code, text))
            session = LocalSendProtocol.parsePrepareUploadResponse(text)
                ?: throw LocalSendException("The receiver sent an unexpected reply.")
        } catch (e: LocalSendException) {
            throw e
        } catch (e: Exception) {
            throw LocalSendException("Could not reach ${peer.alias} on this Wi-Fi.")
        } finally {
            prepare.disconnect()
        }
        val token = session.files[fileId]
            ?: throw LocalSendException("The receiver did not accept the file.")
        try {
            val uploadUrl = "$base/api/localsend/v2/upload?sessionId=" +
                URLEncoder.encode(session.sessionId, "UTF-8") +
                "&fileId=" + URLEncoder.encode(fileId, "UTF-8") +
                "&token=" + URLEncoder.encode(token, "UTF-8")
            val upload = open(uploadUrl, identity, pinned, CONNECT_TIMEOUT_MS, UPLOAD_READ_TIMEOUT_MS)
            try {
                upload.requestMethod = "POST"
                upload.doOutput = true
                upload.setRequestProperty("Content-Type", "application/octet-stream")
                upload.setFixedLengthStreamingMode(file.length())
                var sent = 0L
                upload.outputStream.use { out ->
                    file.inputStream().use { input ->
                        val buffer = ByteArray(UPLOAD_CHUNK)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            sent += read
                            onProgress(sent)
                        }
                    }
                }
                val (code, response) = readResponse(upload)
                if (code != 200) {
                    throw LocalSendException(
                        LocalSendProtocol.errorMessageForStatus(code, response.toString(Charsets.UTF_8))
                    )
                }
            } finally {
                upload.disconnect()
            }
            return session
        } catch (e: LocalSendException) {
            runCatching { cancel(peer, identity, session.sessionId) }
            throw e
        } catch (e: Exception) {
            runCatching { cancel(peer, identity, session.sessionId) }
            throw LocalSendException("The transfer to ${peer.alias} was interrupted.")
        }
    }

    fun cancel(peer: LocalSendProtocol.LocalSendDevice, identity: LocalSendIdentity, sessionId: String) {
        val url = LocalSendProtocol.baseUrl(peer) + "/api/localsend/v2/cancel?sessionId=" +
            URLEncoder.encode(sessionId, "UTF-8")
        val connection = open(url, identity, expectedFingerprint(peer), CONNECT_TIMEOUT_MS, REGISTER_READ_TIMEOUT_MS)
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(0)
            connection.outputStream.use { }
            runCatching { connection.responseCode }
        } finally {
            connection.disconnect()
        }
    }

    private fun expectedFingerprint(peer: LocalSendProtocol.LocalSendDevice): String? =
        if (peer.isHttps) peer.fingerprint.trim().takeIf { it.isNotEmpty() } else null

    private fun open(
        url: String,
        identity: LocalSendIdentity,
        expectedFingerprint: String?,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = false
        if (connection is HttpsURLConnection) {
            val context = LocalSendIdentity.sslClientContext(identity, expectedFingerprint)
            connection.sslSocketFactory = context.socketFactory
            connection.hostnameVerifier = HostnameVerifier { _, _ -> true }
        }
        return connection
    }

    private fun readResponse(connection: HttpURLConnection): Pair<Int, ByteArray> {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val bytes = if (stream != null) {
            stream.use { readLimited(it, 256 * 1024) }
        } else ByteArray(0)
        return code to bytes
    }

    private fun readLimited(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
