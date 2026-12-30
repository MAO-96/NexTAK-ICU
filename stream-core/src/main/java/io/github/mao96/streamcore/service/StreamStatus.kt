package io.github.mao96.streamcore.service

import io.github.mao96.streamcore.select.Candidate

data class StreamStatus(
    val state: State = State.IDLE,
    val candidate: Candidate? = null,
    val bitrateBps: Long = 0,
    val targetBitrateBps: Int = 0,
    val congestionPercent: Float = 0f,
    val droppedVideoFrames: Long = 0,
    val connectedSinceMs: Long? = null,
    val retryInMs: Long? = null,
    val lastError: String? = null,
    val thermalThrottled: Boolean = false,
    /** Battery low and not charging: quality lowered one step to last longer. */
    val lowBatteryThrottled: Boolean = false,
    /** Battery level in percent, or null if unknown. */
    val batteryPercent: Int? = null,
    val charging: Boolean = false,
    /** The USB camera was unplugged while in use and the phone camera took over. */
    val usbFellBack: Boolean = false,
    /** The phone camera was taken by another app or a call; it is reopened when it is free again. */
    val cameraBusy: Boolean = false,
    /** Battery temperature in °C (best proxy for how hot the phone is), or null. */
    val batteryTempC: Float? = null,
    /** Microphone muted (audio track keeps running with silence). */
    val muted: Boolean = false,
    /** Size and frame rate actually used, e.g. after a 4K or 60 fps fallback. */
    val videoSize: String? = null,
    /** Sending to the local network (UDP) instead of the server; unencrypted. */
    val localUrl: String? = null,
    /** Streaming to the LAN backup because the server could not be reached ("WAN first, LAN backup"). */
    val lanFallback: Boolean = false,
    /** Codecs actually in use, e.g. "H.265 · Opus". */
    val codecs: String? = null,
    /** The optional second server, or null when none is set (or not streaming). */
    val secondary: SecondaryStatus? = null,
    /** While [State.WAITING_FOR_NETWORK]: what is missing (null otherwise). */
    val unreachable: io.github.mao96.streamcore.select.Unreachable? = null,
    /** Every failure on the way, newest last, already redacted. */
    val log: List<String> = emptyList(),
) {
    enum class State { IDLE, CONNECTING, STREAMING, RECONNECTING, WAITING_FOR_NETWORK, AUTH_FAILED, NOT_CONFIGURED, ERROR }

    /** Green/amber/red health for the status bar. */
    val health: Health get() = when (state) {
        State.STREAMING -> if (thermalThrottled || lowBatteryThrottled || congestionPercent > 20f) Health.DEGRADED else Health.GOOD
        State.CONNECTING -> Health.DEGRADED
        State.IDLE, State.NOT_CONFIGURED -> Health.IDLE
        else -> Health.BAD
    }

    enum class Health { IDLE, GOOD, DEGRADED, BAD }
}
