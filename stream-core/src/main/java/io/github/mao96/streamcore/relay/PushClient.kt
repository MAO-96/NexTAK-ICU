package io.github.mao96.streamcore.relay

import android.media.MediaCodec
import com.pedro.common.AudioCodec
import com.pedro.common.ConnectChecker
import com.pedro.common.VideoCodec
import com.pedro.rtmp.rtmp.RtmpClient
import com.pedro.rtsp.rtsp.RtspClient
import com.pedro.srt.srt.SrtClient
import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.RtspTransport
import java.nio.ByteBuffer

/** One protocol client from RootEncoder fed with already-encoded frames. */
internal class PushClient(protocol: Protocol, checker: ConnectChecker, srtLatencyMs: Int, trust: javax.net.ssl.TrustManager? = null, rtspUdp: Boolean = false) {
    private val rtsp = if (protocol == Protocol.RTSP || protocol == Protocol.RTSPS) RtspClient(checker).also { c ->
        trust?.let { c.addCertificates(it) }
        if (RtspTransport.useUdp(protocol, rtspUdp)) c.setProtocol(com.pedro.rtsp.rtsp.Protocol.UDP)
    } else null
    private val rtmp = if (protocol == Protocol.RTMP || protocol == Protocol.RTMPS) RtmpClient(checker).also { c -> trust?.let { c.addCertificates(it) } } else null
    private val srt = if (protocol == Protocol.SRT) SrtClient(checker).also { it.setLatency(srtLatencyMs) } else null

    fun configure(codec: Nal.Codec, sps: ByteArray, pps: ByteArray?, vps: ByteArray?, audio: AudioConfig?) {
        val vc = if (codec == Nal.Codec.H265) VideoCodec.H265 else VideoCodec.H264
        val s = ByteBuffer.wrap(Nal.withStartCode(sps))
        val p = pps?.let { ByteBuffer.wrap(Nal.withStartCode(it)) }
        val v = vps?.let { ByteBuffer.wrap(Nal.withStartCode(it)) }
        rtsp?.apply { setVideoCodec(vc); setAudioCodec(AudioCodec.AAC); setVideoInfo(s, p, v); setOnlyVideo(audio == null); audio?.let { setAudioInfo(it.sampleRate, it.stereo) } }
        rtmp?.apply { setVideoCodec(vc); setAudioCodec(AudioCodec.AAC); setVideoInfo(s, p, v); setOnlyVideo(audio == null); audio?.let { setAudioInfo(it.sampleRate, it.stereo) } }
        srt?.apply { setVideoCodec(vc); setAudioCodec(AudioCodec.AAC); setVideoInfo(s, p, v); setOnlyVideo(audio == null); audio?.let { setAudioInfo(it.sampleRate, it.stereo) } }
    }

    fun connect(url: String) { rtsp?.connect(url); rtmp?.connect(url); srt?.connect(url) }
    fun disconnect() { rtsp?.disconnect(); rtmp?.disconnect(); srt?.disconnect() }

    fun sendVideo(frame: ByteArray, ptsUs: Long, keyframe: Boolean) {
        val info = MediaCodec.BufferInfo().apply {
            set(0, frame.size, ptsUs, if (keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        }
        val buf = ByteBuffer.wrap(frame)
        rtsp?.sendVideo(buf, info); rtmp?.sendVideo(buf, info); srt?.sendVideo(buf, info)
    }

    fun sendAudio(frame: ByteArray, ptsUs: Long) {
        val info = MediaCodec.BufferInfo().apply { set(0, frame.size, ptsUs, 0) }
        val buf = ByteBuffer.wrap(frame)
        rtsp?.sendAudio(buf, info); rtmp?.sendAudio(buf, info); srt?.sendAudio(buf, info)
    }

    data class AudioConfig(val sampleRate: Int, val stereo: Boolean)
}
