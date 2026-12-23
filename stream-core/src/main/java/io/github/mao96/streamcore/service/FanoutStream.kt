/*
 * Based on com.pedro.library.generic.GenericStream from RootEncoder 2.8.2,
 * Copyright (C) 2024 pedroSG94, Licensed under the Apache License, Version 2.0.
 * NexTAK ICU: adds an optional second ("mirror") output that gets the same encoded frames,
 * and lets the main output reconnect without stopping the encoders while the mirror is live.
 */
package io.github.mao96.streamcore.service

import android.content.Context
import android.media.MediaCodec
import com.pedro.common.AudioCodec
import com.pedro.common.ConnectChecker
import com.pedro.common.VideoCodec
import com.pedro.common.onMainThreadHandler
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.input.sources.video.Camera2Source
import com.pedro.library.base.StreamBase
import com.pedro.library.util.streamclient.GenericStreamClient
import com.pedro.library.util.streamclient.RtmpStreamClient
import com.pedro.library.util.streamclient.RtspStreamClient
import com.pedro.library.util.streamclient.SrtStreamClient
import com.pedro.library.util.streamclient.StreamClientListener
import com.pedro.library.util.streamclient.UdpStreamClient
import com.pedro.rtmp.rtmp.RtmpClient
import com.pedro.rtsp.rtsp.RtspClient
import com.pedro.srt.srt.SrtClient
import com.pedro.udp.UdpClient
import java.nio.ByteBuffer

/**
 * GenericStream (RTMP, RTSP, SRT, UDP) with an optional mirror output. Without a mirror it
 * behaves exactly like GenericStream.
 */
class FanoutStream(context: Context, connectChecker: ConnectChecker) :
    StreamBase(context, Camera2Source(context), MicrophoneSource()) {

    private val keyframeListener = object : StreamClientListener {
        override fun onRequestKeyframe() { requestKeyframe() }
    }

    /** One set of protocol clients with the connection it is using. */
    inner class Output(private val checker: ConnectChecker) {
        val rtmp = RtmpClient(checker)
        val rtsp = RtspClient(checker)
        val srt = SrtClient(checker)
        val udp = UdpClient(checker)
        val srtStreamClient = SrtStreamClient(srt, keyframeListener)
        val client = GenericStreamClient(
            RtmpStreamClient(rtmp, keyframeListener), RtspStreamClient(rtsp, keyframeListener),
            srtStreamClient, UdpStreamClient(udp, keyframeListener),
        )
        @Volatile var type = Type.NONE
            private set

        fun setVideoCodec(c: VideoCodec) { rtmp.setVideoCodec(c); rtsp.setVideoCodec(c); srt.setVideoCodec(c); udp.setVideoCodec(c) }
        fun setAudioCodec(c: AudioCodec) { rtmp.setAudioCodec(c); rtsp.setAudioCodec(c); srt.setAudioCodec(c); udp.setAudioCodec(c) }
        fun setAudioInfo(rate: Int, stereo: Boolean) { rtmp.setAudioInfo(rate, stereo); rtsp.setAudioInfo(rate, stereo); srt.setAudioInfo(rate, stereo); udp.setAudioInfo(rate, stereo) }
        fun setVideoInfo(sps: ByteBuffer, pps: ByteBuffer?, vps: ByteBuffer?) {
            rtmp.setVideoInfo(sps.duplicate(), pps?.duplicate(), vps?.duplicate())
            rtsp.setVideoInfo(sps.duplicate(), pps?.duplicate(), vps?.duplicate())
            srt.setVideoInfo(sps.duplicate(), pps?.duplicate(), vps?.duplicate())
            udp.setVideoInfo(sps.duplicate(), pps?.duplicate(), vps?.duplicate())
        }

        fun connect(endPoint: String) {
            client.connecting(endPoint)
            type = when {
                endPoint.startsWith("rtmp", ignoreCase = true) -> {
                    val resolution = getVideoResolution()
                    rtmp.setVideoResolution(resolution.width, resolution.height)
                    rtmp.setFps(getVideoFps())
                    rtmp.connect(endPoint); Type.RTMP
                }
                endPoint.startsWith("rtsp", ignoreCase = true) -> { rtsp.connect(endPoint); Type.RTSP }
                endPoint.startsWith("srt", ignoreCase = true) -> { srt.connect(endPoint); Type.SRT }
                endPoint.startsWith("udp", ignoreCase = true) -> { udp.connect(endPoint); Type.UDP }
                else -> {
                    onMainThreadHandler { checker.onConnectionFailed("Unsupported protocol. Only support rtmp, rtsp and srt") }
                    Type.NONE
                }
            }
        }

        fun disconnect() {
            when (type) {
                Type.RTMP -> rtmp.disconnect()
                Type.RTSP -> rtsp.disconnect()
                Type.SRT -> srt.disconnect()
                Type.UDP -> udp.disconnect()
                Type.NONE -> {}
            }
            type = Type.NONE
        }

        fun sendVideo(b: ByteBuffer, info: MediaCodec.BufferInfo) {
            when (type) {
                Type.RTMP -> rtmp.sendVideo(b, info)
                Type.RTSP -> rtsp.sendVideo(b, info)
                Type.SRT -> srt.sendVideo(b, info)
                Type.UDP -> udp.sendVideo(b, info)
                Type.NONE -> {}
            }
        }

        fun sendAudio(b: ByteBuffer, info: MediaCodec.BufferInfo) {
            when (type) {
                Type.RTMP -> rtmp.sendAudio(b, info)
                Type.RTSP -> rtsp.sendAudio(b, info)
                Type.SRT -> srt.sendAudio(b, info)
                Type.UDP -> udp.sendAudio(b, info)
                Type.NONE -> {}
            }
        }
    }

    enum class Type { NONE, RTMP, RTSP, SRT, UDP }

    private val main = Output(connectChecker)

    @Volatile var mirror: Output? = null
        private set

    // Last stream parameters, replayed to an output that (re)connects while the encoders run.
    private var videoCodec: VideoCodec? = null
    private var audioCodec: AudioCodec? = null
    @Volatile private var videoInfo: Triple<ByteBuffer, ByteBuffer?, ByteBuffer?>? = null
    @Volatile private var audioInfo: Pair<Int, Boolean>? = null

    /** True between [openMain] and [closeMain]. */
    var isMainOpen = false
        private set

    override fun getStreamClient(): GenericStreamClient = main.client

    /** Adds the mirror output; its results go to [checker]. Call before it is connected. */
    fun createMirror(checker: ConnectChecker): Output = Output(checker).also { o ->
        videoCodec?.let { o.setVideoCodec(it) }
        audioCodec?.let { o.setAudioCodec(it) }
        mirror = o
    }

    /** Connects the mirror; the encoders must be running (main opened at least once). */
    fun connectMirror(url: String) {
        val o = mirror ?: return
        replayInfo(o)
        o.connect(url)
        requestKeyframe()
    }

    fun disconnectMirror() { mirror?.disconnect() }

    /** Opens the main output, starting the encoders if they are not running yet. */
    fun openMain(url: String) {
        isMainOpen = true
        if (!isStreaming) { startStream(url); return }
        replayInfo(main)
        startStreamImp(url)
        requestKeyframe()
    }

    /**
     * Closes the main output. With [keepEncoders] (a live mirror) the encoders keep running so the
     * mirror is not interrupted; otherwise everything stops as with GenericStream.stopStream().
     */
    fun closeMain(keepEncoders: Boolean) {
        isMainOpen = false
        if (!isStreaming) return
        if (keepEncoders) stopStreamImp() else { mirror?.disconnect(); stopStream() }
    }

    private fun replayInfo(o: Output) {
        videoInfo?.let { (s, p, v) -> o.setVideoInfo(s, p, v) }
        audioInfo?.let { (r, st) -> o.setAudioInfo(r, st) }
    }

    override fun setVideoCodecImp(codec: VideoCodec) {
        if (codec != VideoCodec.H264 && codec != VideoCodec.H265) {
            throw IllegalArgumentException("Unsupported codec: ${codec.name}. Generic only support video ${VideoCodec.H264.name} and ${VideoCodec.H265.name}")
        }
        videoCodec = codec
        main.setVideoCodec(codec); mirror?.setVideoCodec(codec)
    }

    override fun setAudioCodecImp(codec: AudioCodec) {
        if (codec != AudioCodec.AAC) {
            throw IllegalArgumentException("Unsupported codec: ${codec.name}. Generic only support audio ${AudioCodec.AAC.name}")
        }
        audioCodec = codec
        main.setAudioCodec(codec); mirror?.setAudioCodec(codec)
    }

    override fun onAudioInfoImp(sampleRate: Int, isStereo: Boolean) {
        audioInfo = sampleRate to isStereo
        main.setAudioInfo(sampleRate, isStereo); mirror?.setAudioInfo(sampleRate, isStereo)
    }

    override fun startStreamImp(endPoint: String) = main.connect(endPoint)

    override fun stopStreamImp() = main.disconnect()

    override fun getAudioDataImp(audioBuffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        val m = mirror
        if (m == null || m.type == Type.NONE) { main.sendAudio(audioBuffer, info); return }
        main.sendAudio(audioBuffer.duplicate(), copyOf(info))
        m.sendAudio(audioBuffer.duplicate(), copyOf(info))
    }

    override fun onVideoInfoImp(sps: ByteBuffer, pps: ByteBuffer?, vps: ByteBuffer?) {
        videoInfo = Triple(sps.copy(), pps?.copy(), vps?.copy())
        main.setVideoInfo(sps, pps, vps)
        mirror?.setVideoInfo(sps, pps, vps)
    }

    override fun getVideoDataImp(videoBuffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        val m = mirror
        if (m == null || m.type == Type.NONE) { main.sendVideo(videoBuffer, info); return }
        main.sendVideo(videoBuffer.duplicate(), copyOf(info))
        m.sendVideo(videoBuffer.duplicate(), copyOf(info))
    }

    private fun copyOf(i: MediaCodec.BufferInfo) = MediaCodec.BufferInfo().apply { set(i.offset, i.size, i.presentationTimeUs, i.flags) }

    private fun ByteBuffer.copy(): ByteBuffer {
        val src = duplicate()
        return ByteBuffer.allocate(src.remaining()).put(src).also { it.flip() }
    }
}
