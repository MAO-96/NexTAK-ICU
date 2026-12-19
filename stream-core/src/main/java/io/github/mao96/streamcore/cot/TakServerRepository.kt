package io.github.mao96.streamcore.cot

import android.content.Context
import androidx.core.content.edit
import io.github.mao96.streamcore.secure.SecretStore
import java.io.File

/**
 * The optional TAK Server connection: host, port, the client certificate (.p12, itself encrypted
 * by its password) in app-private storage, and its password in the Android Keystore-backed
 * [SecretStore]. Nothing here is uploaded anywhere except the TLS handshake with that server.
 */
class TakServerRepository(context: Context) {
    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("stream_core_tak", Context.MODE_PRIVATE)
    private val secrets = SecretStore(ctx)
    private val p12File = File(ctx.filesDir, "tak_client.p12")

    data class Config(val host: String, val port: Int, val p12: ByteArray, val password: String, val subject: String)

    fun load(): Config? {
        val host = prefs.getString("host", null) ?: return null
        val pw = secrets.get(SECRET_PW) ?: return null
        val p12 = runCatching { p12File.readBytes() }.getOrNull() ?: return null
        return Config(host, prefs.getInt("port", TakPackage.DEFAULT_PORT), p12, pw, prefs.getString("subject", "") ?: "")
    }

    fun save(c: Config) {
        p12File.writeBytes(c.p12)
        secrets.put(SECRET_PW, c.password)
        prefs.edit { putString("host", c.host); putInt("port", c.port); putString("subject", c.subject) }
    }

    fun clear() {
        p12File.delete()
        secrets.put(SECRET_PW, null)
        prefs.edit { clear() }
    }

    private companion object { const val SECRET_PW = "tak_p12_password" }
}
