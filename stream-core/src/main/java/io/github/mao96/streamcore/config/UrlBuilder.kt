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

    /**
     * Where viewers can watch stream [name], for ATAK's "view video" on this phone's marker: the
     * server's read path over RTSPS on the TLS host when there is one (reachable from anywhere),
     * else RTSP on the first host. No credentials. Null for a custom server, whose layout is unknown.
     */
    fun viewer(profile: ServerProfile, name: String): String? {
        if (profile.isCustom || !StreamName.isValid(name)) return null
        val path = "dev/${profile.device}/$name"
        profile.tlsHost?.let { return "rtsps://${bracketIpv6(it)}:${profile.ports.rtsps}/$path" }
        val h = profile.hosts.firstOrNull() ?: return null
        return "rtsp://${bracketIpv6(h)}:${profile.ports.rtsp}/$path"
    }

    /** A custom server's URL for [name]: `{name}` is replaced, otherwise the URL is used as typed. */
    fun custom(url: String, name: String): String = url.replace("{name}", name)

    /**
     * Splits an RTMP(S) publish URL into the "server URL" and "stream key" fields that encoders
     * such as OBS, DJI or GoPro apps ask for separately. Null for other schemes.
     */
    fun splitRtmp(url: String): Pair<String, String>? {
        if (!url.startsWith("rtmp://") && !url.startsWith("rtmps://")) return null
        val query = url.substringAfter('?', "")
        val base = url.substringBefore('?')
        val slash = base.lastIndexOf('/')
        if (slash <= base.indexOf("://") + 2) return null
        val key = base.substring(slash + 1) + if (query.isNotEmpty()) "?$query" else ""
        return base.substring(0, slash) to key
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
