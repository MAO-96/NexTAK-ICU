package io.github.mao96.streamcore.config

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest

/**
 * Servers the user has imported before, newest first, so they can switch back without scanning
 * again. Secrets (push key, custom URL) are not in here; [ProfileRepository] keeps them per [Entry.id]
 * in the Keystore-backed store. Free of Android types for unit tests.
 */
object ProfileHistory {
    data class Entry(
        val id: String,
        val device: String,
        val hosts: List<String>,
        val tlsHost: String?,
        val srtEnabled: Boolean,
        val custom: Boolean,
        /** For a custom URL: its scheme and host only (no user, password or path). */
        val customLabel: String? = null,
        /** A name the user gave this receiver ("HQ", "YouTube"); shown instead of the address. */
        val name: String? = null,
    ) {
        /** The user's name for it, else "cam1 @ 203.0.113.5" or "rtmp://live.example.com". */
        val label get() = name ?: if (custom) customLabel ?: "?" else "$device @ ${tlsHost ?: hosts.firstOrNull() ?: "?"}"

        fun toProfile(key: String?, customUrl: String?): ServerProfile? =
            if (custom) customUrl?.let { ServerProfile.custom(it) }
            else key?.let { ServerProfile(device = device, key = it, hosts = hosts, tlsHost = tlsHost, srtEnabled = srtEnabled) }
    }

    const val MAX = 10

    fun entryFor(p: ServerProfile, name: String? = null): Entry {
        val url = p.customUrl
        val n = name?.trim()?.ifEmpty { null }
        return if (url != null) Entry(idOf("custom|$url"), "", emptyList(), null, false, true, labelOf(url), n)
        else Entry(idOf("${p.device}|${p.hosts.joinToString(",")}|${p.tlsHost}"), p.device, p.hosts, p.tlsHost, p.srtEnabled, false, null, n)
    }

    /** Scheme and host of a URL, never its credentials, path or stream key. */
    fun labelOf(url: String): String = runCatching {
        val u = URI(url.trim().replace("{name}", "x"))
        val port = if (u.port > 0) ":${u.port}" else ""
        "${u.scheme}://${u.host ?: return@runCatching "?"}$port"
    }.getOrDefault("?")

    fun upsert(list: List<Entry>, e: Entry): List<Entry> = (listOf(e) + list.filterNot { it.id == e.id }).take(MAX)

    fun encode(list: List<Entry>): String = JSONArray(list.map {
        JSONObject().put("id", it.id).put("dev", it.device).put("hosts", JSONArray(it.hosts)).put("tls", it.tlsHost ?: "")
            .put("srt", it.srtEnabled).put("custom", it.custom).put("label", it.customLabel ?: "").put("name", it.name ?: "")
    }).toString()

    fun decode(json: String?): List<Entry> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").takeIf { it.matches(Regex("[0-9a-f]{16}")) } ?: return@mapNotNull null
            val hosts = o.optJSONArray("hosts")?.let { h -> (0 until h.length()).map { h.getString(it) } } ?: emptyList()
            Entry(id, o.optString("dev"), hosts, o.optString("tls").ifBlank { null }, o.optBoolean("srt"), o.optBoolean("custom"),
                o.optString("label").ifBlank { null }, o.optString("name").ifBlank { null })
        }
    }.getOrDefault(emptyList())

    private fun idOf(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
}
