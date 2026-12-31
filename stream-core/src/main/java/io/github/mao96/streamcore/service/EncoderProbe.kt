package io.github.mao96.streamcore.service

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat

/**
 * Finds out why a video encoder refused a size, for the on-phone log: which encoders exist,
 * whether each claims the size, and what configure() says when tried.
 */
internal object EncoderProbe {
    fun why(mime: String, width: Int, height: Int, fps: Int, portrait: Boolean): String = runCatching {
        val (w, h) = if (portrait) height to width else width to height
        val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }
        if (encoders.isEmpty()) return "no $mime encoder"
        encoders.take(3).joinToString("; ") { info ->
            val caps = info.getCapabilitiesForType(mime).videoCapabilities
            val claims = caps?.let { c -> "size ${if (c.isSizeSupported(w, h)) "ok" else "no"} (w ${c.supportedWidths}, h ${c.supportedHeights}, align ${c.widthAlignment}x${c.heightAlignment})" } ?: "no caps"
            "${info.name} ${w}x$h: $claims, configure ${tryConfigure(info.name, mime, w, h, fps)}"
        }
    }.getOrElse { "probe failed: ${it.message}" }

    private fun tryConfigure(name: String, mime: String, w: Int, h: Int, fps: Int): String {
        var codec: MediaCodec? = null
        return try {
            codec = MediaCodec.createByCodecName(name)
            val f = MediaFormat.createVideoFormat(mime, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            "ok"
        } catch (e: Exception) {
            "${e.javaClass.simpleName}: ${e.message}"
        } finally {
            runCatching { codec?.release() }
        }
    }
}
