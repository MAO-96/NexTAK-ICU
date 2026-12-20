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
    private var videoBaseMs = -1L
    private var audioBaseMs = -1L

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

    override fun closeRoute() { pushReady = false; push?.disconnect(); push = null }
    override val isRouteOpen: Boolean get() = push != null
    override fun onRouteUp() { pushReady = true; waitingKeyframe = true }

    // ---- pull side ----

    private fun startPull() {
        if (pullJob?.isActive == true) return
        pullStop.set(false)
        pullJob = scope.launch(Dispatchers.IO) {
            var backoff = 1000L
            while (isActive && !pullStop.get()) {
                val ok = runCatching { pullOnce() }.onFailure { Log.w(TAG, "pull failed: ${it.message}") }.isSuccess
                if (pullStop.get()) break
                sourceLost(if (ok) "source ended" else "source unreachable")
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(15_000)
            }
        }
    }

    private fun pullOnce() {
        val uri = URI(source.url)
        val port = if (uri.port > 0) uri.port else 554
        Socket().use { socket ->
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
            videoBaseMs = -1; audioBaseMs = -1
            val firstTime = sdp == null
            sdp = info
            scope.launch {
                val net = pendingNet ?: return@launch
                // (Re)start pushing with the source's parameters.
                if (firstTime || !isRouteOpen) super@RelaySession.start(net)
            }
        }

        override fun onRtspVideoNalUnitReceived(data: ByteArray, offset: Int, length: Int, timestamp: Long) {
            val p = push ?: return
            if (!pushReady) return
            val key = Nal.isKeyframe(codec, data, offset, length)
            if (waitingKeyframe && !key) return
            waitingKeyframe = false
            if (videoBaseMs < 0) videoBaseMs = timestamp
            p.sendVideo(Nal.withStartCode(data, offset, length), (timestamp - videoBaseMs) * 1000, key)
        }

        override fun onRtspAudioSampleReceived(data: ByteArray, offset: Int, length: Int, timestamp: Long) {
            val p = push ?: return
            if (!pushReady || waitingKeyframe) return
            if (audioBaseMs < 0) audioBaseMs = timestamp
            p.sendAudio(data.copyOfRange(offset, offset + length), (timestamp - audioBaseMs) * 1000)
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

    private companion object { const val TAG = "RelaySession" }
}
