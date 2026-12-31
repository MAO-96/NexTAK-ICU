package io.github.mao96.streamcore.service

import android.media.MediaFormat
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import com.pedro.encoder.input.gl.render.filters.`object`.TextObjectFilterRender
import com.pedro.encoder.utils.gl.TranslateTo
import com.pedro.library.base.recording.RecordController
import io.github.mao96.streamcore.diag.EventLog
import io.github.mao96.streamcore.geo.PositionTracker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import android.media.projection.MediaProjection
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.BatteryManager
import android.os.Build
import io.github.mao96.streamcore.power.PowerPolicy
import android.os.PowerManager
import android.view.SurfaceView
import com.pedro.common.StreamingStatsReport
import com.pedro.common.AudioCodec
import com.pedro.common.VideoCodec
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.input.sources.video.Camera2Source
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.pedro.encoder.input.video.CameraHelper
import com.pedro.encoder.input.video.CameraCallbacks
import android.util.Size
import android.view.MotionEvent
import android.view.View
import com.pedro.encoder.input.sources.video.ScreenSource
import com.pedro.extrasources.CameraUvcSource
import com.pedro.library.util.BitrateAdapter
import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.select.Candidate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.update

/**
 * One encoded stream (camera, USB device or screen) pushed to the server.
 * The input can be switched while live without dropping the connection.
 */
class StreamSession(
    context: Context,
    scope: CoroutineScope,
    profile: ServerProfile,
    private var settings: StreamSettings,
    srtPassphrase: String?,
    /** Optional second server getting the same encoded stream; null keeps the single-server path. */
    secondaryUrl: String? = null,
) : RoutedSession(scope, profile, settings.streamName, settings.lockedProtocol, srtPassphrase) {

    private val appContext = context.applicationContext
    private val stream = FanoutStream(appContext, this)

    // LAN output mode has no servers, so no second one either.
    private val secondary: SecondaryRoute? = secondaryUrl
        ?.takeIf { settings.localOutput == null && io.github.mao96.streamcore.config.SecondaryServer.check(it) == null }
        ?.let { url ->
            SecondaryRoute(
                scope, io.github.mao96.streamcore.config.UrlBuilder.custom(url, settings.streamName),
                connect = { u -> openSecondary(u) },
                disconnect = { stream.disconnectMirror() },
                onStatus = { s -> _status.update { it.copy(secondary = s) } },
            )
        }
    private val mirror = secondary?.let { stream.createMirror(it) }
    private var thermalThrottled = false
    private var projection: MediaProjection? = null

    var input: VideoInput = VideoInput.CAMERA
        private set

    val position = PositionTracker(appContext)
    private var overlay = OverlaySettings()
    private var overlayFilter: TextObjectFilterRender? = null
    private var overlayJob: Job? = null

    // Declared before anything that runs prepareEncoders() or maxBitrate() during construction.
    private var videoFormat = settings.videoFormat
    private var audioFormat = settings.audioFormat
    private val power = PowerPolicy()
    /** False when no video size worked: starting would crash inside the library, so it is refused. */
    private var encodersReady = false

    private val bitrateAdapter = BitrateAdapter { bitrate ->
        stream.setVideoBitrateOnFly(bitrate)
        _status.update { it.copy(targetBitrateBps = bitrate) }
    }.apply { setMaxBitrate(maxBitrate()) }

    private val thermalListener = PowerManager.OnThermalStatusChangedListener { s -> onThermal(s) }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = onBattery(i)
    }

    /** Pulled-out USB camera: go back to the phone camera so the stream keeps a picture. */
    private val usbDetachReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (input != VideoInput.USB) return
            useCamera()
            _status.update { it.copy(usbFellBack = true, log = (it.log + "USB: unplugged, back to phone camera").takeLast(50)) }
        }
    }

    /**
     * Another app or a video call can take the camera at any time. RootEncoder then just stops
     * getting frames: the stream stays up with a frozen picture and never recovers. Watch for it,
     * say so, and keep trying to reopen the camera until it is free again.
     */
    private val cameraCallbacks = object : CameraCallbacks {
        override fun onCameraChanged(facing: CameraHelper.Facing) {}
        override fun onCameraOpened() { scope.launch { cameraRetryJob?.cancel(); cameraRetryJob = null; _status.update { it.copy(cameraBusy = false) } } }
        override fun onCameraDisconnected() = cameraLost("taken by another app")
        override fun onCameraError(error: String) = cameraLost(error)
    }
    private var cameraRetryJob: Job? = null

    private fun cameraLost(why: String) {
        scope.launch {
            if (input != VideoInput.CAMERA) return@launch
            if (!_status.value.cameraBusy) {
                EventLog.log("camera lost: $why")
                _status.update { it.copy(cameraBusy = true, log = (it.log + "camera: $why").takeLast(50)) }
            }
            if (cameraRetryJob?.isActive == true) return@launch
            cameraRetryJob = scope.launch {
                while (isActive && _status.value.cameraBusy && input == VideoInput.CAMERA) {
                    delay(CAMERA_RETRY_MS)
                    val cam = camera() ?: break
                    // Opening blocks until the camera answers: keep it off the main thread.
                    withContext(Dispatchers.IO) { runCatching { cam.openCameraId(cam.getCurrentCameraId()) } }
                }
            }
        }
    }

    init {
        camera()?.setCameraCallback(cameraCallbacks)
        encodersReady = prepareEncoders()
        if (!encodersReady) {
            EventLog.log("encoders could not be prepared: streaming and recording are off for this session")
            _status.update { it.copy(state = StreamStatus.State.ERROR, lastError = "video encoder refused every size") }
        }
        // Without sound, announce a video-only stream. Otherwise SRT/MPEG-TS declares an AAC track
        // that never gets data, and MediaMTX waits for it forever: the stream never goes online.
        stream.main.client.setOnlyVideo(!settings.audioEnabled)
        mirror?.client?.setOnlyVideo(!settings.audioEnabled)
        if (settings.frontCamera) camera()?.switchCamera()
        if (Build.VERSION.SDK_INT >= 29) appContext.getSystemService(PowerManager::class.java)?.addThermalStatusListener(thermalListener)
        // ACTION_BATTERY_CHANGED is a protected system broadcast; sticky, so the current level arrives at once.
        appContext.registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { onBattery(it) }
        appContext.registerReceiver(usbDetachReceiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED))
    }

    private fun camera() = stream.videoSource as? Camera2Source
    private fun bitrateFor(q: io.github.mao96.streamcore.config.QualityPreset) =
        BitratePlan.video(q, videoFormat, settings.videoBitrateKbps, throttled = false, fps = settings.fps)
    private fun maxBitrate() = BitratePlan.video(settings.quality, videoFormat, settings.videoBitrateKbps, thermalThrottled || power.lowBattery, settings.fps)

    /**
     * Prepares the encoders at the wanted size and frame rate, stepping down (4K → 1080p → …,
     * 60 → 30 fps) when the device cannot do it, so a too-ambitious setting never blocks streaming.
     */
    private fun prepareEncoders(): Boolean {
        // AV1 has no MPEG-TS packetizer here (SRT, LAN UDP): use the next best codec for those routes.
        val srtOnly = settings.lockedProtocol == io.github.mao96.streamcore.config.Protocol.SRT || profile.customUrl?.startsWith("srt", ignoreCase = true) == true
        if (videoFormat == VideoFormat.AV1 && (settings.localOutput != null || srtOnly)) {
            videoFormat = VideoFormat.H265
        }
        // Likewise G.711 sound: MPEG-TS here carries AAC or Opus only.
        if (audioFormat == AudioFormat.G711 && (settings.localOutput != null || srtOnly)) {
            audioFormat = AudioFormat.AAC
        }
        if (!prepareVideo()) {
            if (videoFormat == VideoFormat.AV1) { videoFormat = VideoFormat.H265; if (prepareVideo()) return prepareAudioOrAac() }
            if (videoFormat == VideoFormat.H264) return false
            videoFormat = VideoFormat.H264 // no usable HEVC/AV1 encoder: fall back
            if (!prepareVideo()) return false
        }
        return prepareAudioOrAac()
    }

    private fun prepareAudioOrAac(): Boolean {
        // The library starts the sound encoder with every stream or recording, sound or not, and
        // crashes if it was never prepared. Without sound: a silent source (no microphone) and AAC.
        if (!settings.audioEnabled) {
            stream.changeAudioSource(com.pedro.encoder.input.sources.audio.NoAudioSource())
            val ok = prepareAudio(AudioFormat.AAC)
            if (!ok) EventLog.log("silent sound track could not be prepared")
            _status.update { it.copy(codecs = videoFormat.label) }
            return ok
        }
        val audio = prepareAudio(audioFormat) || (audioFormat != AudioFormat.AAC && prepareAudio(AudioFormat.AAC))
        _status.update { it.copy(codecs = listOfNotNull(videoFormat.label, if (settings.audioEnabled) audioFormat.label else null).joinToString(" · ")) }
        return audio
    }

    private fun prepareAudio(format: AudioFormat): Boolean {
        val ok = runCatching {
            stream.setAudioCodec(when (format) { AudioFormat.AAC -> AudioCodec.AAC; AudioFormat.OPUS -> AudioCodec.OPUS; AudioFormat.G711 -> AudioCodec.G711 })
            when (format) {
                AudioFormat.AAC -> stream.prepareAudio(sampleRate = 44100, isStereo = false, bitrate = BitratePlan.audio(format, settings.audioBitrateKbps), echoCanceler = true, noiseSuppressor = true)
                AudioFormat.OPUS -> stream.prepareAudio(sampleRate = 48000, isStereo = false, bitrate = BitratePlan.audio(format, settings.audioBitrateKbps), echoCanceler = true, noiseSuppressor = true)
                AudioFormat.G711 -> stream.prepareAudio(sampleRate = 8000, isStereo = false, bitrate = BitratePlan.audio(format, null), echoCanceler = true, noiseSuppressor = true)
            }
        }.getOrDefault(false)
        if (ok) audioFormat = format
        return ok
    }

    private fun prepareVideo(): Boolean {
        stream.setVideoCodec(when (videoFormat) { VideoFormat.H265 -> VideoCodec.H265; VideoFormat.AV1 -> VideoCodec.AV1; else -> VideoCodec.H264 })
        var q = settings.quality
        while (true) {
            val fps = supportedFps(q, settings.fps)
            val rotation = if (settings.portrait) 90 else 0
            val attempt = runCatching { stream.prepareVideo(width = q.width, height = q.height, bitrate = bitrateFor(q), fps = fps, iFrameInterval = q.keyframeIntervalSec, rotation = rotation) }
            if (attempt.getOrDefault(false)) {
                if (q != settings.quality) settings = settings.copy(quality = q)
                applyOrientation()
                bitrateAdapter.setMaxBitrate(maxBitrate())
                _status.update { it.copy(videoSize = "${q.height}p$fps") }
                break
            }
            // Say why in the on-phone log: the library only writes the reason to logcat.
            EventLog.log("video ${q.height}p$fps ${videoFormat.label}${if (rotation == 90) " portrait" else ""} refused: " +
                (attempt.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: EncoderProbe.why(when (videoFormat) { VideoFormat.H265 -> MediaFormat.MIMETYPE_VIDEO_HEVC; VideoFormat.AV1 -> MediaFormat.MIMETYPE_VIDEO_AV1; else -> MediaFormat.MIMETYPE_VIDEO_AVC }, q.width, q.height, fps, rotation == 90)))
            val lower = q.lower()
            if (lower == q) return false
            q = lower
        }
        return true
    }

    private fun supportedFps(q: io.github.mao96.streamcore.config.QualityPreset, wanted: Int): Int {
        if (wanted <= 30) return wanted
        val max = runCatching { camera()?.getMaxSupportedFps(Size(q.width, q.height)) }.getOrNull() ?: return 30
        return if (max >= wanted) wanted else 30
    }

    // ---- route ----

    override fun start(net: io.github.mao96.streamcore.select.NetworkState) {
        if (!encodersReady) {
            EventLog.log("start refused: encoders not prepared")
            _status.update { it.copy(state = StreamStatus.State.ERROR, lastError = "video encoder refused every size") }
            return
        }
        super.start(net)
    }

    override val localUrl: String? get() = settings.localOutput?.url
    // The backup is MPEG-TS over UDP, which cannot carry AV1 or G.711.
    override val fallbackLocalUrl: String? get() = settings.lanFallback?.url?.takeIf { tsCompatible() }

    override fun openRoute(url: String, candidate: Candidate?) {
        if (candidate?.protocol == io.github.mao96.streamcore.config.Protocol.SRT) applySrtLatency(settings.srtLatencyMs)
        applyKlv()
        // Imported CAs (self-signed servers) are re-read on every connect so a new import applies at once.
        io.github.mao96.streamcore.secure.TrustRepository(appContext).trustManager()?.let { stream.getStreamClient().addCertificates(it) }
        val udp = io.github.mao96.streamcore.config.RtspTransport.useUdp(candidate?.protocol, settings.rtspUdp)
        stream.getStreamClient().setProtocol(if (udp) com.pedro.rtsp.rtsp.Protocol.UDP else com.pedro.rtsp.rtsp.Protocol.TCP)
        if (!encodersReady) { onConnectionFailed("encoders not prepared"); return }
        // Never let a library error on start take the app down: report it as a failed connection.
        runCatching { stream.openMain(url) }.onFailure {
            EventLog.log("start failed: ${it.javaClass.simpleName}: ${it.message}")
            onConnectionFailed("start failed: ${it.message}")
            return
        }
        // The encoders run from here on, so the second server can get frames.
        secondary?.start()
    }

    /** Same per-connection setup as the main route, for the second server's clients. */
    private fun openSecondary(url: String) {
        val m = mirror ?: return
        val protocol = io.github.mao96.streamcore.config.SecondaryServer.protocol(url)
        if (protocol == io.github.mao96.streamcore.config.Protocol.SRT && !tsCompatible()) {
            secondary?.unsupported("SRT cannot carry ${videoFormat.label} / ${audioFormat.label}")
            return
        }
        if (protocol == io.github.mao96.streamcore.config.Protocol.SRT) m.srtStreamClient.setLatency(settings.srtLatencyMs)
        io.github.mao96.streamcore.secure.TrustRepository(appContext).trustManager()?.let { m.client.addCertificates(it) }
        val udp = io.github.mao96.streamcore.config.RtspTransport.useUdp(protocol, settings.rtspUdp)
        m.client.setProtocol(if (udp) com.pedro.rtsp.rtsp.Protocol.UDP else com.pedro.rtsp.rtsp.Protocol.TCP)
        stream.connectMirror(url)
    }

    // ---- KLV (MISB ST 0601) ----

    private val klvProvider = com.pedro.srt.mpeg2ts.MetadataProvider { klvPacket() }

    /** Puts the KLV track on the MPEG-TS outputs (SRT, LAN UDP) when it is on; RTSP/RTMP have no such track. */
    private fun applyKlv() {
        val on = !settings.klvCallsign.isNullOrBlank()
        if (on) position.start(HOLDER_KLV) else position.stop(HOLDER_KLV)
        val provider = if (on) klvProvider else null
        stream.main.srt.setMetadataProvider(provider)
        stream.main.udp.setMetadataProvider(provider)
        mirror?.let { it.srt.setMetadataProvider(provider); it.udp.setMetadataProvider(provider) }
    }

    /** The current MISB 0601 packet, or null without a fresh position fix. */
    internal fun klvPacket(): ByteArray? {
        val loc = position.freshLocation() ?: return null
        val cam = input == VideoInput.CAMERA
        val front = cam && runCatching { camera()?.getCameraFacing() == com.pedro.encoder.input.video.CameraHelper.Facing.FRONT }.getOrDefault(false)
        val fov = if (cam) cameraFovDeg() else null
        val elevation = if (cam) position.cameraElevationDeg?.toDouble()?.let { if (front) -it else it } else null
        val msl = if (Build.VERSION.SDK_INT >= 34 && loc.hasMslAltitude()) loc.mslAltitudeMeters else null
        return io.github.mao96.streamcore.klv.Misb0601.encode(
            io.github.mao96.streamcore.klv.Misb0601.Frame(
                timeUs = System.currentTimeMillis() * 1000,
                latDeg = loc.latitude, lonDeg = loc.longitude,
                haeM = if (loc.hasAltitude()) loc.altitude else null, mslM = msl,
                headingDeg = if (cam) cameraBearingDeg() else null, elevationDeg = elevation,
                hfovDeg = fov?.first, vfovDeg = fov?.second,
                missionId = streamName, platform = settings.klvCallsign,
                sensor = when (input) { VideoInput.CAMERA -> "Phone camera"; VideoInput.USB -> "USB camera"; VideoInput.SCREEN -> "Screen" },
            ),
        )
    }

    private fun applySrtLatency(ms: Int) = stream.main.srtStreamClient.setLatency(ms)

    // With a live second server the encoders keep running while the main route reconnects.
    override fun closeRoute() { stream.closeMain(keepEncoders = secondary?.wanted == true) }
    override fun usable(c: Candidate) = c.protocol != io.github.mao96.streamcore.config.Protocol.SRT || tsCompatible()

    /** Whether the codecs in use fit MPEG-TS (SRT, LAN UDP). */
    private fun tsCompatible() = videoFormat != VideoFormat.AV1 && !(settings.audioEnabled && audioFormat == AudioFormat.G711)
    override val isRouteOpen: Boolean get() = stream.isStreaming && stream.isMainOpen

    override fun stop() {
        position.stop(HOLDER_KLV) // started again by the next connect if KLV is on
        secondary?.stop()
        super.stop()
        // Main route was already closed (e.g. auth failure) while encoders ran for the second server.
        if (stream.isStreaming) stream.stopStream()
    }

    /** The network changed: the second server reconnects at once too. */
    override fun onNetworkChangedHook() { secondary?.onNetworkChanged() }

    override fun onRouteUp() {
        bitrateAdapter.reset()
        srtMonitor.reset(); srtCongestion = 0f
        _status.update { it.copy(targetBitrateBps = maxBitrate()) }
    }

    override fun onNewBitrate(bitrate: Long) {
        super.onNewBitrate(bitrate)
        val m = stream.main
        // SRT never fills its send queue (UDP), so read the round trip the server reports instead.
        srtCongestion = if (m.type == FanoutStream.Type.SRT) srtMonitor.sample(m.srt.rtt) else 0f
        bitrateAdapter.adaptBitrate(bitrate, stream.getStreamClient().hasCongestion(20f) || srtCongestion >= 20f)
    }

    private val srtMonitor = SrtLinkMonitor()
    @Volatile private var srtCongestion = 0f

    override fun onStreamingStats(report: StreamingStatsReport) {
        _status.update { it.copy(congestionPercent = maxOf(report.queueCongestionPercent, srtCongestion), droppedVideoFrames = stream.getStreamClient().getDroppedVideoFrames()) }
    }

    // ---- input switching ----

    /** Phone camera. */
    fun useCamera() {
        if (input == VideoInput.CAMERA) return
        stream.changeVideoSource(Camera2Source(appContext).also { it.setCameraCallback(cameraCallbacks) })
        releaseProjection(); input = VideoInput.CAMERA
        applyOrientation()
    }

    /** First USB video device (asks the user for USB permission through the system dialog). */
    fun useUsb() {
        if (input == VideoInput.USB) return
        stream.changeVideoSource(CameraUvcSource())
        releaseProjection(); input = VideoInput.USB
        applyOrientation()
        _status.update { it.copy(usbFellBack = false) }
    }

    /** Screen capture; [mediaProjection] comes from the consent dialog in the host activity. */
    fun useScreen(mediaProjection: MediaProjection) {
        releaseProjection()
        projection = mediaProjection
        stream.changeVideoSource(ScreenSource(appContext, mediaProjection))
        input = VideoInput.SCREEN
    }

    private fun releaseProjection() { projection?.stop(); projection = null }

    /** Hands the screen capture over to a new session (settings changed): it must not be stopped. */
    fun takeProjection(): MediaProjection? = projection.also { projection = null }

    /**
     * The stream's shape is fixed when the session is made (portrait or landscape, see
     * [StreamSettings.portrait]). When the phone is turned the other way, the camera picture must
     * go into a centred box (pillarbox or letterbox), never be stretched to the frame. RootEncoder
     * does this once it knows how the phone is held; it is told so here and then follows the
     * sensor (also while live). USB cameras are always landscape; the screen source sets its own.
     */
    private fun applyOrientation() {
        val gl = runCatching { stream.getGlInterface() }.getOrNull() ?: return
        when (input) {
            VideoInput.CAMERA -> {
                val o = com.pedro.encoder.input.video.CameraHelper.getCameraOrientation(appContext)
                gl.setIsPortrait(o == 90 || o == 270)
                gl.setCameraOrientation(if (o == 0) 270 else o - 90)
                gl.autoHandleOrientation = true
            }
            VideoInput.USB -> gl.setIsPortrait(false)
            VideoInput.SCREEN -> {}
        }
    }

    /** The activity rotated: keep the picture upright and undistorted. */
    fun onDisplayRotated() = applyOrientation()

    // ---- preview & camera controls ----

    fun attachPreview(view: SurfaceView) { if (!stream.isOnPreview) stream.startPreview(view, true) }
    fun detachPreview() { if (stream.isOnPreview) stream.stopPreview() }

    fun switchCamera() = camera()?.switchCamera()
    fun setTorch(on: Boolean) = camera()?.let { if (on) it.enableLantern() else it.disableLantern() }
    fun setZoom(level: Float) = camera()?.setZoom(level)
    fun zoomRange() = camera()?.getZoomRange()

    /** Focuses (and meters exposure) where the preview [view] was tapped. */
    fun tapToFocus(view: View, event: MotionEvent): Boolean {
        val cam = camera() ?: return false
        runCatching { cam.tapToMeterExposure(view, event) }
        return runCatching { cam.tapToFocus(view, event) }.getOrDefault(false)
    }

    /** Locks or unlocks exposure; returns the new state, or null without a camera. */
    fun toggleExposureLock(): Boolean? {
        val cam = camera() ?: return null
        return if (cam.isExposureLockEnabled()) { cam.disableExposureLock(); false } else { cam.enableExposureLock() }
    }

    /** Horizontal and vertical field of view of the active camera at the current zoom, in degrees. */
    fun cameraFovDeg(): Pair<Double, Double>? = runCatching {
        val cam = camera() ?: return null
        val ch = appContext.getSystemService(android.hardware.camera2.CameraManager::class.java)
            .getCameraCharacteristics(cam.getCurrentCameraId())
        val size = ch.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val focal = ch.get(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
        val zoom = cam.getZoom().toDouble()
        val long = maxOf(size.width, size.height).toDouble()
        val short = minOf(size.width, size.height).toDouble()
        io.github.mao96.streamcore.cot.CotEvent.fovDeg(long, focal.toDouble(), zoom) to
            io.github.mao96.streamcore.cot.CotEvent.fovDeg(short, focal.toDouble(), zoom)
    }.getOrNull()

    /** Bearing (degrees true) the active camera looks to, or null when unknown or not a phone camera. */
    fun cameraBearingDeg(): Double? {
        val cam = camera() ?: return null
        val back = position.cameraBearingDeg ?: return null
        val front = runCatching { cam.getCameraFacing() == com.pedro.encoder.input.video.CameraHelper.Facing.FRONT }.getOrDefault(false)
        return if (front) (back + 180.0) % 360 else back.toDouble()
    }

    // ---- audio ----

    val hasAudio: Boolean get() = settings.audioEnabled

    val isMuted: Boolean get() = (stream.audioSource as? MicrophoneSource)?.isMuted() ?: false

    fun setMuted(muted: Boolean) {
        val mic = stream.audioSource as? MicrophoneSource ?: return
        if (muted) mic.mute() else mic.unMute()
        _status.update { it.copy(muted = mic.isMuted()) }
    }

    // ---- picture filter, overlay, photo, local recording ----

    private var filterRenders: List<com.pedro.encoder.input.gl.render.filters.BaseFilterRender> = emptyList()
    var filter: VideoFilter = VideoFilter.NONE
        private set

    /** Applies [f] to what is streamed, recorded and photographed; placed before the text overlay. */
    fun setFilter(f: VideoFilter) {
        if (f == filter) return
        val gl = stream.getGlInterface()
        filterRenders.forEach { gl.removeFilter(it) }
        filterRenders = f.renders()
        filterRenders.forEachIndexed { i, r -> gl.addFilter(i, r) }
        filter = f
    }

    /** Burns callsign / time / position / heading into the video (and recordings). */
    fun setOverlay(settings: OverlaySettings) {
        overlay = settings
        overlayJob?.cancel()
        val gl = stream.getGlInterface()
        if (!settings.enabled) {
            overlayFilter?.let { gl.removeFilter(it) }; overlayFilter = null
            position.stop(HOLDER_OVERLAY)
            return
        }
        position.start(HOLDER_OVERLAY)
        val f = overlayFilter ?: TextObjectFilterRender().also { overlayFilter = it; gl.addFilter(it) }
        overlayJob = scope.launch {
            var shown: String? = null
            while (isActive) {
                val loc = position.freshLocation()
                val text = OverlayText.build(overlay, System.currentTimeMillis(), loc?.latitude, loc?.longitude, position.cameraBearingDeg ?: position.headingDeg)
                // Each new text is a new bitmap and GPU texture: skip it when nothing changed
                // (an overlay without the clock is mostly the same from one second to the next).
                if (text != shown) {
                    shown = text
                    f.setText(text, 22f, Color.WHITE, Color.argb(140, 0, 0, 0), Typeface.MONOSPACE)
                    f.setScale(text.length * 1.6f, 4.5f)
                    f.setPosition(TranslateTo.BOTTOM_LEFT)
                }
                delay(1000)
            }
        }
    }

    /** Full-resolution still of what is being streamed (overlay included). Callback on a GL thread. */
    fun takePhoto(onPhoto: (Bitmap) -> Unit) = stream.getGlInterface().takePhoto { onPhoto(it) }

    val isRecording: Boolean get() = stream.isRecording

    /**
     * Records locally (MP4) while streaming or not. [path] must be writable by the app.
     * MP4 here holds AAC only, so with Opus or G.711 the recording has no sound.
     * Returns false if recording could not start.
     */
    fun startRecording(path: String, onStatus: (RecordController.Status) -> Unit): Boolean {
        if (!encodersReady) { EventLog.log("record refused: encoders not prepared"); return false }
        return runCatching {
            stream.startRecordMp4(path, withAudio = settings.audioEnabled, listener = object : RecordController.Listener {
                override fun onStatusChange(status: RecordController.Status) { onStatus(status) }
            })
        }.onFailure { EventLog.log("record failed to start: ${it.message}") }.isSuccess
    }

    fun stopRecording() { if (stream.isRecording) stream.stopRecord() }

    fun release() {
        cameraRetryJob?.cancel()
        overlayJob?.cancel()
        position.stop(HOLDER_OVERLAY)
        position.stop(HOLDER_KLV)
        stopRecording()
        stop()
        if (Build.VERSION.SDK_INT >= 29) appContext.getSystemService(PowerManager::class.java)?.removeThermalStatusListener(thermalListener)
        runCatching { appContext.unregisterReceiver(batteryReceiver) }
        runCatching { appContext.unregisterReceiver(usbDetachReceiver) }
        stream.release()
        releaseProjection()
    }

    private fun onThermal(status: Int) {
        val hot = status >= PowerManager.THERMAL_STATUS_SEVERE
        if (hot == thermalThrottled) return
        thermalThrottled = hot
        applyQualityCap()
        _status.update { it.copy(thermalThrottled = hot) }
    }

    private fun onBattery(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else null
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }?.let { it / 10f }
        if (power.onBattery(PowerPolicy.Reading(percent, plugged, temp))) applyQualityCap()
        _status.update { it.copy(batteryPercent = percent, charging = plugged, batteryTempC = temp, lowBatteryThrottled = power.lowBattery) }
    }

    /** Re-applies the bitrate ceiling after the heat or battery state changed. */
    private fun applyQualityCap() {
        bitrateAdapter.setMaxBitrate(maxBitrate())
        if (thermalThrottled || power.lowBattery) runCatching { stream.setVideoBitrateOnFly(maxBitrate()) }
    }

    private companion object { const val HOLDER_OVERLAY = "overlay"; const val HOLDER_KLV = "klv"; const val CAMERA_RETRY_MS = 3_000L }
}
