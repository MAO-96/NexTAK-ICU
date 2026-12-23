package io.github.mao96.streamcore.relay

import android.util.Log
import com.alexvas.rtsp.RtspClient
import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.select.Candidate
import io.github.mao96.streamcore.select.NetworkState
import io.github.mao96.streamcore.service.RoutedSession
import io.github.mao96.streamcore.service.StreamStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pulls an RTSP stream (IP camera, drone controller, encoder…) and re-publishes it to the
 * server without decoding or re-encoding: original quality, minimal battery use.
 *
 * Video: H.264 / H.265. Audio: AAC is forwarded; other audio codecs are dropped (video only).
 */
class RelaySession(
    scope: CoroutineScope,
    profile: ServerProfile,
    streamName: String,
    private val source: RelaySource,
    lockedProtocol: io.github.mao96.streamcore.config.Protocol? = null,
    srtPassphrase: String? = null,
    private val srtLatencyMs: Int = 1000,
    /** Extra CAs for servers with a private certificate (RTSPS/RTMPS), or null for system trust. */
    private val trust: javax.net.ssl.X509TrustManager? = null,
    /** Push over RTSP/UDP instead of TCP (plain RTSP only). Pulling the camera always uses TCP. */
    private val rtspUdp: Boolean = false,
) : RoutedSession(scope, profile, streamName, lockedProtocol, srtPassphrase) {

    private var pullJob: Job? = null
    private val pullStop = AtomicBoolean(false)
    @Volatile private var sdp: RtspClient.SdpInfo? = null
    @Volatile private var push: PushClient? = null
    @Volatile private var pushReady = false
    @Volatile private var waitingKeyframe = true
    private var pendingNet: NetworkState? = null
    // rtsp-client reports every RTP timestamp as if the clock were 90 kHz, in microseconds
    // ("TimestampMsec" = ticks × 1e6 / 90000). Video RTP clocks are 90 kHz, so that is real time;
    // audio clocks run at the sample rate and need rescaling (RelayTimestamps).
    private var videoBaseUs = -1L
    private val audioTs = RelayTimestamps.Audio()
    private val pictures = AccessUnits()
    @Volatile private var pullSocket: Socket? = null
    @Volatile private var lastSourceDataMs = 0L

    private val codec get() = if (sdp?.videoTrack?.videoCodec == RtspClient.VIDEO_CODEC_H265) Nal.Codec.H265 else Nal.Codec.H264

    /** Starts pulling; pushing starts as soon as the source describes its tracks. */
    override fun start(net: NetworkState) {
        pendingNet = net
        startPull()
        if (sdp != null) super.start(net)
        else _status.update { it.copy(state = StreamStatus.State.CONNECTING, lastError = null) }
    }

    override fun stop() {
        super.stop()
        pendingNet = null
        pullStop.set(true)
        pullJob?.cancel()
        pullJob = null
    }

    // ---- push side ----

    override fun openRoute(url: String, candidate: Candidate?) {
        candidate ?: return // relays always go to the server
        val info = sdp ?: return
        val v = info.videoTrack ?: return
        val audio = info.audioTrack?.takeIf { source.withAudio && it.audioCodec == RtspClient.AUDIO_CODEC_AAC }
            ?.let { PushClient.AudioConfig(it.sampleRateHz, it.channels > 1) }
        val c = PushClient(candidate.protocol, this, srtLatencyMs, trust, rtspUdp)
        val sps = v.sps ?: return
        c.configure(codec, sps, v.pps, v.vps, audio)
        waitingKeyframe = true
        push = c
        pushReady = false
        c.connect(url)
    }

    override fun closeRoute() { pushReady = false; healthJob?.cancel(); push?.disconnect(); push = null }
    override val isRouteOpen: Boolean get() = push != null
    override fun onRouteUp() {
        pushReady = true; waitingKeyframe = true
        // A relay cannot lower its bitrate, so a narrow uplink shows up only as a filling queue.
        // Surface it like the camera path does, or the status stays green while frames pile up.
        healthJob?.cancel()
        srtMonitor.reset()
        healthJob = scope.launch {
            while (isActive) {
                delay(1000)
                val p = push ?: break
                val congestion = p.srtRttUs()?.let(srtMonitor::sample) ?: p.queuePercent()
                _status.update { it.copy(congestionPercent = congestion, droppedVideoFrames = p.droppedVideoFrames) }
            }
        }
    }
    private var healthJob: Job? = null
    private val srtMonitor = io.github.mao96.streamcore.service.SrtLinkMonitor()

    // ---- pull side ----

    private fun startPull() {
        if (pullJob?.isActive == true) return
        pullStop.set(false)
        pullJob = scope.launch(Dispatchers.IO) {
            // A camera whose network dies mid-stream often leaves the TCP connection open and silent,
            // and the RTSP client then waits forever (seen locally: the relay stayed "streaming"
            // into nothing until stopped). Close the connection when no media comes for a while.
            val watchdog = launch {
                while (isActive) {
                    delay(1000)
                    val silentMs = System.currentTimeMillis() - lastSourceDataMs
                    if (sdp != null && silentMs > SOURCE_SILENCE_MS) {
                        Log.w(TAG, "source silent for $silentMs ms: reconnecting")
                        runCatching { pullSocket?.close() }
                        lastSourceDataMs = System.currentTimeMillis()
                    }
                }
            }
            var backoff = 1000L
            while (isActive && !pullStop.get()) {
                val began = System.currentTimeMillis()
                val ok = runCatching { pullOnce() }.onFailure { Log.w(TAG, "pull failed: ${it.message}") }.isSuccess
                if (pullStop.get()) break
                sourceLost(if (ok) "source ended" else "source unreachable")
                // After a long healthy pull, start the back-off over: a drop now is a new outage.
                if (System.currentTimeMillis() - began > 10_000) backoff = 1000L
                delay(backoff)
                // Cameras come back from a reboot in seconds and a retry costs one TCP connect, so keep it short.
                backoff = (backoff * 2).coerceAtMost(SOURCE_RETRY_MAX_MS)
            }
            watchdog.cancel()
        }
    }

    private fun pullOnce() {
        val uri = URI(source.url)
        val port = if (uri.port > 0) uri.port else 554
        Socket().use { socket ->
            pullSocket = socket
            lastSourceDataMs = System.currentTimeMillis()
            socket.connect(InetSocketAddress(uri.host, port), 5_000)
            socket.soTimeout = 10_000
            val b = RtspClient.Builder(socket, source.url, pullStop, listener)
                .requestVideo(true)
                .requestAudio(source.withAudio)
                .withUserAgent("NexTAK-ICU")
            if (source.user != null) b.withCredentials(source.user, source.password ?: "")
            b.build().execute() // blocks until stopped or failed
        }
    }

    private fun sourceLost(reason: String) = scope.launch {
        sdp = null
        if (wantStreaming || pendingNet != null) {
            if (isRouteOpen) closeRoute()
            _status.update { it.copy(state = StreamStatus.State.RECONNECTING, lastError = "$reason: ${source.url}", connectedSinceMs = null) }
        }
    }

    private val listener = object : RtspClient.RtspClientListener {
        override fun onRtspConnecting() {}

        override fun onRtspConnected(info: RtspClient.SdpInfo) {
            if (info.videoTrack?.sps == null) { Log.w(TAG, "source has no H.264/H.265 video"); return }
            lastSourceDataMs = System.currentTimeMillis()
            videoBaseUs = -1; pictures.clear(); audioTs.reset(info.audioTrack?.sampleRateHz ?: 0)
            val firstTime = sdp == null
            sdp = info
            scope.launch {
                val net = pendingNet ?: return@launch
                // (Re)start pushing with the source's parameters.
                if (firstTime || !isRouteOpen) super@RelaySession.start(net)
            }
        }

        override fun onRtspVideoNalUnitReceived(data: ByteArray, offset: Int, length: Int, timestamp: Long) {
            lastSourceDataMs = System.currentTimeMillis()
            if (push == null || !pushReady) { pictures.clear(); return }
            pictures.add(Nal.withStartCode(data, offset, length), timestamp, Nal.isKeyframe(codec, data, offset, length))?.let(::sendPicture)
        }

        private fun sendPicture(u: AccessUnits.Unit) {
            val p = push ?: return
            if (waitingKeyframe && !u.keyframe) return
            waitingKeyframe = false
            if (videoBaseUs < 0) videoBaseUs = u.timestampUs
            p.sendVideo(u.data, u.timestampUs - videoBaseUs, u.keyframe)
        }

        override fun onRtspAudioSampleReceived(data: ByteArray, offset: Int, length: Int, timestamp: Long) {
            val p = push ?: return
            if (!pushReady || waitingKeyframe || length <= 0) return
            val pts = audioTs.ptsUs(timestamp) ?: return
            p.sendAudio(data.copyOfRange(offset, offset + length), pts)
        }

        override fun onRtspApplicationDataReceived(data: ByteArray, offset: Int, length: Int, timestamp: Long) {}
        override fun onRtspDisconnecting() {}
        override fun onRtspDisconnected() {}
        override fun onRtspFailedUnauthorized() {
            scope.launch { _status.update { it.copy(lastError = "source rejected the user name or password") } }
            pullStop.set(true)
        }
        override fun onRtspFailed(message: String?) { Log.w(TAG, "source failed: $message") }
    }

    private companion object {
        const val TAG = "RelaySession"
        /** No video from the camera for this long: treat the connection as dead. */
        const val SOURCE_SILENCE_MS = 5_000L
        const val SOURCE_RETRY_MAX_MS = 4_000L
    }
}
