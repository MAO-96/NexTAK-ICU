package io.github.mao96.streamcore.config

import android.content.Context
import io.github.mao96.streamcore.secure.SecretStore
import org.json.JSONArray
import org.json.JSONObject

/** Persists the server profile. The key goes to [SecretStore]; the rest to plain prefs. */
class ProfileRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("stream_core_profile", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context)

    fun load(): ServerProfile? {
        val json = prefs.getString(KEY_PROFILE, null) ?: return null
        val key = secrets.get(SECRET_KEY) ?: return null
        val o = JSONObject(json)
        val hosts = o.getJSONArray("hosts").let { a -> (0 until a.length()).map { a.getString(it) } }
        return ServerProfile(
            device = o.getString("dev"),
            key = key,
            hosts = hosts,
            tlsHost = o.optString("tls").ifBlank { null },
            srtEnabled = o.optBoolean("srt"),
        )
    }

    fun save(profile: ServerProfile) {
        secrets.put(SECRET_KEY, profile.key)
        val o = JSONObject()
            .put("dev", profile.device)
            .put("hosts", JSONArray(profile.hosts))
            .put("tls", profile.tlsHost ?: "")
            .put("srt", profile.srtEnabled)
        prefs.edit().putString(KEY_PROFILE, o.toString()).apply()
    }

    fun clear() { prefs.edit().clear().apply(); secrets.put(SECRET_KEY, null) }

    var srtPassphrase: String?
        get() = secrets.get(SECRET_SRT)
        set(v) = secrets.put(SECRET_SRT, v)

    private companion object {
        const val KEY_PROFILE = "profile"
        const val SECRET_KEY = "push_key"
        const val SECRET_SRT = "srt_passphrase"
    }
}
