package com.example.myebookapp

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * The phone's LocalSend identity: a locally generated RSA key and self-signed
 * certificate. LocalSend identifies peers by the uppercase SHA-256 of the
 * certificate, and current releases require this certificate as a TLS client
 * certificate as well as the server certificate. Nothing here touches the
 * network, so it can be unit-tested on the JVM.
 */
internal class LocalSendIdentity(
    val privateKey: PrivateKey,
    val certificate: X509Certificate
) {
    val fingerprint: String = fingerprintOf(certificate)
    val certificateDer: ByteArray = certificate.encoded

    companion object {
        private const val KEY_FILE = "key.der"
        private const val CERT_FILE = "cert.der"
        private const val SUBJECT_CN = "LocalSend User"

        /** Loads the saved identity, or creates and saves a new one if missing or unusable. */
        fun loadOrCreate(dir: File): LocalSendIdentity {
            val keyFile = File(dir, KEY_FILE)
            val certFile = File(dir, CERT_FILE)
            if (keyFile.isFile && certFile.isFile) {
                val existing = runCatching { load(keyFile.readBytes(), certFile.readBytes()) }.getOrNull()
                if (existing != null) return existing
            }
            val fresh = generate()
            dir.mkdirs()
            keyFile.writeBytes(fresh.privateKey.encoded)
            certFile.writeBytes(fresh.certificateDer)
            return fresh
        }

        internal fun load(keyDer: ByteArray, certDer: ByteArray): LocalSendIdentity? {
            return runCatching {
                val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyDer))
                val cert = CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
                val crt = key as? RSAPrivateCrtKey ?: return@runCatching null
                val publicKey = KeyFactory.getInstance("RSA")
                    .generatePublic(RSAPublicKeySpec(crt.modulus, crt.publicExponent))
                cert.verify(publicKey)
                cert.checkValidity()
                LocalSendIdentity(key, cert)
            }.getOrNull()
        }

        internal fun generate(): LocalSendIdentity {
            val generator = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
            val keyPair = generator.generateKeyPair()
            val serialBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val serial = BigInteger(1, serialBytes)

            val algorithm = derSequence(
                derOid(1, 2, 840, 113549, 1, 1, 11),
                byteArrayOf(0x05, 0x00)
            )
            val name = derSequence(
                der(0x31, derSequence(
                    derOid(2, 5, 4, 3),
                    der(0x13, SUBJECT_CN.toByteArray(Charsets.US_ASCII))
                ))
            )
            val validity = derSequence(
                der(0x17, "200101000000Z".toByteArray(Charsets.US_ASCII)),
                der(0x17, "491231235959Z".toByteArray(Charsets.US_ASCII))
            )
            val tbs = derSequence(
                der(0xA0, derInteger(BigInteger.valueOf(2))),
                derInteger(serial),
                algorithm,
                name,
                validity,
                name,
                keyPair.public.encoded
            )
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(keyPair.private)
                update(tbs)
                sign()
            }
            val certDer = derSequence(
                tbs,
                algorithm,
                der(0x03, byteArrayOf(0) + signature)
            )
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
            return LocalSendIdentity(keyPair.private, cert)
        }

        fun fingerprintOf(certificate: X509Certificate): String =
            sha256Hex(certificate.encoded, uppercase = true)

        fun sha256Hex(bytes: ByteArray, uppercase: Boolean = false): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return hex(digest, uppercase)
        }

        fun sha256Hex(file: File, uppercase: Boolean = false): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return hex(digest.digest(), uppercase)
        }

        private fun hex(bytes: ByteArray, uppercase: Boolean): String =
            bytes.joinToString("") {
                val part = (it.toInt() and 0xFF).toString(16).padStart(2, '0')
                if (uppercase) part.uppercase(Locale.ROOT) else part
            }

        /**
         * Server TLS: presents our certificate and requests a client
         * certificate, accepting any valid LocalSend certificate so both
         * current mTLS peers and older clients work.
         */
        fun sslServerContext(identity: LocalSendIdentity): SSLContext =
            context(identity, expectedServerFingerprint = null)

        /**
         * Client TLS: presents our certificate as the client certificate and
         * trusts a server certificate only if it is valid and, when given,
         * matches [expectedServerFingerprint] (pinned after discovery).
         */
        fun sslClientContext(identity: LocalSendIdentity, expectedServerFingerprint: String?): SSLContext =
            context(identity, expectedServerFingerprint)

        private fun context(identity: LocalSendIdentity, expectedServerFingerprint: String?): SSLContext {
            val context = SSLContext.getInstance("TLS")
            context.init(
                arrayOf(LocalSendKeyManager(identity)),
                arrayOf(LocalSendTrustManager(expectedServerFingerprint)),
                SecureRandom()
            )
            return context
        }

        private fun der(tag: Int, content: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(tag)
            out.write(derLength(content.size))
            out.write(content)
            return out.toByteArray()
        }

        private fun derLength(length: Int): ByteArray {
            if (length < 128) return byteArrayOf(length.toByte())
            var value = length
            val bytes = ArrayList<Byte>()
            while (value > 0) {
                bytes.add(0, (value and 0xFF).toByte())
                value = value shr 8
            }
            val out = ByteArray(1 + bytes.size)
            out[0] = (0x80 or bytes.size).toByte()
            for (i in bytes.indices) out[i + 1] = bytes[i]
            return out
        }

        private fun derSequence(vararg parts: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            for (part in parts) out.write(part)
            return der(0x30, out.toByteArray())
        }

        private fun derInteger(value: BigInteger): ByteArray = der(0x02, value.toByteArray())

        private fun derOid(vararg arcs: Int): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(arcs[0] * 40 + arcs[1])
            for (i in 2 until arcs.size) {
                var value = arcs[i]
                val digits = ArrayList<Int>()
                do {
                    digits.add(0, value % 128)
                    value /= 128
                } while (value > 0)
                for (j in digits.indices) {
                    out.write(if (j < digits.size - 1) digits[j] or 0x80 else digits[j])
                }
            }
            return der(0x06, out.toByteArray())
        }
    }
}

/** Always presents our own certificate for server and client TLS. */
private class LocalSendKeyManager(private val identity: LocalSendIdentity) : X509ExtendedKeyManager() {
    private val alias = "livrecat-localsend"

    private fun chain(): Array<X509Certificate> = arrayOf(identity.certificate)

    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(alias)
    override fun chooseClientAlias(keyTypes: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String = alias
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(alias)
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String = alias
    override fun getCertificateChain(alias: String?): Array<X509Certificate> = chain()
    override fun getPrivateKey(alias: String?): PrivateKey = identity.privateKey
    override fun chooseEngineClientAlias(keyTypes: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String = alias
    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?): String = alias
}

/** Trusts valid self-signed LocalSend certificates, optionally pinned by fingerprint. */
private class LocalSendTrustManager(
    private val expectedServerFingerprint: String?
) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        verify(chain)
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = verify(chain)
        if (!expectedServerFingerprint.isNullOrBlank()) {
            val actual = LocalSendIdentity.fingerprintOf(leaf)
            if (!actual.equals(expectedServerFingerprint, ignoreCase = true)) {
                throw CertificateException("Server certificate fingerprint mismatch")
            }
        }
    }

    private fun verify(chain: Array<out X509Certificate>?): X509Certificate {
        if (chain.isNullOrEmpty()) throw CertificateException("Missing certificate")
        val leaf = chain[0]
        try {
            leaf.checkValidity()
            val issuerKey = if (chain.size > 1) chain[1].publicKey else leaf.publicKey
            leaf.verify(issuerKey)
        } catch (e: CertificateException) {
            throw e
        } catch (e: Exception) {
            throw CertificateException("Untrusted LocalSend certificate", e)
        }
        return leaf
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
