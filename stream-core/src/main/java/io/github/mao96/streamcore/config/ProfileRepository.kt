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

    fun save(profile: ServerProfile) {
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

    fun clear() { prefs.edit().clear().apply(); secrets.put(SECRET_KEY, null); secrets.put(SECRET_CUSTOM, null) }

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
        const val SECRET_KEY = "push_key"
        const val SECRET_SRT = "srt_passphrase"
        const val SECRET_CUSTOM = "custom_url"
    }
}
