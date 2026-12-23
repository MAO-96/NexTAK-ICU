package io.github.mao96.streamcore.config

/**
 * The optional second server: one publish URL typed by the user (e.g. a backup MediaMTX, or
 * YouTube/Facebook over RTMP). The same encoded video goes to both servers.
 */
object SecondaryServer {
    /** Schemes the second output can push to (LAN UDP has its own mode). */
    private val SCHEMES = setOf(Protocol.RTMP, Protocol.RTMPS, Protocol.RTSP, Protocol.RTSPS, Protocol.SRT)

    enum class Problem { EMPTY, SCHEME, HOST }

    /** Null when [url] can be used, otherwise why not. */
    fun check(url: String?): Problem? {
        val t = url?.trim().orEmpty()
        if (t.isEmpty()) return Problem.EMPTY
        val scheme = t.substringBefore("://", "")
        val protocol = Protocol.fromScheme(scheme)
        if (protocol == null || protocol !in SCHEMES) return Problem.SCHEME
        val host = runCatching { java.net.URI(t.replace("{name}", "x")).host }.getOrNull()
        return if (host.isNullOrBlank()) Problem.HOST else null
    }

    fun protocol(url: String): Protocol? = Protocol.fromScheme(url.substringBefore("://", ""))

    /** "SRT · host" for the status line; never shows keys or passwords. */
    fun label(url: String): String {
        val p = protocol(url)?.name ?: "?"
        val host = runCatching { java.net.URI(url.replace("{name}", "x")).host }.getOrNull() ?: "?"
        return "$p · $host"
    }
}
