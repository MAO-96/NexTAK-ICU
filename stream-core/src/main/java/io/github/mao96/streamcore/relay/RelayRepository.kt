package io.github.mao96.streamcore.relay

import android.content.Context
import io.github.mao96.streamcore.secure.SecretStore
import org.json.JSONArray
import org.json.JSONObject

/** Saved relay sources. Passwords live in [SecretStore]. */
class RelayRepository(context: Context) {
    data class Entry(val name: String, val source: RelaySource)

    private val prefs = context.applicationContext.getSharedPreferences("stream_core_relays", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context)

    fun list(): List<Entry> {
        val a = JSONArray(prefs.getString("relays", "[]"))
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val name = o.getString("name")
            Entry(name, RelaySource(o.getString("url"), o.optString("user").ifBlank { null }, secrets.get(pwKey(name)), o.optBoolean("audio", true)))
        }
    }

    fun save(entry: Entry) {
        val others = list().filter { it.name != entry.name }
        write(others + entry)
        secrets.put(pwKey(entry.name), entry.source.password)
    }

    fun remove(name: String) { write(list().filter { it.name != name }); secrets.put(pwKey(name), null) }

    private fun write(entries: List<Entry>) {
        val a = JSONArray()
        entries.forEach { e -> a.put(JSONObject().put("name", e.name).put("url", e.source.url).put("user", e.source.user ?: "").put("audio", e.source.withAudio)) }
        prefs.edit().putString("relays", a.toString()).apply()
    }

    private fun pwKey(name: String) = "relay_pw_$name"
}
