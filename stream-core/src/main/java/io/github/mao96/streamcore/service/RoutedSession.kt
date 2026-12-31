package io.github.mao96.streamcore.service

import io.github.mao96.streamcore.select.Unreachable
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

    /**
     * "WAN first, LAN as backup": when set, the stream moves to this LAN URL after the server route
     * has failed for [FALLBACK_AFTER_MS] while the phone is on Wi-Fi/LAN, and moves back once the
     * server answers again. Null = no backup.
     */
    protected open val fallbackLocalUrl: String? get() = null

    /**
     * Whether the server behind [url] answers, checked without streaming to it (a TCP connect).
     * Null when it cannot be told this way (SRT runs over UDP): then the server is simply tried again
     * every [BLIND_RETRY_MS].
     */
    protected open suspend fun probe(url: String): Boolean? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return@withContext null
        val port = if (u.port > 0) u.port else when (u.scheme?.lowercase()) {
            "rtmp" -> 1935; "rtmps" -> 443; "rtsp" -> 554; "rtsps" -> 322; else -> return@withContext null
        }
        if (u.scheme?.lowercase() == "srt") return@withContext null
        runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress(u.host, port), PROBE_TIMEOUT_MS) }; true }.getOrDefault(false)
    }

    protected open fun nowMs(): Long = System.currentTimeMillis()

    private var onFallback = false
    private var failingSinceMs: Long? = null
    private var fallbackCount = 0
    private var probeJob: Job? = null
    protected abstract fun closeRoute()
    protected abstract val isRouteOpen: Boolean

    /** Hook: whether this stream can use [c] at all (e.g. a codec the protocol cannot carry). */
    protected open fun usable(c: Candidate): Boolean = true

    /** Routes the receiver has on [net] that the current codecs can use; remembers if codecs ruled them all out. */
    private var codecBlocked = false
    private fun routes(net: NetworkState): List<Candidate> {
        val all = ProtocolSelector.candidates(profile, net, lockedProtocol)
        return all.filter(::usable).also { codecBlocked = all.isNotEmpty() && it.isEmpty() }
    }

    /** Hook: the network changed (called before the main route reacts). */
    protected open fun onNetworkChangedHook() {}

    /** Hook: connection established (e.g. reset bitrate adapter). */
    protected open fun onRouteUp() {}

    open fun start(net: NetworkState) {
        wantStreaming = true
        network = net
        resetFallback()
        localUrl?.let { connectLocal(it); return }
        candidates = routes(net)
        EventLog.log("[$streamName] start: ${candidates.size} route(s), ${describe(net)}")
        act(policy.first(candidates.size))
    }

    private fun describe(n: NetworkState) =
        "net=${if (!n.connected) "none" else if (n.onLocalNetwork) "wifi/lan" else "mobile"}${if (n.vpnActive) "+vpn" else ""}"

    open fun stop() {
        if (wantStreaming) EventLog.log("[$streamName] stop")
        wantStreaming = false
        retryJob?.cancel()
        resetFallback()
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
        if (onFallback) {
            val fb = fallbackLocalUrl
            // Still on a LAN: stay on the backup (reconnect it); LAN gone: back to the server.
            if (fb != null && net.onLocalNetwork) { if (isRouteOpen) closeRoute(); connectLocal(fb); return }
            leaveFallback("LAN gone")
        }
        candidates = routes(net)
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
            ReconnectPolicy.Action.WaitForNetwork -> {
                val why = if (codecBlocked) Unreachable.CODEC else ProtocolSelector.unreachable(profile, network, lockedProtocol)
                if (why != _status.value.unreachable) EventLog.log("[$streamName] no route on this network: $why")
                _status.update { it.copy(state = StreamStatus.State.WAITING_FOR_NETWORK, candidate = null, retryInMs = null, unreachable = why) }
            }
        }
    }

    private fun connect(c: Candidate) {
        if (!wantStreaming) return
        val url = profile.customUrl?.let { UrlBuilder.custom(it, streamName) }
            ?: UrlBuilder.build(c.protocol, c.host, profile, streamName, srtPassphrase)
        _status.update { it.copy(state = StreamStatus.State.CONNECTING, candidate = c, retryInMs = null, unreachable = null) }
        if (isRouteOpen) closeRoute()
        openRoute(url, c)
    }

    private fun connectLocal(url: String) {
        if (!wantStreaming) return
        _status.update { it.copy(state = StreamStatus.State.CONNECTING, candidate = null, retryInMs = null, localUrl = url, unreachable = null) }
        if (isRouteOpen) closeRoute()
        openRoute(url, null)
    }

    private fun failed(reason: String, auth: Boolean) {
        if (!wantStreaming) return
        val local = localUrl ?: fallbackLocalUrl?.takeIf { onFallback }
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
        val isAuth = auth || ReconnectPolicy.looksLikeAuthFailure(reason)
        val since = failingSinceMs ?: nowMs().also { failingSinceMs = it }
        val fb = fallbackLocalUrl
        if (fb != null && !isAuth && network.onLocalNetwork && nowMs() - since >= FALLBACK_AFTER_MS) { enterFallback(fb); return }
        act(policy.onFailure(candidates.size, isAuth))
    }

    private fun enterFallback(url: String) {
        onFallback = true
        fallbackCount++
        retryJob?.cancel()
        EventLog.log("[$streamName] server unreachable for ${FALLBACK_AFTER_MS / 1000} s: LAN backup $url")
        _status.update { it.copy(lanFallback = true) }
        connectLocal(url)
        // Each fallback in a row waits longer before trying the server again, so a flaky link does not flap.
        val dwell = (MIN_DWELL_MS shl (fallbackCount - 1).coerceAtMost(3)).coerceAtMost(MAX_DWELL_MS)
        probeJob?.cancel()
        probeJob = scope.launch {
            delay(dwell)
            var good = 0
            val started = nowMs()
            while (onFallback && wantStreaming) {
                val url0 = serverUrl()
                val r = url0?.let { probe(it) }
                good = if (r == true) good + 1 else 0
                if (good >= 2 || (r == null && nowMs() - started >= BLIND_RETRY_MS - dwell)) { leaveFallback("server answers"); retryServer(); break }
                delay(PROBE_EVERY_MS)
            }
        }
    }

    private fun leaveFallback(why: String) {
        if (!onFallback) return
        onFallback = false
        probeJob?.cancel(); probeJob = null
        failingSinceMs = null
        EventLog.log("[$streamName] leaving LAN backup: $why")
        _status.update { it.copy(lanFallback = false, localUrl = null) }
    }

    private fun retryServer() {
        if (!wantStreaming) return
        if (isRouteOpen) closeRoute()
        candidates = routes(network)
        act(policy.first(candidates.size))
    }

    private fun resetFallback() {
        onFallback = false; failingSinceMs = null; fallbackCount = 0
        probeJob?.cancel(); probeJob = null
    }

    /** The URL the server route would use first, for [probe]. */
    private fun serverUrl(): String? {
        val c = candidates.firstOrNull() ?: return null
        return profile.customUrl?.let { UrlBuilder.custom(it, streamName) } ?: UrlBuilder.build(c.protocol, c.host, profile, streamName, srtPassphrase)
    }

    // ---- ConnectChecker (called on library threads) ----

    override fun onConnectionStarted(url: String) {}
    override fun onAuthSuccess() {}

    override fun onConnectionSuccess() { scope.launch {
        policy.onConnected()
        if (!onFallback) { failingSinceMs = null; fallbackCount = 0 }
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

    companion object {
        private const val LOCAL_RETRY_MS = 3000L
        /** How long the server route must keep failing before the LAN backup takes over. */
        const val FALLBACK_AFTER_MS = 10_000L
        /** Shortest stay on the backup before the server is checked; doubles for each fallback in a row. */
        const val MIN_DWELL_MS = 30_000L
        const val MAX_DWELL_MS = 240_000L
        const val PROBE_EVERY_MS = 10_000L
        /** With no way to check the server (SRT), go back and try it after this long on the backup. */
        const val BLIND_RETRY_MS = 120_000L
        private const val PROBE_TIMEOUT_MS = 3000
    }
}
