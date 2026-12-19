package io.github.mao96.streamcore.secure

import android.content.Context
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.ServerProfile
import java.io.File
import java.net.URI
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager

/** CA certificates the user imported, kept as PEM in app-private storage (they are public data). */
class TrustRepository(context: Context) {
    private val file = File(context.applicationContext.filesDir, "trusted_ca.pem")

    fun load(): List<X509Certificate> = runCatching { CertImport.fromPem(file.readText()) }.getOrDefault(emptyList())

    fun add(certs: List<X509Certificate>) {
        val all = (load() + certs).distinctBy { it.encoded.contentHashCode() }
        file.writeText(CertImport.toPem(all))
    }

    fun clear() { file.delete() }

    /** Null when nothing was imported, so the system defaults apply unchanged. */
    fun trustManager(): X509TrustManager? = load().takeIf { it.isNotEmpty() }?.let { CertImport.trustManager(it) }

    companion object {
        /** Where to test TLS for [p]: the encrypted host and port it would use, or null if none. */
        fun tlsTarget(p: ServerProfile): Pair<String, Int>? {
            p.customUrl?.let { u ->
                val uri = runCatching { URI(u) }.getOrNull() ?: return null
                val proto = Protocol.fromScheme(uri.scheme ?: "") ?: return null
                if (!proto.encrypted || proto == Protocol.SRT) return null
                val port = if (uri.port > 0) uri.port else if (proto == Protocol.RTSPS) 322 else 443
                return uri.host?.let { it to port }
            }
            return p.tlsHost?.let { it to p.ports.rtsps }
        }
    }
}
