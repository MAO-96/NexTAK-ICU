package io.github.mao96.pushstreamer

import android.media.MediaCodecList
import android.media.MediaFormat

/** What the phone's hardware video encoder can do. */
object CodecCaps {
    /** True when an H.264 encoder accepts 3840×2160 at 30 fps. */
    fun supportsUhd(): Boolean = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) } &&
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
                    ?.areSizeAndRateSupported(3840, 2160, 30.0) == true
        }
    }.getOrDefault(false)

    /** True when a hardware-capable H.265 (HEVC) encoder exists. */
    fun supportsHevc(): Boolean = hasEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC)

    /** True when an AV1 video encoder exists (few phones have one). */
    fun supportsAv1(): Boolean = android.os.Build.VERSION.SDK_INT >= 29 && hasEncoder("video/av01")

    /** True when an Opus audio encoder exists (Android 10+). */
    fun supportsOpus(): Boolean = hasEncoder(MediaFormat.MIMETYPE_AUDIO_OPUS)

    private fun hasEncoder(mime: String) = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
    }.getOrDefault(false)
}
