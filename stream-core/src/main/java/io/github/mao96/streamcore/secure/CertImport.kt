package io.github.mao96.streamcore.secure

import android.annotation.SuppressLint
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Trust for servers with a self-signed or private CA (OpenTAKServer, a home MediaMTX…).
 * Reads CA certificates from PEM/DER files or a PKCS#12 trust store; never private keys, and the
 * P12 password is used once to open the file and is not kept. Pure JVM, unit-tested.
 */
object CertImport {

    class NeedsPassword : Exception("PKCS#12 file needs its password")
    class WrongPassword : Exception("wrong PKCS#12 password")
    class NoCertificates : Exception("no certificate found")

    /** CA certificates in [bytes]: PEM (one or more), DER, or PKCS#12 (needs [password]). */
    fun parse(bytes: ByteArray, password: CharArray? = null): List<X509Certificate> {
        runCatching { x509(bytes) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        if (!looksLikePkcs12(bytes)) throw NoCertificates()
        if (password == null) throw NeedsPassword()
        val ks = KeyStore.getInstance("PKCS12")
        try {
            ks.load(ByteArrayInputStream(bytes), password)
        } catch (e: Exception) {
            throw WrongPassword()
        }
        val out = mutableListOf<X509Certificate>()
        for (alias in ks.aliases()) {
            if (ks.isCertificateEntry(alias)) (ks.getCertificate(alias) as? X509Certificate)?.let(out::add)
            // A client certificate's chain: keep only the issuers, never the device's own certificate.
            else ks.getCertificateChain(alias)?.drop(1)?.filterIsInstance<X509Certificate>()?.let(out::addAll)
        }
        if (out.isEmpty()) throw NoCertificates()
        return out.distinctBy { it.encoded.contentHashCode() }
    }

    /** PEM text holding [certs], for storage. */
    fun toPem(certs: List<X509Certificate>): String = buildString {
        val enc = java.util.Base64.getMimeEncoder(64, "\n".toByteArray())
        for (c in certs) {
            append("-----BEGIN CERTIFICATE-----\n").append(enc.encodeToString(c.encoded)).append("\n-----END CERTIFICATE-----\n")
        }
    }

    fun fromPem(pem: String): List<X509Certificate> = if (pem.isBlank()) emptyList() else x509(pem.toByteArray())

    /**
     * Trusts the system's CAs and, in addition, [extra]. A server is accepted when either one
     * validates its chain, so public servers keep working after a private CA is imported.
     */
    @SuppressLint("CustomX509TrustManager") // delegates every check to platform trust managers; never trusts all
    fun trustManager(extra: List<X509Certificate>): X509TrustManager {
        val system = tm(null)
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        extra.forEachIndexed { i, c -> ks.setCertificateEntry("ca$i", c) }
        val custom = tm(ks)
        return object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = system.checkClientTrusted(chain, authType)
            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
                try {
                    system.checkServerTrusted(chain, authType)
                } catch (e: CertificateException) {
                    if (extra.isEmpty()) throw e
                    custom.checkServerTrusted(chain, authType)
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers + extra
        }
    }

    /** Result of [probe]: the server's certificate subject on success, else the reason. */
    data class Probe(val ok: Boolean, val detail: String)

    /** Opens a TLS connection to [host]:[port] with [trust] and reports whether it is trusted. Blocking. */
    fun probe(host: String, port: Int, trust: X509TrustManager, timeoutMs: Int = 6000): Probe = try {
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        (ctx.socketFactory.createSocket() as SSLSocket).use { s ->
            s.connect(InetSocketAddress(host, port), timeoutMs)
            s.soTimeout = timeoutMs
            s.startHandshake()
            val leaf = s.session.peerCertificates.firstOrNull() as? X509Certificate
            Probe(true, leaf?.subjectX500Principal?.name ?: "")
        }
    } catch (e: Exception) {
        Probe(false, generateSequence<Throwable>(e) { it.cause }.last().let { it.message ?: it.javaClass.simpleName })
    }

    private fun tm(ks: KeyStore?): X509TrustManager =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
            .trustManagers.filterIsInstance<X509TrustManager>().first()

    private fun x509(bytes: ByteArray): List<X509Certificate> =
        CertificateFactory.getInstance("X.509").generateCertificates(ByteArrayInputStream(bytes)).filterIsInstance<X509Certificate>()

    /** DER SEQUENCE whose first element is INTEGER 3 (PFX version), as every PKCS#12 file starts. */
    private fun looksLikePkcs12(b: ByteArray): Boolean {
        if (b.size < 8 || b[0] != 0x30.toByte()) return false
        val lenBytes = if (b[1].toInt() and 0x80 != 0) (b[1].toInt() and 0x7f) else 0
        val i = 2 + lenBytes
        return i + 2 < b.size && b[i] == 0x02.toByte() && b[i + 1] == 0x01.toByte() && b[i + 2] == 0x03.toByte()
    }
}
