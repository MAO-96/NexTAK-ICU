package io.github.mao96.streamcore.cot

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** The remembered-servers list behind [TakServerRepository], kept free of Android types for unit tests. */
object TakServerList {
    data class Entry(val id: String, val host: String, val port: Int, val subject: String, val hasTrust: Boolean) {
        val address get() = "$host:$port"
        /** The certificate's common name ("CN=alpha,O=x" → "alpha"), or the whole subject. */
        val user get() = Regex("""(?:^|,)\s*CN=([^,]+)""").find(subject)?.groupValues?.get(1)?.trim() ?: subject
    }

    /** Most remembered at once; the oldest is dropped beyond this. */
    const val MAX = 20

    /** Same address and same client certificate → same entry, so re-importing updates it. */
    fun idFor(host: String, port: Int, subject: String): String =
        MessageDigest.getInstance("SHA-256").digest("${host.lowercase()}:$port|$subject".toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }

    /** Puts [e] first, replacing an entry with the same id. */
    fun upsert(list: List<Entry>, e: Entry): List<Entry> = (listOf(e) + list.filterNot { it.id == e.id }).take(MAX)

    fun encode(list: List<Entry>): String = JSONArray(list.map {
        JSONObject().put("id", it.id).put("host", it.host).put("port", it.port).put("subject", it.subject).put("trust", it.hasTrust)
    }).toString()

    fun decode(json: String?): List<Entry> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").takeIf { it.matches(Regex("[0-9a-f]{16}")) } ?: return@mapNotNull null
            val host = o.optString("host").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Entry(id, host, o.optInt("port", TakPackage.DEFAULT_PORT), o.optString("subject"), o.optBoolean("trust"))
        }
    }.getOrDefault(emptyList())
}
