package io.github.mao96.streamcore.relay

/** A network video source to pull and re-publish without re-encoding. */
data class RelaySource(
    /** rtsp://host[:port]/path. Credentials go in [user]/[password], not in the URL. */
    val url: String,
    val user: String? = null,
    val password: String? = null,
    val withAudio: Boolean = true,
) {
    override fun toString() = "RelaySource(url=$url, user=${user ?: "-"}, password=${if (password != null) "***" else "-"})"
}
