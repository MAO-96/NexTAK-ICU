package io.github.mao96.streamcore.relay

/** Timestamp repair for streams pulled with rtsp-client. */
internal object RelayTimestamps {
    /** rtsp-client converts every RTP timestamp as if its clock were this, whatever the track's real clock. */
    const val ASSUMED_CLOCK_HZ = 90_000L

    /** AAC frames carry this many samples each. */
    const val AAC_FRAME_SAMPLES = 1024L

    /**
     * Turns rtsp-client's audio timestamps into presentation times in µs from the first frame.
     *
     * Two fixes: the clock is rescaled from the assumed 90 kHz to the real sample rate, and when
     * one RTP packet carries several AAC frames (RFC 3640) they all arrive with the packet's
     * timestamp, so each following frame is placed 1024 samples after the previous one.
     */
    class Audio {
        private var rate = 0L
        private var base = Long.MIN_VALUE
        private var lastTs = Long.MIN_VALUE
        private var inPacket = 0

        fun reset(sampleRateHz: Int) { rate = sampleRateHz.toLong(); base = Long.MIN_VALUE; lastTs = Long.MIN_VALUE; inPacket = 0 }

        /** Presentation time for a frame reported at [reportedUs], or null if the sample rate is unknown. */
        fun ptsUs(reportedUs: Long): Long? {
            if (rate <= 0) return null
            if (base == Long.MIN_VALUE) base = reportedUs
            inPacket = if (reportedUs == lastTs) inPacket + 1 else 0
            lastTs = reportedUs
            return (reportedUs - base) * ASSUMED_CLOCK_HZ / rate + inPacket * AAC_FRAME_SAMPLES * 1_000_000 / rate
        }
    }
}
