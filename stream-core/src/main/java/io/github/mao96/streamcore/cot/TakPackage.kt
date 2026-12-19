package io.github.mao96.streamcore.cot

import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.zip.ZipInputStream
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory

/**
 * Reads what a TAK Server hands out for a device: a data package (.zip with a client .p12, a
 * truststore .p12 and a .pref file naming the server) or a bare client .p12.
 * Pure JVM, unit-tested.
 */
object TakPackage {

    data class Contents(
        val host: String?,
        val port: Int?,
        val clientP12: ByteArray?,
        val clientPassword: String?,
        val trustP12: ByteArray?,
        val trustPassword: String?,
    )

    /** True when [bytes] is a zip archive. */
    fun isZip(bytes: ByteArray) = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    /** Pulls the server address, passwords and the two .p12 files out of a data package. */
    fun parseZip(bytes: ByteArray): Contents {
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory && e.size < MAX_ENTRY) files[e.name] = z.readBytes().also { require(it.size < MAX_ENTRY) }
            }
        }
        val prefs = files.filterKeys { it.endsWith(".pref", true) }.values.map { String(it) }
        fun entry(key: String) = prefs.firstNotNullOfOrNull { Regex("""<entry\s+key="$key"[^>]*>([^<]*)</entry>""").find(it)?.groupValues?.get(1)?.trim() }

        val connect = entry("connectString0")?.split(":")
        val certPath = entry("certificateLocation")?.substringAfterLast('/')
        val caPath = entry("caLocation")?.substringAfterLast('/')
        val p12s = files.filterKeys { it.endsWith(".p12", true) || it.endsWith(".pfx", true) }
        val trust = caPath?.let { n -> p12s.entries.firstOrNull { it.key.endsWith(n) } }
            ?: p12s.entries.firstOrNull { it.key.substringAfterLast('/').contains("trust", true) }
        val client = certPath?.let { n -> p12s.entries.firstOrNull { it.key.endsWith(n) } }
            ?: p12s.entries.firstOrNull { it.key != trust?.key }
        return Contents(
            host = connect?.getOrNull(0)?.takeIf { it.isNotBlank() },
            port = connect?.getOrNull(1)?.toIntOrNull(),
            clientP12 = client?.value,
            clientPassword = entry("clientPassword"),
            trustP12 = trust?.value,
            trustPassword = entry("caPassword"),
        )
    }

    /** The client identity in a .p12; throws [WrongPassword] or [NoKey]. */
    data class Identity(val keyManagers: Array<KeyManager>, val subject: String)

    class WrongPassword : Exception("wrong client certificate password")
    class NoKey : Exception("the .p12 has no private key (is it a truststore?)")

    fun identity(p12: ByteArray, password: String): Identity {
        val ks = KeyStore.getInstance("PKCS12")
        try { ks.load(ByteArrayInputStream(p12), password.toCharArray()) } catch (e: Exception) { throw WrongPassword() }
        val alias = ks.aliases().toList().firstOrNull { ks.isKeyEntry(it) } ?: throw NoKey()
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, password.toCharArray()) }
        val subject = (ks.getCertificate(alias) as? X509Certificate)?.subjectX500Principal?.name ?: alias
        return Identity(kmf.keyManagers, subject)
    }

    /** TAK Server's default TLS port for CoT. */
    const val DEFAULT_PORT = 8089
    private const val MAX_ENTRY = 2L * 1024 * 1024
}
