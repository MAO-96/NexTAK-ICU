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
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/** The TAK Server link under the faults the field brings: hang-ups, restarts, refusals, dead links. */
class TakServerDropsTest {
    private val pkg = TakPackage.parseZip(javaClass.classLoader!!.getResourceAsStream("tak/package-zip.bin")!!.readBytes())
    private val ca = CertImport.parse(pkg.trustP12!!, pkg.trustPassword!!.toCharArray())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val servers = mutableListOf<SSLServerSocket>()

    @After fun tearDown() { scope.cancel(); servers.forEach { runCatching { it.close() } } }

    private fun server(port: Int = 0, trustClients: Boolean = true): SSLServerSocket {
        val ks = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(pkg.clientP12), pkg.clientPassword!!.toCharArray()) }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pkg.clientPassword!!.toCharArray()) }
        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); if (trustClients) setCertificateEntry("ca", ca[0]) }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trustStore) }
        val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, tmf.trustManagers, null) }
        return (ctx.serverSocketFactory.createServerSocket() as SSLServerSocket).apply {
            reuseAddress = true; bind(InetSocketAddress("127.0.0.1", port)); needClientAuth = true
        }.also { servers += it }
    }

    private fun sender(port: Int) = TakServerSender(
        scope, "127.0.0.1", port, TakPackage.identity(pkg.clientP12!!, pkg.clientPassword!!).keyManagers, CertImport.trustManager(ca),
        nextEvent = { """<event version="2.0" uid="x" type="a-f-G"><detail/></event>""" },
        intervalMs = 100, pingAfterMs = 300, deadAfterMs = 900,
    )

    /** Accepts connections in the background and hands each to [handle]; reports each accept. */
    private fun serve(srv: SSLServerSocket, accepted: LinkedBlockingQueue<Socket>, handle: (Socket) -> Unit) = thread(isDaemon = true) {
        while (!srv.isClosed) {
            val s = runCatching { srv.accept() }.getOrNull() ?: break
            accepted.add(s)
            thread(isDaemon = true) { runCatching { handle(s) } }
        }
    }

    /** Reads what the client sends and answers each TAK ping with a pong, like TAK Server. */
    private fun answerPings(s: Socket, stopAnsweringAfter: Int = Int.MAX_VALUE) {
        val inp = s.getInputStream(); val out = s.getOutputStream()
        val buf = StringBuilder(); var pongs = 0
        while (true) {
            val b = inp.read(); if (b < 0) return
            buf.append(b.toChar())
            if (buf.endsWith("</event>")) {
                if (buf.contains("t-x-c-t") && pongs < stopAnsweringAfter) {
                    out.write("""<event version="2.0" uid="takPong" type="t-x-c-t-r" how="h-g-i-g-o"><detail/></event>""".toByteArray()); out.flush(); pongs++
                }
                if (pongs >= stopAnsweringAfter) { while (true) Thread.sleep(1000) } // gone silent, socket left open
                buf.clear()
            }
        }
    }

    @Test fun reconnectsWhenTheServerHangsUp() = runBlocking {
        val srv = server(); val accepted = LinkedBlockingQueue<Socket>()
        serve(srv, accepted) { s -> s.getInputStream().read(); s.close() }
        val snd = sender(srv.localPort); snd.start()
        assertTrue("first connection", accepted.poll(10, TimeUnit.SECONDS) != null)
        assertTrue("reconnected after the hang-up", accepted.poll(10, TimeUnit.SECONDS) != null)
        snd.stop()
    }

    @Test fun comesBackAfterAServerRestart() = runBlocking {
        val first = server(); val port = first.localPort; val accepted = LinkedBlockingQueue<Socket>()
        serve(first, accepted) { answerPings(it) }
        val snd = sender(port); snd.start()
        withTimeout(10_000) { snd.state.first { it is TakServerSender.State.Connected } }
        first.close(); accepted.forEach { runCatching { it.close() } }
        withTimeout(10_000) { snd.state.first { it is TakServerSender.State.Failed } }
        Thread.sleep(1500)
        val second = server(port); val again = LinkedBlockingQueue<Socket>()
        serve(second, again) { answerPings(it) }
        assertTrue("reconnected to the restarted server", again.poll(20, TimeUnit.SECONDS) != null)
        withTimeout(10_000) { snd.state.first { it is TakServerSender.State.Connected } }
        snd.stop()
    }

    @Test fun reportsARefusedCertificate() = runBlocking {
        val srv = server(trustClients = false); val accepted = LinkedBlockingQueue<Socket>()
        serve(srv, accepted) { s -> runCatching { s.getInputStream().read() }; s.close() }
        val snd = sender(srv.localPort); snd.start()
        val failed = withTimeout(10_000) { snd.state.first { it is TakServerSender.State.Failed } } as TakServerSender.State.Failed
        assertTrue(failed.reason, failed.reason.isNotBlank())
        snd.stop()
    }

    @Test fun dropsALinkThatWentSilent() = runBlocking {
        val srv = server(); val accepted = LinkedBlockingQueue<Socket>()
        // Answers two pings, then neither reads nor closes: a link that died without a reset.
        serve(srv, accepted) { answerPings(it, stopAnsweringAfter = 2) }
        val snd = sender(srv.localPort); snd.start()
        assertTrue("first connection", accepted.poll(10, TimeUnit.SECONDS) != null)
        assertTrue("noticed the dead link and reconnected", accepted.poll(15, TimeUnit.SECONDS) != null)
        snd.stop()
    }

    @Test fun keepsALiveLinkThatAnswersPings() = runBlocking {
        val srv = server(); val accepted = LinkedBlockingQueue<Socket>()
        serve(srv, accepted) { answerPings(it) }
        val snd = sender(srv.localPort); snd.start()
        assertTrue(accepted.poll(10, TimeUnit.SECONDS) != null)
        Thread.sleep(4000)
        assertTrue("no reconnect while the server answers", accepted.isEmpty())
        assertTrue(snd.state.value is TakServerSender.State.Connected)
        snd.stop()
    }
}
