"""LocalSend support stays off by default, local-only and active only while its screen is open."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
IDENTITY = (SRC / 'LocalSendIdentity.kt').read_text()
PROTOCOL = (SRC / 'LocalSendProtocol.kt').read_text()
SERVER = (SRC / 'LocalSendServer.kt').read_text()
CLIENT = (SRC / 'LocalSendClient.kt').read_text()
DISCOVERY = (SRC / 'LocalSendDiscovery.kt').read_text()
DIALOGS = (SRC / 'LocalSendDialogs.kt').read_text()
FILEOPENER = (SRC / 'FileOpener.kt').read_text()
THEME = (SRC / 'AppTheme.kt').read_text()
SETTINGS = (SRC / 'AppSettingsSheet.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
DETAILS = (SRC / 'BookDetailsSheet.kt').read_text()
MANIFEST = (ROOT / 'app/src/main/AndroidManifest.xml').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
README = (ROOT / 'README.md').read_text()
CHANGELOG = (ROOT / 'CHANGELOG.md').read_text()
ROADMAP = (ROOT / 'docs/ROADMAP.md').read_text()
BUILD = (ROOT / 'app/build.gradle.kts').read_text()
KOTLIN_TEST = (ROOT / 'app/src/test/java/com/example/myebookapp/LocalSendTest.kt').read_text()


class LocalSendTest(unittest.TestCase):
    def test_off_by_default_and_hidden_until_enabled(self):
        self.assertIn('KEY_LOCALSEND = "localsend_enabled"', THEME)
        self.assertIn('getBoolean(KEY_LOCALSEND, false)', THEME)
        self.assertIn('fun saveLocalSendEnabled(', THEME)
        self.assertIn('Text("Enable LocalSend"', SETTINGS)
        self.assertIn('ThemePrefs.saveLocalSendEnabled(context, it)', SETTINGS)
        self.assertIn('onLocalSendChange(localsendEnabled)', SETTINGS)
        self.assertIn('onLocalSendChange: (Boolean) -> Unit = {}', SETTINGS)
        self.assertIn('var localsendEnabled by remember { mutableStateOf(ThemePrefs.isLocalSendEnabled(ctx)) }', MAIN)
        self.assertIn('if (localsendEnabled) {', MAIN)
        self.assertIn('Text("Receive via LocalSend")', MAIN)
        self.assertIn('if (showLocalSendReceive) LocalSendReceiveDialog(', MAIN)
        self.assertIn('localSendBook?.let { sendingBook ->', MAIN)
        self.assertIn('LocalSendSendDialog(', MAIN)
        self.assertIn('{ localsendEnabled = it }', MAIN)
        self.assertIn('Text("Send via LocalSend")', DETAILS)
        self.assertIn('current.discovery.scanSubnet()', DIALOGS)
        self.assertIn('onLocalSend = if (localsendEnabled) {', MAIN)
        # No LocalSend work happens in MainActivity itself; only the opt-in screens open sockets.
        self.assertNotIn('LocalSendServer', MAIN)
        self.assertNotIn('LocalSendDiscovery', MAIN)
        self.assertNotIn('LocalSendClient', MAIN)

    def test_manifest_permissions_are_local_network_only(self):
        for permission in (
            'android.permission.INTERNET',
            'android.permission.ACCESS_NETWORK_STATE',
            'android.permission.ACCESS_WIFI_STATE',
            'android.permission.CHANGE_WIFI_MULTICAST_STATE',
        ):
            self.assertIn(permission, MANIFEST)
        self.assertNotIn('ACCESS_FINE_LOCATION', MANIFEST)
        self.assertNotIn('ACCESS_COARSE_LOCATION', MANIFEST)
        self.assertNotIn('LocalSendService', MANIFEST)

    def test_device_identity_uses_self_signed_certificate_and_mutual_tls(self):
        for token in (
            'KeyPairGenerator.getInstance("RSA")', 'initialize(2048)',
            'SHA256withRSA', 'CertificateFactory.getInstance("X.509")',
            'fingerprintOf(certificate: X509Certificate)',
            'uppercase = true', 'fun loadOrCreate(dir: File): LocalSendIdentity',
            'private const val KEY_FILE = "key.der"', 'private const val CERT_FILE = "cert.der"',
            'LocalSendKeyManager', 'LocalSendTrustManager',
            'sslServerContext', 'sslClientContext',
            'expectedServerFingerprint',
            'Server certificate fingerprint mismatch', 'checkValidity()',
            'getAcceptedIssuers(): Array<X509Certificate> = emptyArray()',
        ):
            self.assertIn(token, IDENTITY)
        # The server requests a client certificate; the client presents ours and pins the peer.
        self.assertIn('socket.wantClientAuth = true', SERVER)
        self.assertIn('sslSocketFactory = context.socketFactory', CLIENT)
        self.assertIn('LocalSendIdentity.sslClientContext(identity, expectedFingerprint)', CLIENT)
        self.assertIn('HostnameVerifier { _, _ -> true }', CLIENT)
        self.assertIn('verifyClaimedFingerprint', SERVER)
        self.assertIn('Fingerprint does not match the client certificate', SERVER)

    def test_protocol_v22_messages_and_endpoints(self):
        for token in (
            'const val VERSION = "2.2"', 'const val DEFAULT_PORT = 53317',
            'const val MULTICAST_GROUP = "224.0.0.167"', 'const val ALIAS = "LivreCat"',
            'put("announce", true)', 'put("deviceType", DEVICE_TYPE)',
            'put("download", false)',
            'isSupportedVersion', 'parseMulticast', 'parseRegisterResponse',
            'parsePrepareUpload', 'parsePrepareUploadResponse',
            'prepareUploadRequestJson', 'prepareUploadResponseJson',
            'sanitizeFileName', 'mimeTypeFor',
        ):
            self.assertIn(token, PROTOCOL)
        self.assertIn('/api/localsend/v2/register', SERVER)
        self.assertIn('/api/localsend/v2/info', SERVER)
        self.assertIn('/api/localsend/v2/prepare-upload', SERVER)
        self.assertIn('/api/localsend/v2/upload', SERVER)
        self.assertIn('/api/localsend/v2/cancel', SERVER)
        self.assertIn('/api/localsend/v2/prepare-upload', CLIENT)
        self.assertIn('/api/localsend/v2/upload?sessionId=', CLIENT)
        self.assertIn('/api/localsend/v2/cancel?sessionId=', CLIENT)

    def test_receive_server_confirms_transfer_verifies_and_cleans_up(self):
        for token in (
            'receiveEnabled', 'onIncomingOffer', 'onFileReceived', 'onTransferFinished',
            'LocalSendIncomingOffer', 'fun accept()', 'fun decline()',
            'Blocked by another session', 'Fingerprint does not match the client certificate',
            'Checksum mismatch', 'Size mismatch', 'Invalid token or IP address',
            'maxOf(fileEntry.dto.size, 0L)', 'MessageDigest.getInstance("SHA-256")',
            'target.delete()', 'File(sessionDir, LocalSendProtocol.sanitizeFileName(fileEntry.dto.fileName))',
            'incomingDir', 'HttpError(422', 'HttpError(409',
        ):
            self.assertIn(token, SERVER)
        # A 401/403/409/422 is returned to a sender, never silently accepting bad files.
        self.assertIn('textResponse(e.status', SERVER)
        # One active session at a time; cancel clears both pending and active.
        self.assertIn('if (activeSession != null || pendingOffer != null)', SERVER)
        self.assertIn('offer.decline()', SERVER)
        self.assertIn('activeSession = null', SERVER)

    def test_send_client_handles_pin_and_streams_file(self):
        for token in (
            'prepare-upload$pinQuery', 'URLEncoder.encode(it, "UTF-8")',
            'LocalSendPinRequiredException', 'pin: String? = null',
            'setFixedLengthStreamingMode(file.length())',
            'application/octet-stream', 'setFixedLengthStreamingMode(payload.size)',
            'LocalSendProtocol.errorMessageForStatus', 'runCatching { cancel(peer, identity, session.sessionId) }',
            'LocalSendIdentity.sha256Hex(file, uppercase = false)',
            'PREPARE_READ_TIMEOUT_MS', 'HostnameVerifier',
            'fun discoverAt(', 'serverCertificates', 'expectedFingerprint = null',
        ):
            self.assertIn(token, CLIENT)
        self.assertIn('Text("PIN shown on the receiver")', DIALOGS)
        self.assertIn('"Send with PIN"', DIALOGS)
        self.assertIn('failure is LocalSendPinRequiredException', DIALOGS)
        self.assertIn('Text("Scan again")', DIALOGS)
        self.assertIn('"Send via LocalSend"', DIALOGS)

    def test_discovery_is_multicast_and_stops_on_close(self):
        for token in (
            'LocalSendProtocol.MULTICAST_GROUP', 'LocalSendProtocol.DEFAULT_PORT',
            'MulticastSocket', 'createMulticastLock', 'acquire()',
            'release()', 'joinGroup', 'announce()',
            'multicastAnnouncementJson', 'onAnnouncement', 'onDevice',
            'closeSockets()', 'item.socket.close()', 'running.getAndSet(false)',
            'openLocalSendDiscoverySocket',
            'MulticastSocket(null as SocketAddress?)',
            'attempt(0)',
            'ms.networkInterface = iface',
            'scanSubnet()',
            'LocalSendClient.discoverAt(',
            'targets += host',
        ):
            self.assertIn(token, DISCOVERY)
        self.assertIn('DisposableEffect(Unit)', DIALOGS)
        self.assertIn('onDispose { stopQuietly(holder.get()) }', DIALOGS)
        self.assertIn('stopQuietly', DIALOGS)
        self.assertIn('Keep this screen open while receiving', DIALOGS)
        self.assertIn('LivreCat stops listening when you close it', DIALOGS)
        self.assertIn('stops listening when you close this screen', DIALOGS)

    def test_no_background_or_cloud_activity(self):
        for banned in ('WorkManager', 'AlarmManager', 'JobScheduler', 'startForegroundService',
                       'START_STICKY', 'TimerTask', 'https://clodhost', 'api.openai', 'firebase'):
            for text in (IDENTITY, PROTOCOL, SERVER, CLIENT, DISCOVERY, DIALOGS):
                self.assertNotIn(banned, text, banned)
        # No internet/cloud URLs: traffic goes only to the peer's local IP in LocalSendClient.
        self.assertIn('LocalSendProtocol.baseUrl(peer)', CLIENT)
        self.assertNotIn('URL("http', CLIENT)
        # Receive offer is only accepted by the user's button.
        self.assertIn('Text("Accept")', DIALOGS)
        self.assertIn('Text("Decline")', DIALOGS)
        self.assertEqual(1, DIALOGS.count('Text("Accept")'))
        # The temporary file goes through the normal import pipeline and is removed.
        self.assertIn('ExternalImport.importBatch(', DIALOGS)
        self.assertIn('receivedViaLocalSend = true', DIALOGS)
        self.assertIn('file.tempFile.delete()', DIALOGS)

    def test_book_file_is_prepared_and_edited_epubs_are_exported(self):
        for token in ('suspend fun prepareLocalSendFile(context: Context, book: BookEntity): File',
                      'localsend_outgoing', 'book.metadataEdited',
                      'EpubExporter.export(context, book, epubDest)',
                      'PdfAnnotationExport.export(context, source, annotations, pdfDest)',
                      'getPdfAnnotationsForBookOnce(book.id)',
                      'LocalSendProtocol.sanitizeFileName(name)'):
            self.assertIn(token, FILEOPENER)

    def test_guides_readme_changelog_and_kotlin_tests_cover_localsend(self):
        combined = (GUIDE + DOC + README + CHANGELOG).lower()
        for phrase in (
            'localsend', 'enable localsend', 'receive via localsend', 'send via localsend',
            'same wi-fi', 'same local wi-fi', 'no account', 'pin',
            'no background', 'temporary', 'mutual tls' if False else 'certificate',
        ):
            self.assertIn(phrase, combined)
        self.assertIn('## LocalSend', DOC)
        self.assertIn('### Receiving from LocalSend', DOC)
        self.assertIn('### Sending a book', DOC)
        self.assertIn('"LocalSend" to', GUIDE)
        self.assertIn('**LocalSend** (off by default)', README)
        self.assertIn('## [2.2.0]', CHANGELOG)
        self.assertIn('LocalSend support (off by default)', CHANGELOG)
        self.assertIn('LocalSend', ROADMAP)
        self.assertIn('testImplementation("org.json:json:', BUILD)
        for token in ('class LocalSendTest', 'announcementAndRegisterMessagesUseProtocolV22',
                      'prepareUploadRoundTripsFilesAndTokens',
                      'identityGeneratesAValidSelfSignedCertificateAndPersists',
                      'serverAndClientCompleteARegisterAndTransferOverMutualTls',
            'discoverySocketUsesUnboundConstructorAndBindsRequestedPort',
            'discoverySocketFallsBackWhenPreferredPortIsTaken',
            'discoveryProbeFindsLocalSendServerAndReadsCertificateFingerprint'):
            self.assertIn(token, KOTLIN_TEST)


if __name__ == '__main__':
    unittest.main()
