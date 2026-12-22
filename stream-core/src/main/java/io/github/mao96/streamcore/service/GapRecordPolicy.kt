package io.github.mao96.streamcore.service

/**
 * Decides when to record locally because the stream dropped: footage from a lost link is kept on
 * the phone instead of being lost. Only after the stream was really up once, so a server that is
 * never reached does not start a recording.
 */
class GapRecordPolicy {
    enum class Action { START, STOP_SOON, STOP_NOW, NONE }

    private var wasLive = false

    fun onState(state: StreamStatus.State): Action = when (state) {
        StreamStatus.State.STREAMING -> { wasLive = true; Action.STOP_SOON }
        StreamStatus.State.RECONNECTING, StreamStatus.State.WAITING_FOR_NETWORK, StreamStatus.State.CONNECTING ->
            if (wasLive) Action.START else Action.NONE
        StreamStatus.State.IDLE, StreamStatus.State.NOT_CONFIGURED, StreamStatus.State.AUTH_FAILED, StreamStatus.State.ERROR -> {
            wasLive = false; Action.STOP_NOW
        }
    }

    companion object {
        /** Keep recording this long after the link is back, so the two overlap rather than leave a hole. */
        const val OVERLAP_MS = 5_000L
    }
}
