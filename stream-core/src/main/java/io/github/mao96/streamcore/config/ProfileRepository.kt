package io.github.mao96.streamcore.config

import android.content.Context
import androidx.core.content.edit
import io.github.mao96.streamcore.secure.SecretStore
import org.json.JSONArray
import org.json.JSONObject

/** Persists the server profile. The key goes to [SecretStore]; the rest to plain prefs. */
class ProfileRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("stream_core_profile", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context)

    fun load(): ServerProfile? {
        val json = prefs.getString(KEY_PROFILE, null) ?: return null
        val o = JSONObject(json)
        if (o.optBoolean("custom")) return secrets.get(SECRET_CUSTOM)?.let { ServerProfile.custom(it) }
        val key = secrets.get(SECRET_KEY) ?: return null
        val hosts = o.getJSONArray("hosts").let { a -> (0 until a.length()).map { a.getString(it) } }
        return ServerProfile(
            device = o.getString("dev"),
            key = key,
            hosts = hosts,
            tlsHost = o.optString("tls").ifBlank { null },
            srtEnabled = o.optBoolean("srt"),
        )
    }

    /** Saves [profile] as the current receiver; [name] is the user's label for it in the saved list. */
    fun save(profile: ServerProfile, name: String? = null) {
        remember(profile, name)
        profile.customUrl?.let { url ->
            secrets.put(SECRET_CUSTOM, url); secrets.put(SECRET_KEY, null)
            prefs.edit { putString(KEY_PROFILE, JSONObject().put("custom", true).toString()) }
            return
        }
        secrets.put(SECRET_CUSTOM, null)
        secrets.put(SECRET_KEY, profile.key)
        val o = JSONObject()
            .put("dev", profile.device)
            .put("hosts", JSONArray(profile.hosts))
            .put("tls", profile.tlsHost ?: "")
            .put("srt", profile.srtEnabled)
        prefs.edit().putString(KEY_PROFILE, o.toString()).apply()
    }

    /** Forgets the current server only; the history of earlier servers stays. */
    fun clear() {
        val hist = prefs.getString(KEY_HISTORY, null)
        prefs.edit().clear().putString(KEY_HISTORY, hist).apply(); secrets.put(SECRET_KEY, null); secrets.put(SECRET_CUSTOM, null)
    }

    /** Servers imported before, newest first (the current one included). */
    fun history(): List<ProfileHistory.Entry> {
        if (!prefs.contains(KEY_HISTORY)) {
            // Up to 0.19 there was no history: start it with the server already set up.
            prefs.edit { putString(KEY_HISTORY, "[]") }
            load()?.let { remember(it) }
        }
        return ProfileHistory.decode(prefs.getString(KEY_HISTORY, null))
    }

    /** Makes an earlier server the current one again. Returns false if its secret is gone. */
    fun use(id: String): Boolean {
        val e = history().firstOrNull { it.id == id } ?: return false
        val p = e.toProfile(secrets.get(histKey(id)), secrets.get(histUrl(id))) ?: return false
        save(p); return true
    }

    fun forget(id: String) {
        secrets.put(histKey(id), null); secrets.put(histUrl(id), null)
        prefs.edit { putString(KEY_HISTORY, ProfileHistory.encode(history().filterNot { it.id == id })) }
    }

    private fun remember(p: ServerProfile, name: String? = null) {
        // Re-saving without a name (e.g. switching back from the list) keeps the name given before.
        val e = ProfileHistory.entryFor(p, name).let { e -> if (e.name == null) e.copy(name = history().firstOrNull { it.id == e.id }?.name) else e }
        if (e.custom) secrets.put(histUrl(e.id), p.customUrl) else secrets.put(histKey(e.id), p.key)
        val list = ProfileHistory.upsert(history(), e)
        // Drop the secrets of entries pushed out of the list.
        history().filter { old -> list.none { it.id == old.id } }.forEach { secrets.put(histKey(it.id), null); secrets.put(histUrl(it.id), null) }
        prefs.edit { putString(KEY_HISTORY, ProfileHistory.encode(list)) }
    }

    private fun histKey(id: String) = "hist_key_$id"
    private fun histUrl(id: String) = "hist_url_$id"

    var srtPassphrase: String?
        get() = secrets.get(SECRET_SRT)
        set(v) = secrets.put(SECRET_SRT, v)

    /** Optional second server's publish URL (may hold a stream key, so kept with the secrets). */
    var secondaryUrl: String?
        get() = secrets.get(SECRET_SECOND)
        set(v) = secrets.put(SECRET_SECOND, v?.trim()?.ifEmpty { null })

    private companion object {
        const val SECRET_SECOND = "second_url"
        const val KEY_PROFILE = "profile"
        const val KEY_HISTORY = "history"
        const val SECRET_KEY = "push_key"
        const val SECRET_SRT = "srt_passphrase"
        const val SECRET_CUSTOM = "custom_url"
    }
}
