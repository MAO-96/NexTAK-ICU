package io.github.mao96.streamcore.select

/** Reads the library's connection error texts and sorts them into causes the user can act on. */
object ConnectionErrors {
    enum class Kind { UNTRUSTED_CERT, AUTH, DNS, UNREACHABLE, REFUSED, TIMEOUT, DROPPED, SOURCE_UNREACHABLE, SOURCE_ENDED, OTHER }

    private val CERT_HINTS = listOf("certpathvalidator", "trust anchor", "unable to find valid certification path", "sslhandshake", "certificate")
    private val RULES = listOf(
        Kind.SOURCE_UNREACHABLE to listOf("source unreachable"),
        Kind.SOURCE_ENDED to listOf("source ended"),
        Kind.DNS to listOf("unable to resolve host", "unknownhost", "no address associated", "name or service not known"),
        Kind.UNREACHABLE to listOf("network is unreachable", "no route to host", "ehostunreach", "enetunreach"),
        Kind.REFUSED to listOf("connection refused", "econnrefused"),
        Kind.TIMEOUT to listOf("timed out", "timeout", "etimedout"),
        Kind.DROPPED to listOf("disconnected", "connection reset", "broken pipe", "econnreset", "epipe", "socket closed", "end of stream"),
    )

    /** True when the TLS handshake failed because the server's certificate is not trusted. */
    fun untrustedCertificate(error: String?): Boolean {
        val e = error?.lowercase() ?: return false
        return CERT_HINTS.any { it in e }
    }

    /** The most useful cause in [error], or null when there is no error. Certificates first: they also look like handshake drops. */
    fun classify(error: String?): Kind? {
        val e = error?.lowercase() ?: return null
        if (untrustedCertificate(e)) return Kind.UNTRUSTED_CERT
        if (ReconnectPolicy.looksLikeAuthFailure(e) || "user name or password" in e) return Kind.AUTH
        return RULES.firstOrNull { (_, hints) -> hints.any { it in e } }?.first ?: Kind.OTHER
    }
}
