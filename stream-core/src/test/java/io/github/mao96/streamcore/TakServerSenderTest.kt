package io.github.mao96.streamcore

import io.github.mao96.streamcore.cot.TakPackage
import io.github.mao96.streamcore.cot.TakServerSender
import io.github.mao96.streamcore.secure.CertImport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/** End to end over real TLS with client authentication, like TAK Server's port 8089. */
class TakServerSenderTest {
    private val pkg = TakPackage.parseZip(javaClass.classLoader!!.getResourceAsStream("tak/package-zip.bin")!!.readBytes())

    @Test fun sendsCotWithClientCertificate() = runBlocking {
        // The fixture's one self-signed certificate plays server identity, client identity and CA.
        val ks = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(pkg.clientP12), pkg.clientPassword!!.toCharArray()) }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pkg.clientPassword!!.toCharArray()) }
        val ca = CertImport.parse(pkg.trustP12!!, pkg.trustPassword!!.toCharArray())
        val trust = CertImport.trustManager(ca)
        // Server side: trusts client certificates issued by the CA (the app's trust manager only judges servers).
        val serverTrust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); setCertificateEntry("ca", ca[0]) })
        }
        val serverCtx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, serverTrust.trustManagers, null) }
        val server = (serverCtx.serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply { needClientAuth = true }
        var received = ""
        val t = thread {
            server.accept().use { s ->
                val buf = StringBuilder()
                val inp = s.getInputStream()
                while (!buf.contains("</event>")) { val b = inp.read(); if (b < 0) break; buf.append(b.toChar()) }
                received = buf.toString()
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val id = TakPackage.identity(pkg.clientP12!!, pkg.clientPassword!!)
        val sender = TakServerSender(scope, "127.0.0.1", server.localPort, id.keyManagers, trust) {
            """<event version="2.0" uid="x" type="a-f-G"><detail><contact callsign="CAM-1"/></detail></event>"""
        }
        sender.start()
        withTimeout(15_000) { sender.state.first { it is TakServerSender.State.Connected } }
        t.join(15_000)
        sender.stop(); scope.cancel(); server.close()
        assertTrue(received, received.contains("callsign=\"CAM-1\""))
    }
}
