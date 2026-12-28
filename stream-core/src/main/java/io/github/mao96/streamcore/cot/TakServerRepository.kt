package io.github.mao96.streamcore.cot

import android.content.Context
import androidx.core.content.edit
import io.github.mao96.streamcore.secure.CertImport
import io.github.mao96.streamcore.secure.SecretStore
import java.io.File
import java.security.cert.X509Certificate

/**
 * The TAK Servers the user has imported, and which one reports go to. Each keeps its host, port,
 * client certificate (.p12, itself encrypted by its password) and the server's CA certificates in
 * app-private storage; the .p12 password is in the Android Keystore-backed [SecretStore]. Nothing
 * here is uploaded anywhere except the TLS handshake with the chosen server.
 */
class TakServerRepository(context: Context) {
    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("stream_core_tak", Context.MODE_PRIVATE)
    private val secrets = SecretStore(ctx)

    data class Config(
        val host: String,
        val port: Int,
        val p12: ByteArray,
        val password: String,
        val subject: String,
        /** The server's own CA certificates (from the data package or a separate file); may be empty. */
        val trust: List<X509Certificate> = emptyList(),
        val id: String = TakServerList.idFor(host, port, subject),
    )

    /** All imported servers, most recently imported or chosen first. */
    fun list(): List<TakServerList.Entry> { migrate(); return TakServerList.decode(prefs.getString(KEY_LIST, null)) }

    fun activeId(): String? { migrate(); return prefs.getString(KEY_ACTIVE, null)?.takeIf { id -> list().any { it.id == id } } }

    /** The server reports go to, or null if none is imported. */
    fun load(): Config? = activeId()?.let { load(it) }

    fun load(id: String): Config? {
        val e = list().firstOrNull { it.id == id } ?: return null
        val pw = secrets.get(pwKey(id)) ?: return null
        val p12 = runCatching { p12File(id).readBytes() }.getOrNull() ?: return null
        val trust = runCatching { CertImport.fromPem(trustFile(id).readText()) }.getOrDefault(emptyList())
        return Config(e.host, e.port, p12, pw, e.subject, trust, id)
    }

    /** Adds or replaces a server (same address and certificate = same server) and makes it the active one. */
    fun save(c: Config) {
        p12File(c.id).writeBytes(c.p12)
        if (c.trust.isEmpty()) trustFile(c.id).delete() else trustFile(c.id).writeText(CertImport.toPem(c.trust))
        secrets.put(pwKey(c.id), c.password)
        val entry = TakServerList.Entry(c.id, c.host, c.port, c.subject, c.trust.isNotEmpty())
        prefs.edit { putString(KEY_LIST, TakServerList.encode(TakServerList.upsert(list(), entry))); putString(KEY_ACTIVE, c.id) }
    }

    fun select(id: String) {
        val all = list(); val e = all.firstOrNull { it.id == id } ?: return
        prefs.edit { putString(KEY_LIST, TakServerList.encode(TakServerList.upsert(all, e))); putString(KEY_ACTIVE, id) }
    }

    /** Forgets one server; if it was the active one, the next most recent becomes active. */
    fun remove(id: String) {
        p12File(id).delete(); trustFile(id).delete(); secrets.put(pwKey(id), null)
        val rest = list().filterNot { it.id == id }
        prefs.edit {
            putString(KEY_LIST, TakServerList.encode(rest))
            if (prefs.getString(KEY_ACTIVE, null) == id) { val next = rest.firstOrNull()?.id; if (next == null) remove(KEY_ACTIVE) else putString(KEY_ACTIVE, next) }
        }
    }

    fun clear() { list().forEach { remove(it.id) }; prefs.edit { clear() } }

    /** Versions up to 0.19 kept a single server under fixed names; move it into the list once. */
    private fun migrate() {
        if (prefs.contains(KEY_LIST)) return
        val host = prefs.getString("host", null)
        val old = File(ctx.filesDir, "tak_client.p12")
        val pw = secrets.get(LEGACY_PW)
        if (host == null || pw == null || !old.exists()) { prefs.edit { putString(KEY_LIST, "[]") }; return }
        val port = prefs.getInt("port", TakPackage.DEFAULT_PORT)
        val subject = prefs.getString("subject", "") ?: ""
        val id = TakServerList.idFor(host, port, subject)
        old.copyTo(p12File(id), overwrite = true); old.delete()
        secrets.put(pwKey(id), pw); secrets.put(LEGACY_PW, null)
        prefs.edit {
            remove("host"); remove("port"); remove("subject")
            putString(KEY_LIST, TakServerList.encode(listOf(TakServerList.Entry(id, host, port, subject, false))))
            putString(KEY_ACTIVE, id)
        }
    }

    private fun p12File(id: String) = File(ctx.filesDir, "tak_client_$id.p12")
    private fun trustFile(id: String) = File(ctx.filesDir, "tak_trust_$id.pem")
    private fun pwKey(id: String) = "tak_p12_password_$id"

    private companion object {
        const val KEY_LIST = "servers"
        const val KEY_ACTIVE = "active"
        const val LEGACY_PW = "tak_p12_password"
    }
}
