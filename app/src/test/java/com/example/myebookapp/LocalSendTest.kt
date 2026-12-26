package com.example.myebookapp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.DatagramSocket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LocalSendTest {
    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    @Test fun announcementAndRegisterMessagesUseProtocolV22() {
        val json = LocalSendProtocol.multicastAnnouncementJson("LivreCat", "Phone", "ABCDEF", 53317)
        val obj = JSONObject(json)
        assertEquals("LivreCat", obj.getString("alias"))
        assertEquals("2.2", obj.getString("version"))
        assertEquals("mobile", obj.getString("deviceType"))
        assertEquals("ABCDEF", obj.getString("fingerprint"))
        assertEquals(53317, obj.getInt("port"))
        assertEquals("https", obj.getString("protocol"))
        assertTrue(obj.getBoolean("announce"))

        val parsed = LocalSendProtocol.parseMulticast(json, "192.168.1.5")
        assertNotNull(parsed)
        assertEquals("192.168.1.5", parsed!!.device.ip)
        assertTrue(parsed.announce)
        assertTrue(parsed.device.isHttps)

        val register = LocalSendProtocol.registerInfoJson("LivreCat", null, "FP", 54000)
        val registerObj = JSONObject(register)
        assertEquals("LivreCat", registerObj.getString("alias"))
        assertEquals(54000, registerObj.getInt("port"))
        assertFalse(registerObj.has("announce"))
        val device = LocalSendProtocol.parseRegister(register, "10.0.0.2")
        assertNotNull(device)
        assertEquals("https", device!!.protocol)
        assertEquals(54000, device.port)

        // Version 1 peers are outside the v2 protocol we implement.
        assertNull(LocalSendProtocol.parseMulticast(
            """{"alias":"Old","version":"1.0","fingerprint":"F","port":53317,"protocol":"http","announce":true}""",
            "10.0.0.9"
        ))
    }

    @Test fun prepareUploadRoundTripsFilesAndTokens() {
        val file = LocalSendProtocol.LocalSendFileDto(
            id = "file1",
            fileName = "The Glass Lantern.epub",
            size = 123456,
            fileType = LocalSendProtocol.mimeTypeFor("The Glass Lantern.epub"),
            sha256 = "deadbeef",
            modified = "2026-12-26T12:00:00Z"
        )
        val request = LocalSendProtocol.prepareUploadRequestJson("LivreCat", "Test Phone", "CLIENTFP", 53317, file)
        val parsed = LocalSendProtocol.parsePrepareUpload(request, "192.168.1.8")
        assertNotNull(parsed)
        assertEquals("LivreCat", parsed!!.info.alias)
        assertEquals("CLIENTFP", parsed.info.fingerprint)
        assertEquals(53317, parsed.info.port)
        assertEquals(1, parsed.files.size)
        assertEquals("The Glass Lantern.epub", parsed.files[0].fileName)
        assertEquals(123456, parsed.files[0].size)
        assertEquals("application/epub+zip", parsed.files[0].fileType)
        assertEquals("deadbeef", parsed.files[0].sha256)

        val response = LocalSendProtocol.prepareUploadResponseJson("session-1", mapOf("file1" to "token-1"))
        val session = LocalSendProtocol.parsePrepareUploadResponse(response)
        assertEquals("session-1", session!!.sessionId)
        assertEquals("token-1", session.files["file1"])

        // Metadata strings like "null" from older peers must not leak as names.
        val cleaned = LocalSendProtocol.parseRegister(
            """{"alias":"Peer","version":"2.0","deviceModel":null,"deviceType":null,"fingerprint":"F","port":53317,"protocol":"https"}""",
            "10.0.0.4"
        )
        assertNotNull(cleaned)
        assertNull(cleaned!!.deviceModel)
        assertEquals("mobile", cleaned.deviceType)
        assertEquals("10.0.0.4", LocalSendProtocol.parseRegisterResponse(
            """{"alias":"Peer 2","version":"2.2","fingerprint":"other"}""",
            cleaned
        )!!.ip)
    }

    @Test fun helpersHandleNamesMimesQueriesAndErrors() {
        assertEquals("file", LocalSendProtocol.sanitizeFileName(" ../../ "))
        assertEquals("_etc_passwd", LocalSendProtocol.sanitizeFileName("/etc/passwd"))
        assertTrue(LocalSendProtocol.sanitizeFileName("a".repeat(400) + ".epub").length <= 180)
        assertTrue(LocalSendProtocol.sanitizeFileName("a".repeat(400) + ".epub").endsWith(".epub"))
        assertEquals("application/pdf", LocalSendProtocol.mimeTypeFor("Book.PDF"))
        assertEquals("text/plain", LocalSendProtocol.mimeTypeFor("notes.txt"))
        assertEquals("application/octet-stream", LocalSendProtocol.mimeTypeFor("file.unknown"))

        val (path, query) = LocalSendProtocol.splitTarget("/api/localsend/v2/upload?sessionId=s1&fileId=f%201&token=t")
        assertEquals("/api/localsend/v2/upload", path)
        assertEquals("s1", query["sessionId"])
        assertEquals("f 1", query["fileId"])
        assertEquals("t", query["token"])
        assertTrue(LocalSendProtocol.errorMessageForStatus(401, "").contains("PIN"))
        assertTrue(LocalSendProtocol.errorMessageForStatus(403, "Rejected").contains("declined"))
        assertTrue(LocalSendProtocol.errorMessageForStatus(422, "").contains("checksum"))
        assertTrue(LocalSendProtocol.fileSizeText(1_500_000).contains("MB"))
    }

    @Test fun discoverySocketUsesUnboundConstructorAndBindsRequestedPort() {
        val probe = DatagramSocket(0)
        val freePort = probe.localPort
        probe.close()
        val socket = openLocalSendDiscoverySocket(freePort)
        try {
            assertTrue(socket.isBound)
            assertEquals(freePort, socket.localPort)
            socket.timeToLive = 1
        } finally {
            socket.close()
        }
    }

    @Test fun discoverySocketFallsBackWhenPreferredPortIsTaken() {
        val holder = DatagramSocket(0)
        val taken = holder.localPort
        try {
            val fallback = openLocalSendDiscoverySocket(taken)
            try {
                assertTrue(fallback.isBound)
                assertNotEquals(taken, fallback.localPort)
            } finally {
                fallback.close()
            }
        } finally {
            holder.close()
        }
    }

    @Test fun discoveryProbeFindsLocalSendServerAndReadsCertificateFingerprint() {
        val serverDir = tempDir("localsend-probe-server")
        val clientDir = tempDir("localsend-probe-client")
        val incoming = tempDir("localsend-probe-incoming")
        var server: LocalSendServer? = null
        try {
            val serverIdentity = LocalSendIdentity.loadOrCreate(serverDir)
            val clientIdentity = LocalSendIdentity.loadOrCreate(clientDir)
            server = LocalSendServer(
                identity = serverIdentity,
                alias = LocalSendProtocol.ALIAS,
                deviceModel = "JVM Test",
                incomingDir = incoming,
                receiveEnabled = false,
                listener = object : LocalSendServer.Listener {}
            )
            val port = server.start(0)
            val device = LocalSendClient.discoverAt(
                host = "127.0.0.1",
                port = port,
                protocol = "https",
                identity = clientIdentity,
                alias = "LivreCat Probe",
                deviceModel = "JVM",
                localPort = 54445
            )
            assertNotNull(device)
            assertEquals(LocalSendProtocol.ALIAS, device!!.alias)
            assertEquals("127.0.0.1", device.ip)
            assertEquals(port, device.port)
            assertEquals(serverIdentity.fingerprint, device.fingerprint)
            // Probing our own server must not list us as another device.
            assertNull(
                LocalSendClient.discoverAt(
                    host = "127.0.0.1",
                    port = port,
                    protocol = "https",
                    identity = serverIdentity,
                    alias = "LivreCat Probe",
                    deviceModel = "JVM",
                    localPort = port
                )
            )
        } finally {
            runCatching { server?.stop() }
            serverDir.deleteRecursively()
            clientDir.deleteRecursively()
            incoming.deleteRecursively()
        }
    }

    @Test fun identityGeneratesAValidSelfSignedCertificateAndPersists() {
        val dir = tempDir("localsend-id")
        try {
            val identity = LocalSendIdentity.loadOrCreate(dir)
            identity.certificate.checkValidity()
            identity.certificate.verify(identity.certificate.publicKey)
            assertEquals(64, identity.fingerprint.length)
            assertEquals(identity.fingerprint.uppercase(), identity.fingerprint)
            assertTrue(identity.certificateDer.isNotEmpty())
            val reloaded = LocalSendIdentity.loadOrCreate(dir)
            assertEquals(identity.fingerprint, reloaded.fingerprint)
            assertNotNull(LocalSendIdentity.sslServerContext(identity))
            assertNotNull(LocalSendIdentity.sslClientContext(identity, identity.fingerprint))

            // Damaged files are replaced rather than breaking LocalSend.
            File(dir, "cert.der").writeBytes(byteArrayOf(1, 2, 3))
            val repaired = LocalSendIdentity.loadOrCreate(dir)
            repaired.certificate.checkValidity()
            assertTrue(repaired.fingerprint.length == 64)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun serverAndClientCompleteARegisterAndTransferOverMutualTls() {
        val serverDir = tempDir("localsend-server")
        val clientDir = tempDir("localsend-client")
        val incoming = tempDir("localsend-incoming")
        val bookDir = tempDir("localsend-book")
        var server: LocalSendServer? = null
        try {
            val serverIdentity = LocalSendIdentity.loadOrCreate(serverDir)
            val clientIdentity = LocalSendIdentity.loadOrCreate(clientDir)
            val received = StringBuffer()
            val done = CountDownLatch(1)
            server = LocalSendServer(
                identity = serverIdentity,
                alias = LocalSendProtocol.ALIAS,
                deviceModel = "JVM Test",
                incomingDir = incoming,
                receiveEnabled = true,
                listener = object : LocalSendServer.Listener {
                    override fun onIncomingOffer(offer: LocalSendIncomingOffer) {
                        offer.accept()
                    }

                    override fun onFileReceived(file: LocalSendReceivedFile) {
                        received.append(file.tempFile.readText(Charsets.UTF_8))
                    }

                    override fun onTransferFinished(sessionId: String, receivedCount: Int) {
                        done.countDown()
                    }
                }
            )
            val port = server.start(0)
            val serverDevice = LocalSendProtocol.LocalSendDevice(
                alias = LocalSendProtocol.ALIAS,
                fingerprint = serverIdentity.fingerprint,
                ip = "127.0.0.1",
                port = port,
                protocol = "https"
            )
            val registered = LocalSendClient.registerWithPeer(
                serverDevice, clientIdentity, "LivreCat Client", "JVM", 54444
            )
            assertEquals(LocalSendProtocol.ALIAS, registered.alias)
            assertEquals(serverIdentity.fingerprint, registered.fingerprint)

            val book = File(bookDir, "test-book.epub")
            book.writeText("hello from livrecat localsend")
            val session = LocalSendClient.sendFile(
                serverDevice, clientIdentity, "LivreCat Client", "JVM", 54444, book
            )
            assertNotNull(session)
            assertTrue("Transfer did not finish", done.await(10, TimeUnit.SECONDS))
            assertEquals("hello from livrecat localsend", received.toString())
        } finally {
            runCatching { server?.stop() }
            serverDir.deleteRecursively()
            clientDir.deleteRecursively()
            incoming.deleteRecursively()
            bookDir.deleteRecursively()
        }
    }
}
