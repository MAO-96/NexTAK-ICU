package io.github.mao96.streamcore.service

/**
 * Congestion for SRT, from the round-trip time the server reports.
 *
 * SRT runs over UDP: a narrow uplink never blocks the sender, so the send queue that RTMP and RTSP
 * use as their congestion signal stays empty and the stream looked healthy while the server got a
 * third of the picture (measured locally through a 900 kbps bottleneck). What does change is the
 * round trip: as the bottleneck queue fills, every packet waits longer (106 → 335 ms in that test).
 * Fed once a second, this turns the growth over the best round trip seen on this connection into a
 * 0–100 congestion percentage on the same scale as the queue signal: 20 % (the "degraded" line) is
 * 100 ms of extra queueing.
 *
 * Loss counts are not used: the client's resend counters grow by the hundreds per second even on
 * a clean link with some delay, because the server repeats its loss reports.
 */
class SrtLinkMonitor {
    private var minRttUs = Int.MAX_VALUE
    private var smoothed = 0f

    @Synchronized fun reset() { minRttUs = Int.MAX_VALUE; smoothed = 0f }

    /** One sample of the [rttUs] the server reports (0 = none yet). */
    @Synchronized fun sample(rttUs: Int): Float {
        if (rttUs <= 0) return smoothed
        minRttUs = minOf(minRttUs, rttUs)
        val queueMs = (rttUs - minRttUs) / 1000f
        smoothed = (smoothed + (queueMs / QUEUE_MS_PER_PERCENT).coerceIn(0f, 100f)) / 2
        return smoothed
    }

    private companion object {
        const val QUEUE_MS_PER_PERCENT = 5f
    }
}
