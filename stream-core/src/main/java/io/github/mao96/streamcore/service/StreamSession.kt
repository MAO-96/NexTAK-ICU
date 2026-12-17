package io.github.mao96.streamcore.service

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.SurfaceView
import com.pedro.common.ConnectChecker
import com.pedro.common.StreamingStatsReport
import com.pedro.encoder.input.sources.video.Camera2Source
import com.pedro.library.generic.GenericStream
import com.pedro.library.util.BitrateAdapter
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.ServerProfile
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
 * One camera stream: picks a route, connects, falls back, reconnects, adapts bitrate.
 * Must be used from the main thread.
 */
class StreamSession(
    context: Context,
    private val scope: CoroutineScope,
    private val profile: ServerProfile,
    private var settings: StreamSettings,
    private val srtPassphrase: String?,
) : ConnectChecker {

    private val appContext = context.applicationContext
    private val stream = GenericStream(appContext, this)
    private val policy = ReconnectPolicy()
    private var candidates: List<Candidate> = emptyList()
    private var currentIndex = 0
    private var network: NetworkState = NetworkState(onLocalNetwork = false, vpnActive = false)
    private var retryJob: Job? = null
    private var wantStreaming = false
    private var thermalThrottled = false

    private val _status = MutableStateFlow(StreamStatus())
    val status: StateFlow<StreamStatus> = _status.asStateFlow()

    private val bitrateAdapter = BitrateAdapter { bitrate ->
        stream.setVideoBitrateOnFly(bitrate)
        _status.update { it.copy(targetBitrateBps = bitrate) }
    }.apply { setMaxBitrate(maxBitrate()) }

    private val thermalListener = PowerManager.OnThermalStatusChangedListener { s -> onThermal(s) }

    init {
        prepareEncoders()
        if (settings.frontCamera) (stream.videoSource as? Camera2Source)?.switchCamera()
        if (Build.VERSION.SDK_INT >= 29) {
            appContext.getSystemService(PowerManager::class.java)?.addThermalStatusListener(thermalListener)
        }
    }

    private fun maxBitrate() = if (thermalThrottled) settings.quality.lower().videoBitrate else settings.quality.videoBitrate

    private fun prepareEncoders(): Boolean {
        val q = settings.quality
        val video = stream.prepareVideo(
            width = q.width, height = q.height, bitrate = q.videoBitrate,
            fps = q.fps, iFrameInterval = q.keyframeIntervalSec,
        )
        val audio = if (settings.audioEnabled) {
            stream.prepareAudio(sampleRate = 44100, isStereo = false, bitrate = 96_000, echoCanceler = true, noiseSuppressor = true)
        } else true
        return video && audio
    }

    // ---- public API ----

    fun start(net: NetworkState) {
        wantStreaming = true
        network = net
        candidates = ProtocolSelector.candidates(profile, net, settings.lockedProtocol)
        act(policy.first(candidates.size))
    }

    fun stop() {
        wantStreaming = false
        retryJob?.cancel()
        if (stream.isStreaming) stream.stopStream()
        _status.value = StreamStatus(state = StreamStatus.State.IDLE)
    }

    fun onNetworkChanged(net: NetworkState) {
        if (net == network) return
        network = net
        if (!wantStreaming) return
        val st = _status.value.state
        if (st == StreamStatus.State.AUTH_FAILED) return
        candidates = ProtocolSelector.candidates(profile, net, settings.lockedProtocol)
        // Network changed: retry right away (also when a stream is up: a better route may exist,
        // and the old socket is probably dead).
        if (stream.isStreaming) stream.stopStream()
        act(policy.onNetworkChanged(candidates.size))
    }

    fun attachPreview(view: SurfaceView) { if (!stream.isOnPreview) stream.startPreview(view, true) }
    fun detachPreview() { if (stream.isOnPreview) stream.stopPreview() }

    fun switchCamera() = (stream.videoSource as? Camera2Source)?.switchCamera()
    fun setTorch(on: Boolean) = (stream.videoSource as? Camera2Source)?.let { if (on) it.enableLantern() else it.disableLantern() }
    fun setZoom(level: Float) = (stream.videoSource as? Camera2Source)?.setZoom(level)
    fun zoomRange() = (stream.videoSource as? Camera2Source)?.getZoomRange()

    fun release() {
        stop()
        if (Build.VERSION.SDK_INT >= 29) {
            appContext.getSystemService(PowerManager::class.java)?.removeThermalStatusListener(thermalListener)
        }
        stream.release()
    }

    // ---- route handling ----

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
                wantStreaming = false
                if (stream.isStreaming) stream.stopStream()
                _status.update { it.copy(state = StreamStatus.State.AUTH_FAILED, retryInMs = null) }
            }
            ReconnectPolicy.Action.WaitForNetwork ->
                _status.update { it.copy(state = StreamStatus.State.WAITING_FOR_NETWORK, candidate = null, retryInMs = null) }
        }
    }

    private fun connect(c: Candidate) {
        if (!wantStreaming) return
        val url = UrlBuilder.build(c.protocol, c.host, profile, settings.streamName, srtPassphrase)
        val client = stream.getStreamClient()
        if (c.protocol == Protocol.SRT) client.setDelay(settings.srtLatencyMs.toLong())
        _status.update { it.copy(state = StreamStatus.State.CONNECTING, candidate = c, retryInMs = null) }
        Log.i(TAG, "connecting ${UrlBuilder.redact(url)}")
        if (stream.isStreaming) stream.stopStream()
        stream.startStream(url)
    }

    private fun appendLog(msg: String) = _status.update { it.copy(log = (it.log + msg).takeLast(50)) }

    private fun failed(reason: String, auth: Boolean) {
        if (!wantStreaming) return
        val c = candidates.getOrNull(currentIndex)
        appendLog("${c?.protocol}@${c?.host}: ${UrlBuilder.redact(reason)}")
        _status.update { it.copy(lastError = UrlBuilder.redact(reason), connectedSinceMs = null) }
        if (stream.isStreaming) stream.stopStream()
        act(policy.onFailure(candidates.size, auth || ReconnectPolicy.looksLikeAuthFailure(reason)))
    }

    private fun onThermal(status: Int) {
        val hot = status >= PowerManager.THERMAL_STATUS_SEVERE
        if (hot == thermalThrottled) return
        thermalThrottled = hot
        bitrateAdapter.setMaxBitrate(maxBitrate())
        if (hot) stream.setVideoBitrateOnFly(maxBitrate())
        _status.update { it.copy(thermalThrottled = hot) }
    }

    // ---- ConnectChecker (called from RootEncoder threads) ----

    override fun onConnectionStarted(url: String) {}

    override fun onConnectionSuccess() = scope.launchMain {
        policy.onConnected()
        bitrateAdapter.reset()
        _status.update {
            it.copy(state = StreamStatus.State.STREAMING, connectedSinceMs = System.currentTimeMillis(), lastError = null, targetBitrateBps = maxBitrate())
        }
    }

    override fun onConnectionFailed(reason: String) = scope.launchMain { failed(reason, auth = false) }

    override fun onDisconnect() = scope.launchMain {
        if (wantStreaming && _status.value.state == StreamStatus.State.STREAMING) failed("disconnected", auth = false)
    }

    override fun onAuthError() = scope.launchMain { failed("auth error", auth = true) }

    override fun onAuthSuccess() {}

    override fun onNewBitrate(bitrate: Long) {
        bitrateAdapter.adaptBitrate(bitrate, stream.getStreamClient().hasCongestion(20f))
        _status.update { it.copy(bitrateBps = bitrate) }
    }

    override fun onStreamingStats(report: StreamingStatsReport) {
        _status.update { it.copy(congestionPercent = report.queueCongestionPercent, droppedVideoFrames = stream.getStreamClient().getDroppedVideoFrames()) }
    }

    private fun CoroutineScope.launchMain(block: () -> Unit) { launch { block() } }

    private companion object { const val TAG = "StreamSession" }
}
