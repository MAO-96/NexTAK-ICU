package io.github.mao96.streamcore.config

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

/**
 * Turns what the server's web page gives the user (a QR code, copied text) into a [ServerProfile].
 *
 * Accepted inputs:
 *  - one publish URL (rtmp/rtmps/rtsp/rtsps/srt), e.g. the web page's QR code
 *  - several lines of text containing such URLs ("copy all")
 *  - app JSON: {"v":1,"dev":"..","key":"..","hosts":[..],"tls_host":"..","srt":false}
 */
object ProfileImporter {

    data class Result(val profile: ServerProfile, val streamName: String?)

    sealed class Error(message: String) : Exception(message) {
        class Empty : Error("empty input")
        class Unrecognized : Error("no publish URL or app JSON found")
        class MissingCredentials : Error("URL has no device name or key")
    }

    private val URL_REGEX = Regex("""(?i)\b(rtmps?|rtsps?|srt)://\S+""")

    fun import(text: String): Result {
        val t = text.trim()
        if (t.isEmpty()) throw Error.Empty()
        if (t.startsWith("{")) return fromJson(t)
        val urls = URL_REGEX.findAll(t).map { it.value.trimEnd(',', ';', ')', '"', '\'') }.toList()
        if (urls.isEmpty()) throw Error.Unrecognized()
        val parsed = urls.mapNotNull { runCatching { parseUrl(it) }.getOrNull() }
        if (parsed.isEmpty()) throw Error.MissingCredentials()
        return merge(parsed)
    }

    /**
     * Typed or pasted by hand: our server's formats as in [import], or else any single publish URL
     * for another server (MediaMTX, OpenTAKServer, Wowza, YouTube…), kept exactly as typed.
     * A URL whose path is not ours (`dev/<device>/<name>`) is always treated as another server,
     * so its credentials and path are never rewritten.
     */
    fun importManual(text: String): Result {
        val t = text.trim()
        if (t.isEmpty()) throw Error.Empty()
        if (t.startsWith("{")) return fromJson(t)
        val urls = URL_REGEX.findAll(t).map { it.value.trimEnd(',', ';', ')', '"', '\'') }.toList()
        if (urls.isEmpty()) throw Error.Unrecognized()
        if (urls.size == 1 && !isOurPath(urls[0])) return custom(urls[0])
        return import(t)
    }

    /** Any publish URL for another server. */
    fun custom(url: String): Result {
        // "{name}" (stands for the stream name) is not legal in a URI: check the rest of it.
        val uri = runCatching { URI(url.trim().replace("{name}", "x")) }.getOrElse { throw Error.Unrecognized() }
        Protocol.fromScheme(uri.scheme ?: "") ?: throw Error.Unrecognized()
        if (uri.host.isNullOrBlank()) throw Error.Unrecognized()
        return Result(ServerProfile.custom(url.trim()), null)
    }

    private fun isOurPath(url: String): Boolean {
        val uri = runCatching { URI(url.replace("{name}", "x")) }.getOrNull() ?: return false
        val sid = parseQuery(uri.rawQuery)["streamid"].orEmpty().removePrefix("publish:")
        val path = if (uri.scheme.equals("srt", true)) sid.substringBefore(':') else uri.path.orEmpty()
        return path.trim('/').startsWith("dev/")
    }

    private fun fromJson(t: String): Result {
        // A damaged or cut-off QR code is "not recognised", never a crash or a half-read profile.
        val o = runCatching { JSONObject(t) }.getOrElse { throw Error.Unrecognized() }
        val hostsJson = o.optJSONArray("hosts")
        val hosts = (0 until (hostsJson?.length() ?: 0)).mapNotNull { hostsJson!!.opt(it) as? String }
            .map { it.trim() }.filter { isHost(it) }
        val dev = o.optString("dev").trim()
        val key = o.optString("key").trim()
        if (dev.isBlank() || key.isBlank()) throw Error.MissingCredentials()
        return Result(
            ServerProfile(
                device = dev,
                key = key,
                hosts = hosts.take(3),
                tlsHost = o.optString("tls_host").trim().takeIf { isHost(it) },
                srtEnabled = o.optBoolean("srt", false),
            ),
            o.optString("name").trim().takeIf { StreamName.isValid(it) },
        )
    }

    /** A host name or IP address, nothing that would break a URL. */
    private fun isHost(h: String) = h.isNotEmpty() && h.length <= 253 && h.all { it.isLetterOrDigit() && it.code < 128 || it in ".-:" }

    private data class Parsed(val protocol: Protocol, val host: String, val device: String, val key: String, val name: String?)

    private fun parseUrl(url: String): Parsed {
        val uri = URI(url)
        val protocol = Protocol.fromScheme(uri.scheme) ?: throw Error.Unrecognized()
        val host = uri.host ?: throw Error.Unrecognized()
        val query = parseQuery(uri.rawQuery)
        var device: String? = null
        var key: String? = null
        var path = uri.path.orEmpty().trim('/')

        when (protocol) {
            Protocol.RTSP, Protocol.RTSPS -> uri.rawUserInfo?.split(":", limit = 2)?.let {
                device = dec(it[0]); key = it.getOrNull(1)?.let(::dec)
            }
            Protocol.RTMP, Protocol.RTMPS -> { device = query["user"]; key = query["pass"] }
            Protocol.SRT -> {
                // streamid=publish:<path>:<user>:<pass>
                val sid = query["streamid"].orEmpty().removePrefix("publish:")
                val parts = sid.split(":")
                if (parts.size >= 3) {
                    path = parts[0]; device = parts[1]; key = parts.drop(2).joinToString(":")
                }
            }
        }
        // path: dev/<dev>/<name>
        val seg = path.split("/")
        val name = if (seg.size >= 3 && seg[0] == "dev") seg[2] else null
        if (device.isNullOrBlank() && seg.size >= 2 && seg[0] == "dev") device = seg[1]
        if (device.isNullOrBlank() || key.isNullOrBlank()) throw Error.MissingCredentials()
        return Parsed(protocol, host, device!!, key!!, name)
    }

    private fun merge(list: List<Parsed>): Result {
        val first = list.first()
        val sameAccount = list.filter { it.device == first.device && it.key == first.key }
        val tlsHost = sameAccount.firstOrNull { it.protocol == Protocol.RTSPS || it.protocol == Protocol.RTMPS }?.host
        val hosts = sameAccount
            .filter { it.protocol == Protocol.RTSP || it.protocol == Protocol.RTMP || it.protocol == Protocol.SRT }
            .map { it.host }
            .distinct()
            .take(3)
        return Result(
            ServerProfile(
                device = first.device,
                key = first.key,
                hosts = hosts,
                tlsHost = tlsHost,
                srtEnabled = sameAccount.any { it.protocol == Protocol.SRT },
            ),
            sameAccount.firstNotNullOfOrNull { it.name },
        )
    }

    private fun parseQuery(q: String?): Map<String, String> =
        q.orEmpty().split("&").filter { it.contains("=") }.associate {
            val (k, v) = it.split("=", limit = 2); dec(k) to dec(v)
        }

    private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")
}
