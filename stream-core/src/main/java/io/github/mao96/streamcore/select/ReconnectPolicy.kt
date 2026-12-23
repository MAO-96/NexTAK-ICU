package io.github.mao96.streamcore.select

/**
 * Decides what to do after a failure.
 *
 * - Auth failure: retry like any failure, but after [AUTH_STRIKES] in a row stop; the key was
 *   changed or revoked. One rejection alone can be a server restarting or a proxy hiccup.
 * - Other failure: try the next candidate right away. After a full round of
 *   candidates fails, wait 1, 2, 4, then 8 s before each next round. Kept short on purpose:
 *   in a dead zone the delay is what the viewer waits after coverage returns (measured locally:
 *   with a 30 s cap a 45 s outage cost up to 19 s more black screen), and a failed attempt costs
 *   only a few small packets.
 * - Network change: reset and retry immediately.
 */
class ReconnectPolicy(private val maxDelayMs: Long = MAX_DELAY_MS) {

    sealed interface Action {
        data class TryCandidate(val index: Int, val delayMs: Long) : Action
        data object StopAuthFailed : Action
        data object WaitForNetwork : Action
    }

    private var index = 0
    private var round = 0
    private var authStrikes = 0

    fun reset() { index = 0; round = 0; authStrikes = 0 }

    fun first(candidateCount: Int): Action =
        if (candidateCount == 0) Action.WaitForNetwork else Action.TryCandidate(0, 0).also { reset() }

    fun onFailure(candidateCount: Int, authFailed: Boolean): Action {
        if (authFailed) { if (++authStrikes >= AUTH_STRIKES) return Action.StopAuthFailed } else authStrikes = 0
        if (candidateCount == 0) return Action.WaitForNetwork
        index++
        if (index < candidateCount) return Action.TryCandidate(index, 0)
        index = 0
        val delay = minOf(maxDelayMs, 1000L shl minOf(round, 20))
        round++
        return Action.TryCandidate(0, delay)
    }

    fun onNetworkChanged(candidateCount: Int): Action { reset(); return first(candidateCount) }

    fun onConnected() { round = 0; authStrikes = 0 }

    companion object {
        /** Auth rejections in a row before giving up for good. */
        const val AUTH_STRIKES = 3

        /** Longest wait between rounds of attempts. */
        const val MAX_DELAY_MS = 8_000L

        // Not "permission": "Permission denied" (EACCES) is a local socket error, not the server.
        private val AUTH_HINTS = listOf("auth", "401", "403", "unauthorized", "forbidden", "badauth", "bad auth")

        /** RootEncoder reports most failures as text; recognise auth rejections. */
        fun looksLikeAuthFailure(reason: String?): Boolean =
            reason != null && AUTH_HINTS.any { reason.contains(it, ignoreCase = true) }
    }
}
