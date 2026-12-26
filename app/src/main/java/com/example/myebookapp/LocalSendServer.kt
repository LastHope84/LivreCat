package com.example.myebookapp

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/** An incoming transfer offer waiting for the reader to accept or decline it. */
internal class LocalSendIncomingOffer(
    val sessionId: String,
    val sender: LocalSendProtocol.LocalSendDevice,
    val senderFingerprint: String?,
    val files: List<LocalSendProtocol.LocalSendFileDto>,
    private val decision: CompletableFuture<Boolean>
) {
    private val decided = AtomicBoolean(false)

    fun accept() {
        if (decided.compareAndSet(false, true)) decision.complete(true)
    }

    fun decline() {
        if (decided.compareAndSet(false, true)) decision.complete(false)
    }
}

internal data class LocalSendReceivedFile(
    val sessionId: String,
    val fileId: String,
    val fileName: String,
    val tempFile: File,
    val size: Long
)

/**
 * The temporary LocalSend v2.2 HTTPS endpoint. It runs only while a LocalSend
 * screen is open on screen, handles discovery registration and incoming
 * files, and is stopped as soon as that screen closes. No background service,
 * no cloud.
 */
internal class LocalSendServer(
    private val identity: LocalSendIdentity,
    private val alias: String,
    private val deviceModel: String?,
    private val incomingDir: File,
    private val receiveEnabled: Boolean,
    private val listener: Listener
) {
    interface Listener {
        fun onDeviceRegistered(device: LocalSendProtocol.LocalSendDevice) {}
        fun onIncomingOffer(offer: LocalSendIncomingOffer) {}
        fun onFileReceived(file: LocalSendReceivedFile) {}
        fun onTransferFinished(sessionId: String, receivedCount: Int) {}
    }

    private class HttpError(val status: Int, message: String) : Exception(message)
    private data class HttpResponse(val status: Int, val contentType: String?, val body: ByteArray)
    private class SessionFile(
        val dto: LocalSendProtocol.LocalSendFileDto,
        val token: String
    ) {
        @Volatile var status: String = "PENDING"
    }
    private class ActiveSession(
        val sessionId: String,
        val senderIp: String,
        val senderFingerprint: String?,
        val files: LinkedHashMap<String, SessionFile>
    ) {
        var completed: Int = 0
    }
    private inner class HttpRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val input: BufferedInputStream,
        val output: BufferedOutputStream,
        val remoteIp: String,
        val clientFingerprint: String?
    ) {
        fun readJsonBody(maxBytes: Int = 2 * 1024 * 1024): String {
            val out = ByteArrayOutputStream()
            consumeBody(maxBytes.toLong()) { buffer, offset, length -> out.write(buffer, offset, length) }
            return out.toString(Charsets.UTF_8.name())
        }

        fun saveBodyToFile(target: File, maxBytes: Long): Pair<Long, String> {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            FileOutputStream(target).use { fileOut ->
                consumeBody(maxBytes) { buffer, offset, length ->
                    fileOut.write(buffer, offset, length)
                    digest.update(buffer, offset, length)
                    total += length
                }
            }
            return total to hex(digest.digest())
        }

        private fun consumeBody(maxBytes: Long, sink: (ByteArray, Int, Int) -> Unit) {
            val encoding = headers["transfer-encoding"]?.lowercase(Locale.ROOT).orEmpty()
            if ("chunked" in encoding) {
                var total = 0L
                while (true) {
                    val line = readLine(input) ?: throw HttpError(400, "Bad chunked body")
                    val size = line.substringBefore(';').trim().toLongOrNull(16)
                        ?: throw HttpError(400, "Bad chunk size")
                    if (size < 0) throw HttpError(400, "Bad chunk size")
                    if (size == 0L) {
                        while (true) {
                            val trailer = readLine(input) ?: break
                            if (trailer.isEmpty()) break
                        }
                        break
                    }
                    total += size
                    if (total > maxBytes) throw HttpError(400, "Body too large")
                    copyExactly(input, size) { buffer, offset, length -> sink(buffer, offset, length) }
                    // Trailing CRLF after the chunk data.
                    val crlf = readLine(input)
                    if (crlf == null) throw HttpError(400, "Truncated chunk")
                }
                return
            }
            val declared = headers["content-length"]?.trim()?.toLongOrNull()
            if (declared != null) {
                if (declared < 0 || declared > maxBytes) throw HttpError(400, "Body too large")
                if (declared == 0L) return
                copyExactly(input, declared) { buffer, offset, length -> sink(buffer, offset, length) }
                return
            }
            // No framing: read to EOF with a cap. LocalSend clients normally send Content-Length or chunked.
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) throw HttpError(400, "Body too large")
                sink(buffer, 0, read)
            }
        }
    }

    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: SSLServerSocket? = null
    private var acceptThread: Thread? = null
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val lock = Any()
    private var pendingOffer: LocalSendIncomingOffer? = null
    private var pendingFiles: List<LocalSendProtocol.LocalSendFileDto> = emptyList()
    private var activeSession: ActiveSession? = null

    val isRunning: Boolean get() = running.get()

    /** Starts on [preferredPort] (53317), falling back to a free port if it is taken. */
    fun start(preferredPort: Int = LocalSendProtocol.DEFAULT_PORT): Int {
        check(running.compareAndSet(false, true)) { "LocalSend server is already running." }
        try {
            val context = LocalSendIdentity.sslServerContext(identity)
            val socket = context.serverSocketFactory.createServerSocket() as SSLServerSocket
            socket.reuseAddress = true
            socket.wantClientAuth = true
            try {
                socket.bind(InetSocketAddress(preferredPort))
            } catch (e: Exception) {
                socket.bind(InetSocketAddress(0))
            }
            serverSocket = socket
            acceptThread = Thread({ acceptLoop(socket) }, "localsend-server").apply {
                isDaemon = true
                start()
            }
            return socket.localPort
        } catch (e: Exception) {
            running.set(false)
            throw e
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        synchronized(lock) {
            pendingOffer?.decline()
            pendingOffer = null
            pendingFiles = emptyList()
            activeSession = null
        }
        runCatching { serverSocket?.close() }
        serverSocket = null
        for (socket in sockets.toList()) runCatching { socket.close() }
        sockets.clear()
        acceptThread = null
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running.get()) {
            val accepted = try {
                server.accept()
            } catch (e: SocketException) {
                if (!running.get()) break
                continue
            } catch (e: Exception) {
                if (!running.get()) break
                continue
            }
            sockets += accepted
            Thread({ handle(accepted) }, "localsend-client").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 60_000
            val tls = socket as? SSLSocket
            if (tls != null) {
                tls.startHandshake()
                tls.soTimeout = 60_000
            }
            val clientFingerprint = try {
                val cert = tls?.session?.peerCertificates?.firstOrNull() as? X509Certificate
                cert?.let { LocalSendIdentity.fingerprintOf(it) }
            } catch (e: Exception) {
                null
            }
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ', limit = 3)
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.ROOT)
            val target = parts[1]
            val headers = readHeaders(input)
            val (path, query) = LocalSendProtocol.splitTarget(target)
            if (headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
                output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.flush()
            }
            val remoteIp = socket.inetAddress?.hostAddress?.substringBefore('%') ?: ""
            val request = HttpRequest(method, path, query, headers, input, output, remoteIp, clientFingerprint)
            val response = try {
                route(request)
            } catch (e: HttpError) {
                textResponse(e.status, e.message ?: "Request failed")
            } catch (e: Exception) {
                textResponse(500, e.message ?: "Server error")
            }
            writeResponse(output, response)
            output.flush()
        } catch (_: Exception) {
            // A peer that disconnects mid-request is normal; drop the connection.
        } finally {
            sockets.remove(socket)
            runCatching { socket.close() }
        }
    }

    private fun route(req: HttpRequest): HttpResponse {
        return when {
            req.method == "GET" && req.path == "/api/localsend/v2/info" ->
                jsonResponse(200, LocalSendProtocol.infoJson(alias, deviceModel, identity.fingerprint))
            req.method == "POST" && req.path == "/api/localsend/v2/register" -> handleRegister(req)
            req.method == "POST" && req.path == "/api/localsend/v2/prepare-upload" -> handlePrepareUpload(req)
            req.method == "POST" && req.path == "/api/localsend/v2/upload" -> handleUpload(req)
            req.method == "POST" && req.path == "/api/localsend/v2/cancel" -> handleCancel(req)
            else -> textResponse(404, "Not found")
        }
    }

    private fun handleRegister(req: HttpRequest): HttpResponse {
        val parsed = LocalSendProtocol.parseRegister(req.readJsonBody(), req.remoteIp)
            ?: throw HttpError(400, "Invalid body")
        verifyClaimedFingerprint(parsed.fingerprint, req.clientFingerprint)
        val fingerprint = req.clientFingerprint ?: parsed.fingerprint
        val device = parsed.copy(ip = req.remoteIp, fingerprint = fingerprint)
        listener.onDeviceRegistered(device)
        return jsonResponse(200, LocalSendProtocol.registerResponseJson(alias, deviceModel, identity.fingerprint))
    }

    private fun handlePrepareUpload(req: HttpRequest): HttpResponse {
        if (!receiveEnabled) throw HttpError(403, "Receive is not enabled")
        val parsed = LocalSendProtocol.parsePrepareUpload(req.readJsonBody(), req.remoteIp)
            ?: throw HttpError(400, "Invalid body")
        verifyClaimedFingerprint(parsed.info.fingerprint, req.clientFingerprint)
        val senderFingerprint = req.clientFingerprint ?: parsed.info.fingerprint
        val sender = parsed.info.copy(ip = req.remoteIp, fingerprint = senderFingerprint)
        val sessionId = UUID.randomUUID().toString()
        val future = CompletableFuture<Boolean>()
        val offer = LocalSendIncomingOffer(sessionId, sender, senderFingerprint, parsed.files, future)
        synchronized(lock) {
            if (activeSession != null || pendingOffer != null) {
                throw HttpError(409, "Blocked by another session")
            }
            pendingOffer = offer
            pendingFiles = parsed.files
        }
        listener.onIncomingOffer(offer)
        val accepted = try {
            future.get(180, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            offer.decline()
            false
        } catch (e: InterruptedException) {
            offer.decline()
            false
        } catch (e: Exception) {
            false
        }
        if (!accepted) {
            synchronized(lock) {
                if (pendingOffer === offer) {
                    pendingOffer = null
                    pendingFiles = emptyList()
                }
            }
            throw HttpError(403, "Rejected")
        }
        val tokens = LinkedHashMap<String, String>()
        val files = LinkedHashMap<String, SessionFile>()
        synchronized(lock) {
            if (pendingOffer !== offer) throw HttpError(403, "Rejected")
            for (file in pendingFiles) {
                val token = UUID.randomUUID().toString()
                tokens[file.id] = token
                files[file.id] = SessionFile(file, token)
            }
            activeSession = ActiveSession(sessionId, req.remoteIp, senderFingerprint, files)
            pendingOffer = null
            pendingFiles = emptyList()
        }
        return jsonResponse(200, LocalSendProtocol.prepareUploadResponseJson(sessionId, tokens))
    }

    private fun handleUpload(req: HttpRequest): HttpResponse {
        val sessionId = req.query["sessionId"]?.trim().orEmpty()
        val fileId = req.query["fileId"]?.trim().orEmpty()
        val token = req.query["token"]?.trim().orEmpty()
        if (sessionId.isEmpty() || fileId.isEmpty() || token.isEmpty()) {
            throw HttpError(400, "Missing parameters")
        }
        var session: ActiveSession? = null
        var entry: SessionFile? = null
        synchronized(lock) {
            val active = activeSession ?: throw HttpError(403, "Invalid token or IP address")
            if (active.sessionId != sessionId || active.senderIp != req.remoteIp) {
                throw HttpError(403, "Invalid token or IP address")
            }
            val found = active.files[fileId] ?: throw HttpError(403, "Invalid token or IP address")
            if (found.token != token) throw HttpError(403, "Invalid token or IP address")
            if (found.status == "DONE" || found.status == "IN_PROGRESS") {
                throw HttpError(409, "Upload already in progress")
            }
            found.status = "IN_PROGRESS"
            session = active
            entry = found
        }
        val activeSessionRef = session ?: throw HttpError(500, "Upload session missing")
        val fileEntry = entry ?: throw HttpError(500, "Upload file missing")
        val sessionDir = File(incomingDir, sessionId).apply { mkdirs() }
        var target = File(sessionDir, LocalSendProtocol.sanitizeFileName(fileEntry.dto.fileName))
        var suffix = 2
        while (target.exists()) {
            val base = target.name.substringBeforeLast('.', target.name)
            val ext = target.name.substringAfterLast('.', "")
            target = File(sessionDir, if (ext.isEmpty()) "${base}_$suffix" else "${base}_$suffix.$ext")
            suffix++
        }
        var sha = ""
        try {
            val maxBytes = maxOf(fileEntry.dto.size, 0L)
            val (received, digest) = req.saveBodyToFile(target, maxBytes)
            sha = digest
            if (received != fileEntry.dto.size) {
                target.delete()
                throw HttpError(500, "Size mismatch")
            }
            val expected = fileEntry.dto.sha256?.trim().orEmpty()
            if (expected.isNotEmpty() && !expected.equals(sha, ignoreCase = true)) {
                target.delete()
                throw HttpError(422, "Checksum mismatch")
            }
        } catch (e: HttpError) {
            if (e.status == 422 || e.status == 500) {
                synchronized(lock) { if (fileEntry.status == "IN_PROGRESS") fileEntry.status = "PENDING" }
            } else {
                target.delete()
                synchronized(lock) { if (fileEntry.status == "IN_PROGRESS") fileEntry.status = "PENDING" }
            }
            throw e
        } catch (e: Exception) {
            target.delete()
            synchronized(lock) { if (fileEntry.status == "IN_PROGRESS") fileEntry.status = "PENDING" }
            throw HttpError(500, "Could not save file")
        }
        var allDone = false
        var receivedCount = 0
        synchronized(lock) {
            fileEntry.status = "DONE"
            activeSessionRef.completed++
            receivedCount = activeSessionRef.completed
            allDone = activeSessionRef.files.values.all { it.status == "DONE" }
            if (allDone && activeSession === activeSessionRef) activeSession = null
        }
        listener.onFileReceived(LocalSendReceivedFile(sessionId, fileId, fileEntry.dto.fileName, target, target.length()))
        if (allDone) listener.onTransferFinished(sessionId, receivedCount)
        return HttpResponse(200, null, ByteArray(0))
    }

    private fun handleCancel(req: HttpRequest): HttpResponse {
        val sessionId = req.query["sessionId"]?.trim().orEmpty()
        synchronized(lock) {
            val offer = pendingOffer
            if (offer != null && (sessionId.isEmpty() || offer.sessionId == sessionId)) {
                offer.decline()
                pendingOffer = null
                pendingFiles = emptyList()
            }
            val active = activeSession
            if (active != null && (sessionId.isEmpty() || active.sessionId == sessionId)) {
                activeSession = null
                runCatching { File(incomingDir, active.sessionId).deleteRecursively() }
            }
        }
        return HttpResponse(200, null, ByteArray(0))
    }

    private fun verifyClaimedFingerprint(claimed: String, clientFingerprint: String?) {
        if (clientFingerprint != null && claimed.isNotBlank() &&
            !claimed.equals(clientFingerprint, ignoreCase = true)
        ) {
            throw HttpError(403, "Fingerprint does not match the client certificate")
        }
    }

    private fun readHeaders(input: InputStream): Map<String, String> {
        val headers = HashMap<String, String>()
        var total = 0
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            total += line.length
            if (total > 64 * 1024) throw HttpError(400, "Headers too large")
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase(Locale.ROOT)
            val value = line.substring(colon + 1).trim()
            headers[name] = value
        }
        return headers
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString(Charsets.ISO_8859_1.name())
            if (b == '\n'.code) break
            out.write(b)
            if (out.size() > 16 * 1024) throw HttpError(400, "Line too long")
        }
        val text = out.toString(Charsets.ISO_8859_1.name())
        return if (text.endsWith("\r")) text.dropLast(1) else text
    }

    private fun copyExactly(input: InputStream, count: Long, sink: (ByteArray, Int, Int) -> Unit) {
        var remaining = count
        val buffer = ByteArray(64 * 1024)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read <= 0) throw HttpError(400, "Unexpected end of body")
            sink(buffer, 0, read)
            remaining -= read
        }
    }

    private fun jsonResponse(status: Int, json: String): HttpResponse =
        HttpResponse(status, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))

    private fun textResponse(status: Int, message: String): HttpResponse =
        HttpResponse(status, "text/plain; charset=utf-8", message.toByteArray(Charsets.UTF_8))

    private fun writeResponse(output: BufferedOutputStream, response: HttpResponse) {
        val reason = when (response.status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            409 -> "Conflict"
            422 -> "Unprocessable Entity"
            429 -> "Too Many Requests"
            else -> "Error"
        }
        val header = StringBuilder()
        header.append("HTTP/1.1 ${response.status} $reason\r\n")
        if (response.contentType != null) header.append("Content-Type: ${response.contentType}\r\n")
        header.append("Content-Length: ${response.body.size}\r\n")
        header.append("Connection: close\r\n\r\n")
        output.write(header.toString().toByteArray(Charsets.ISO_8859_1))
        if (response.body.isNotEmpty()) output.write(response.body)
    }

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
}
