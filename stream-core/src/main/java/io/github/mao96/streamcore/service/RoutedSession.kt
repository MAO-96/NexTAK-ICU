package io.github.mao96.streamcore.service

import io.github.mao96.streamcore.diag.EventLog
import com.pedro.common.ConnectChecker
import com.pedro.common.StreamingStatsReport
import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.config.StreamName
import io.github.mao96.streamcore.config.UrlBuilder
import io.github.mao96.streamcore.select.Candidate
import io.github.mao96.streamcore.select.NetworkState
import io.github.mao96.streamcore.select.ProtocolSelector
import io.github.mao96.streamcore.select.ReconnectPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Route handling shared by every kind of push (camera, screen, USB, relay):
 * pick candidates, connect, fall back, back off, stop on auth failure, retry on network change.
 * Subclasses only open and close the actual connection. Main thread only.
 */
abstract class RoutedSession(
    protected val scope: CoroutineScope,
    protected val profile: ServerProfile,
    streamName: String,
    private val lockedProtocol: io.github.mao96.streamcore.config.Protocol?,
    private val srtPassphrase: String?,
) : ConnectChecker {

    var streamName: String = streamName
        private set

    private val policy = ReconnectPolicy()
    private var candidates: List<Candidate> = emptyList()
    private var currentIndex = 0
    private var network: NetworkState = NetworkState(onLocalNetwork = false, vpnActive = false)
    private var retryJob: Job? = null
    protected var wantStreaming = false
        private set

    protected val _status = MutableStateFlow(StreamStatus())
    val status: StateFlow<StreamStatus> = _status.asStateFlow()

    /** Open the push connection to [url]. Results arrive through [ConnectChecker]. */
    protected abstract fun openRoute(url: String, candidate: Candidate?)

    /** When set, push only to this URL (e.g. LAN UDP multicast) instead of the server; no fallback. */
    protected open val localUrl: String? get() = null
    protected abstract fun closeRoute()
    protected abstract val isRouteOpen: Boolean

    /** Hook: whether this stream can use [c] at all (e.g. a codec the protocol cannot carry). */
    protected open fun usable(c: Candidate): Boolean = true

    /** Hook: the network changed (called before the main route reacts). */
    protected open fun onNetworkChangedHook() {}

    /** Hook: connection established (e.g. reset bitrate adapter). */
    protected open fun onRouteUp() {}

    open fun start(net: NetworkState) {
        wantStreaming = true
        network = net
        localUrl?.let { connectLocal(it); return }
        candidates = ProtocolSelector.candidates(profile, net, lockedProtocol).filter(::usable)
        EventLog.log("[$streamName] start: ${candidates.size} route(s), ${describe(net)}")
        act(policy.first(candidates.size))
    }

    private fun describe(n: NetworkState) =
        "net=${if (!n.connected) "none" else if (n.onLocalNetwork) "wifi/lan" else "mobile"}${if (n.vpnActive) "+vpn" else ""}"

    open fun stop() {
        if (wantStreaming) EventLog.log("[$streamName] stop")
        wantStreaming = false
        retryJob?.cancel()
        if (isRouteOpen) closeRoute()
        // Keep local facts (mute, video size, heat) that do not depend on the connection.
        _status.value = _status.value.let { StreamStatus(state = StreamStatus.State.IDLE, muted = it.muted, videoSize = it.videoSize, codecs = it.codecs, thermalThrottled = it.thermalThrottled, lowBatteryThrottled = it.lowBatteryThrottled, batteryPercent = it.batteryPercent, charging = it.charging, batteryTempC = it.batteryTempC) }
    }

    fun onNetworkChanged(net: NetworkState) {
        if (net == network) return
        network = net
        if (wantStreaming) EventLog.log("[$streamName] network changed: ${describe(net)}")
        onNetworkChangedHook()
        if (!wantStreaming || _status.value.state == StreamStatus.State.AUTH_FAILED) return
        localUrl?.let { if (isRouteOpen) closeRoute(); connectLocal(it); return }
        candidates = ProtocolSelector.candidates(profile, net, lockedProtocol).filter(::usable)
        if (isRouteOpen) closeRoute()
        act(policy.onNetworkChanged(candidates.size))
    }

    fun rename(name: String) {
        require(StreamName.isValid(name))
        streamName = name
    }

    private fun act(action: ReconnectPolicy.Action) {
        retryJob?.cancel()
        when (action) {
            is ReconnectPolicy.Action.TryCandidate -> {
                currentIndex = action.index
                val c = candidates[action.index]
                if (action.delayMs > 0) {
                    _status.update { it.copy(state = StreamStatus.State.RECONNECTING, candidate = c, retryInMs = action.delayMs) }
                    retryJob = scope.launch { delay(action.delayMs); connect(c) }
                } else connect(c)
            }
            ReconnectPolicy.Action.StopAuthFailed -> {
                EventLog.log("[$streamName] rejected by the server ${ReconnectPolicy.AUTH_STRIKES} times: stopped, key changed or revoked?")
                wantStreaming = false
                if (isRouteOpen) closeRoute()
                _status.update { it.copy(state = StreamStatus.State.AUTH_FAILED, retryInMs = null) }
            }
            ReconnectPolicy.Action.WaitForNetwork ->
                _status.update { it.copy(state = StreamStatus.State.WAITING_FOR_NETWORK, candidate = null, retryInMs = null) }
        }
    }

    private fun connect(c: Candidate) {
        if (!wantStreaming) return
        val url = profile.customUrl?.let { UrlBuilder.custom(it, streamName) }
            ?: UrlBuilder.build(c.protocol, c.host, profile, streamName, srtPassphrase)
        _status.update { it.copy(state = StreamStatus.State.CONNECTING, candidate = c, retryInMs = null) }
        if (isRouteOpen) closeRoute()
        openRoute(url, c)
    }

    private fun connectLocal(url: String) {
        if (!wantStreaming) return
        _status.update { it.copy(state = StreamStatus.State.CONNECTING, candidate = null, retryInMs = null, localUrl = url) }
        if (isRouteOpen) closeRoute()
        openRoute(url, null)
    }

    private fun failed(reason: String, auth: Boolean) {
        if (!wantStreaming) return
        val local = localUrl
        if (local != null) {
            _status.update { it.copy(state = StreamStatus.State.RECONNECTING, lastError = reason, connectedSinceMs = null, retryInMs = LOCAL_RETRY_MS, log = (it.log + "UDP: $reason").takeLast(50)) }
            EventLog.log("[$streamName] LAN output failed: $reason")
            if (isRouteOpen) closeRoute()
            retryJob?.cancel()
            retryJob = scope.launch { delay(LOCAL_RETRY_MS); connectLocal(local) }
            return
        }
        val c = candidates.getOrNull(currentIndex)
        val clean = UrlBuilder.redact(reason)
        _status.update { it.copy(lastError = clean, connectedSinceMs = null, log = (it.log + "${c?.protocol}@${c?.host}: $clean").takeLast(50)) }
        EventLog.log("[$streamName] failed ${c?.protocol}@${c?.host}: $clean")
        if (isRouteOpen) closeRoute()
        act(policy.onFailure(candidates.size, auth || ReconnectPolicy.looksLikeAuthFailure(reason)))
    }

    // ---- ConnectChecker (called on library threads) ----

    override fun onConnectionStarted(url: String) {}
    override fun onAuthSuccess() {}

    override fun onConnectionSuccess() { scope.launch {
        policy.onConnected()
        EventLog.log("[$streamName] connected ${_status.value.candidate?.protocol ?: "LAN"}")
        onRouteUp()
        _status.update { it.copy(state = StreamStatus.State.STREAMING, connectedSinceMs = System.currentTimeMillis(), lastError = null) }
    } }

    override fun onConnectionFailed(reason: String) { scope.launch { failed(reason, auth = false) } }

    override fun onDisconnect() { scope.launch {
        if (wantStreaming && _status.value.state == StreamStatus.State.STREAMING) failed("disconnected", auth = false)
    } }

    override fun onAuthError() { scope.launch { failed("auth error", auth = true) } }

    override fun onNewBitrate(bitrate: Long) { _status.update { it.copy(bitrateBps = bitrate) } }

    override fun onStreamingStats(report: StreamingStatsReport) {
        _status.update { it.copy(congestionPercent = report.queueCongestionPercent) }
    }

    private companion object { const val LOCAL_RETRY_MS = 3000L }
}
