package io.github.mao96.streamcore.config

import java.net.URI
import java.net.URLEncoder

/**
 * Builds one publish URL from the fields people get from OBS-style services: a server address,
 * an optional stream key and an optional user name and password.
 *  - RTMP(S)/RTSP(S): the key is appended as the last path segment, the user goes in the URL.
 *  - SRT: the key becomes the stream ID; with a user it takes MediaMTX's "publish:key:user:pass" form.
 */
object ManualReceiver {
    sealed class Error(msg: String) : Exception(msg) {
        class NoAddress : Error("no server address")
        class BadScheme : Error("unsupported scheme")
        class BadHost : Error("no host in the address")
    }

    private val schemes = setOf("rtmp", "rtmps", "rtsp", "rtsps", "srt")

    fun build(address: String, key: String? = null, user: String? = null, password: String? = null): String {
        val a = address.trim()
        if (a.isEmpty()) throw Error.NoAddress()
        val scheme = a.substringBefore("://", "").lowercase()
        if (scheme !in schemes || !a.contains("://")) throw Error.BadScheme()
        val probe = runCatching { URI(a.replace("{name}", "x")) }.getOrNull() ?: throw Error.BadHost()
        if (probe.host.isNullOrBlank()) throw Error.BadHost()
        val k = key?.trim().orEmpty()
        val u = user?.trim().orEmpty()
        val p = password.orEmpty()
        return if (scheme == "srt") srt(a, k, u, p) else path(a, scheme, k, u, p)
    }

    private fun path(a: String, scheme: String, key: String, user: String, pass: String): String {
        val rest = a.substringAfter("://").let { r -> if (user.isNotEmpty() && '@' in r.substringBefore('/')) r.substringAfter('@') else r }
        val auth = if (user.isEmpty()) "" else enc(user) + (if (pass.isNotEmpty()) ":" + enc(pass) else "") + "@"
        val base = "$scheme://$auth${rest.trimEnd('/')}"
        return if (key.isEmpty()) base else "$base/${key.trimStart('/')}"
    }

    private fun srt(a: String, key: String, user: String, pass: String): String {
        if (key.isEmpty() && user.isEmpty()) return a
        val base = a.substringBefore('?')
        val query = a.substringAfter('?', "").split('&').filter { it.isNotEmpty() && !it.startsWith("streamid=") }
        val id = when {
            user.isNotEmpty() -> "publish:${key.ifEmpty { "{name}" }}:$user:$pass"
            else -> key
        }
        return base + "?" + (listOf("streamid=$id") + query).joinToString("&")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
