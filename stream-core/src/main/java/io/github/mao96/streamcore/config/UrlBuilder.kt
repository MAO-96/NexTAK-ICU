package io.github.mao96.streamcore.config

import java.net.URLEncoder

/** Builds publish URLs in the server's formats. */
object UrlBuilder {

    fun build(protocol: Protocol, host: String, profile: ServerProfile, name: String, srtPassphrase: String? = null): String {
        require(StreamName.isValid(name)) { "invalid stream name" }
        val d = profile.device
        val k = profile.key
        val path = "dev/$d/$name"
        val h = bracketIpv6(host)
        val p = profile.ports
        return when (protocol) {
            Protocol.RTSP -> "rtsp://${enc(d)}:${enc(k)}@$h:${p.rtsp}/$path"
            Protocol.RTSPS -> "rtsps://${enc(d)}:${enc(k)}@$h:${p.rtsps}/$path"
            Protocol.RTMP -> "rtmp://$h:${p.rtmp}/$path?user=${enc(d)}&pass=${enc(k)}"
            Protocol.RTMPS -> "rtmps://$h:${p.rtmps}/$path?user=${enc(d)}&pass=${enc(k)}"
            Protocol.SRT -> buildString {
                append("srt://$h:${p.srt}?streamid=publish:$path:${enc(d)}:${enc(k)}")
                if (!srtPassphrase.isNullOrEmpty()) append("&passphrase=${enc(srtPassphrase)}")
            }
        }
    }

    /** Replaces credentials in a URL with *** so it can be logged or shown. */
    fun redact(url: String): String = url
        .replace(Regex("(://[^:/@]+:)[^@]+@"), "$1***@")
        .replace(Regex("([?&]pass=)[^&]*"), "$1***")
        .replace(Regex("(streamid=publish:[^:]+:[^:]+:)[^&]*"), "$1***")
        .replace(Regex("([?&]passphrase=)[^&]*"), "$1***")

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun bracketIpv6(host: String) = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
}
