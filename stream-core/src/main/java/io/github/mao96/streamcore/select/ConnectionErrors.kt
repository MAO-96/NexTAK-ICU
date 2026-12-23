package io.github.mao96.streamcore.select

/** Reads the library's connection error texts for things the user can fix. */
object ConnectionErrors {
    private val CERT_HINTS = listOf("certpathvalidator", "trust anchor", "unable to find valid certification path", "sslhandshake", "certificate")

    /** True when the TLS handshake failed because the server's certificate is not trusted. */
    fun untrustedCertificate(error: String?): Boolean {
        val e = error?.lowercase() ?: return false
        return CERT_HINTS.any { it in e }
    }
}
