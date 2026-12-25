package io.github.mao96.streamcore.cot

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Sends CoT position reports to a TAK Server over its TLS streaming port (normally 8089), signed
 * in with the device's client certificate, so ATAK users anywhere on that server see the camera
 * operator and the camera's view. Reconnects with back-off. Optional: only runs when the user
 * imported a client certificate and turned it on.
 */
class TakServerSender(
    private val scope: CoroutineScope,
    private val host: String,
    private val port: Int,
    private val keyManagers: Array<KeyManager>,
    private val trust: X509TrustManager,
    private val intervalMs: Long = INTERVAL_MS,
    /** Quiet this long: ask the server for a sign of life (TAK ping, answered with a pong). */
    private val pingAfterMs: Long = PING_AFTER_MS,
    /** Quiet this long after it had answered before: the link is dead even if TCP has not noticed. */
    private val deadAfterMs: Long = DEAD_AFTER_MS,
    /** Next CoT event as XML, or null when there is nothing to send yet (no GPS fix). */
    private val nextEvent: () -> String?,
) {
    sealed class State {
        data object Connecting : State()
        data object Connected : State()
        data class Failed(val reason: String, val retryInS: Int) : State()
    }

    private val _state = MutableStateFlow<State>(State.Connecting)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            var backoff = 2
            while (isActive) {
                _state.value = State.Connecting
                try {
                    val ctx = SSLContext.getInstance("TLS").apply { init(keyManagers, arrayOf(trust), null) }
                    (ctx.socketFactory.createSocket() as SSLSocket).use { s ->
                        s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                        s.soTimeout = CONNECT_TIMEOUT_MS
                        s.startHandshake()
                        s.soTimeout = 0
                        _state.value = State.Connected
                        backoff = 2
                        // The server also streams everyone else's CoT to us: read and drop it, so it
                        // never sees us as a stalled client. End of stream means the server hung up.
                        val closed = java.util.concurrent.atomic.AtomicBoolean(false)
                        // A link that dies without a reset (radio lost, server pulled) looks fine to
                        // TCP for many minutes while every report is lost. Track when the server last
                        // sent anything; once it has shown it answers, silence means a dead link.
                        val connectedAt = System.currentTimeMillis()
                        val lastRx = java.util.concurrent.atomic.AtomicLong(0)
                        val reader = launch {
                            val buf = ByteArray(8192)
                            runCatching { while (s.inputStream.read(buf) >= 0) lastRx.set(System.currentTimeMillis()) }
                            closed.set(true)
                        }
                        try {
                            val out = s.outputStream
                            var pingedAt = 0L
                            while (isActive && !closed.get()) {
                                val now = System.currentTimeMillis()
                                val heard = lastRx.get()
                                val quietMs = now - maxOf(heard, connectedAt)
                                if (heard > 0 && quietMs > deadAfterMs) throw java.io.IOException("server stopped answering")
                                if (quietMs > pingAfterMs && now - pingedAt > pingAfterMs) {
                                    out.write(CotEvent.ping(now).toByteArray()); out.flush(); pingedAt = now
                                }
                                nextEvent()?.let { out.write(it.toByteArray()); out.flush() }
                                delay(intervalMs)
                            }
                            if (closed.get()) throw java.io.IOException("server closed the connection")
                        } finally {
                            reader.cancel()
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val reason = generateSequence<Throwable>(e) { it.cause }.last().let { it.message ?: it.javaClass.simpleName }
                    _state.value = State.Failed(reason, backoff)
                    delay(backoff * 1000L)
                    backoff = (backoff * 2).coerceAtMost(30)
                }
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    /** Drops the current connection (if any) and connects again right away. */
    fun restart() { if (job != null) { stop(); start() } }

    private companion object {
        const val INTERVAL_MS = 5_000L
        const val PING_AFTER_MS = 30_000L
        const val DEAD_AFTER_MS = 75_000L
        const val CONNECT_TIMEOUT_MS = 10_000
    }
}
