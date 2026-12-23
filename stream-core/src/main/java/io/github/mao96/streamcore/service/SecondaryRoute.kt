package io.github.mao96.streamcore.service

import com.pedro.common.ConnectChecker
import io.github.mao96.streamcore.config.SecondaryServer
import io.github.mao96.streamcore.config.UrlBuilder
import io.github.mao96.streamcore.diag.EventLog
import io.github.mao96.streamcore.select.ReconnectPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The second server's connection: connects once the encoders run, retries on its own with
 * back-off, and never touches the main route. Main thread only.
 */
internal class SecondaryRoute(
    private val scope: CoroutineScope,
    private val url: String,
    private val connect: (String) -> Unit,
    private val disconnect: () -> Unit,
    private val onStatus: (SecondaryStatus?) -> Unit,
) : ConnectChecker {

    private val policy = ReconnectPolicy()
    private var retryJob: Job? = null
    private val label = SecondaryServer.label(url)

    /** Between [start] and [stop]: the user wants the second stream. */
    var wanted = false
        private set
    var open = false
        private set

    fun start() {
        if (wanted) return
        wanted = true
        policy.first(1)
        EventLog.log("[2nd] start $label")
        open()
    }

    fun stop() {
        if (wanted) EventLog.log("[2nd] stop")
        wanted = false
        retryJob?.cancel()
        if (open) { disconnect(); open = false }
        onStatus(null)
    }

    /** The second server cannot take this stream (codec): stop trying until the next start. */
    fun unsupported(reason: String) {
        EventLog.log("[2nd] $label: $reason")
        retryJob?.cancel()
        open = false
        publish(current.copy(state = SecondaryStatus.State.UNSUPPORTED, lastError = reason))
    }

    /** Network came back or changed: retry now instead of waiting out the back-off. */
    fun onNetworkChanged() {
        if (!wanted || current.state == SecondaryStatus.State.AUTH_FAILED || current.state == SecondaryStatus.State.UNSUPPORTED) return
        policy.onNetworkChanged(1)
        if (open) { disconnect(); open = false }
        open()
    }

    private var current = SecondaryStatus(SecondaryStatus.State.CONNECTING, label)

    private fun publish(s: SecondaryStatus) { current = s; onStatus(s) }

    private fun open() {
        if (!wanted) return
        retryJob?.cancel()
        publish(current.copy(state = SecondaryStatus.State.CONNECTING))
        if (open) disconnect()
        open = true
        connect(url)
    }

    private fun failed(reason: String, auth: Boolean) {
        if (!wanted) return
        val clean = UrlBuilder.redact(reason)
        EventLog.log("[2nd] failed $label: $clean")
        if (open) { disconnect(); open = false }
        when (val a = policy.onFailure(1, auth || ReconnectPolicy.looksLikeAuthFailure(reason))) {
            is ReconnectPolicy.Action.TryCandidate -> {
                val wait = maxOf(a.delayMs, MIN_RETRY_MS)
                publish(current.copy(state = SecondaryStatus.State.RETRYING, lastError = clean))
                retryJob = scope.launch { delay(wait); open() }
            }
            ReconnectPolicy.Action.StopAuthFailed -> {
                EventLog.log("[2nd] rejected ${ReconnectPolicy.AUTH_STRIKES} times: stopped")
                publish(current.copy(state = SecondaryStatus.State.AUTH_FAILED, lastError = clean))
            }
            ReconnectPolicy.Action.WaitForNetwork -> publish(current.copy(state = SecondaryStatus.State.RETRYING, lastError = clean))
        }
    }

    // ---- ConnectChecker (library threads) ----

    override fun onConnectionStarted(url: String) {}
    override fun onAuthSuccess() {}
    override fun onNewBitrate(bitrate: Long) {}

    override fun onConnectionSuccess() { scope.launch {
        if (!wanted) return@launch
        policy.onConnected()
        EventLog.log("[2nd] connected $label")
        publish(current.copy(state = SecondaryStatus.State.LIVE, lastError = null))
    } }

    override fun onConnectionFailed(reason: String) { scope.launch { failed(reason, auth = false) } }

    override fun onDisconnect() { scope.launch {
        if (wanted && current.state == SecondaryStatus.State.LIVE) failed("disconnected", auth = false)
    } }

    override fun onAuthError() { scope.launch { failed("auth error", auth = true) } }

    private companion object {
        /** A lone server is retried no faster than this, so a dead backup does not churn. */
        const val MIN_RETRY_MS = 2000L
    }
}

/** State of the optional second server, for the status line. */
data class SecondaryStatus(val state: State, val label: String, val lastError: String? = null) {
    enum class State { CONNECTING, LIVE, RETRYING, AUTH_FAILED, UNSUPPORTED }
}
