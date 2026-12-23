package io.github.mao96.streamcore.relay

import java.io.ByteArrayOutputStream

/**
 * Joins the NAL units of one picture into a single access unit.
 *
 * Many cameras and encoders send each picture as several slices, and the RTSP client reports every
 * slice on its own with the picture's timestamp. Pushed one by one, each slice became a "frame" of
 * its own (measured locally: 43 instead of 30 fps, and viewers that decode frame by frame show torn
 * pictures). A picture is complete when a NAL with a different timestamp arrives, which costs one
 * frame of delay.
 */
internal class AccessUnits {
    class Unit(val data: ByteArray, val timestampUs: Long, val keyframe: Boolean)

    private val buf = ByteArrayOutputStream()
    private var ts = Long.MIN_VALUE
    private var key = false

    /** Adds one NAL (with start code); returns the previous picture once this one starts a new one. */
    fun add(nal: ByteArray, timestampUs: Long, keyframe: Boolean): Unit? {
        val done = if (ts != Long.MIN_VALUE && timestampUs != ts) flush() else null
        ts = timestampUs
        key = key || keyframe
        buf.write(nal)
        return done
    }

    /** The picture being collected, if any, and start empty. */
    fun flush(): Unit? {
        if (buf.size() == 0) return null
        val u = Unit(buf.toByteArray(), ts, key)
        buf.reset(); ts = Long.MIN_VALUE; key = false
        return u
    }

    fun clear() { buf.reset(); ts = Long.MIN_VALUE; key = false }
}
