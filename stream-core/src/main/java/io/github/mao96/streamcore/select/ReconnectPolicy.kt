package io.github.mao96.streamcore.select

/**
 * Decides what to do after a failure.
 *
 * - Auth failure: stop; the key was changed or revoked. Never retry.
 * - Other failure: try the next candidate right away. After a full round of
 *   candidates fails, wait 1, 2, 4 … up to 30 s before the next round.
 * - Network change: reset and retry immediately.
 */
class ReconnectPolicy(private val maxDelayMs: Long = 30_000) {

    sealed interface Action {
        data class TryCandidate(val index: Int, val delayMs: Long) : Action
        data object StopAuthFailed : Action
        data object WaitForNetwork : Action
    }

    private var index = 0
    private var round = 0

    fun reset() { index = 0; round = 0 }

    fun first(candidateCount: Int): Action =
        if (candidateCount == 0) Action.WaitForNetwork else Action.TryCandidate(0, 0).also { reset() }

    fun onFailure(candidateCount: Int, authFailed: Boolean): Action {
        if (authFailed) return Action.StopAuthFailed
        if (candidateCount == 0) return Action.WaitForNetwork
        index++
        if (index < candidateCount) return Action.TryCandidate(index, 0)
        index = 0
        val delay = minOf(maxDelayMs, 1000L shl minOf(round, 20))
        round++
        return Action.TryCandidate(0, delay)
    }

    fun onNetworkChanged(candidateCount: Int): Action { reset(); return first(candidateCount) }

    fun onConnected() { round = 0 }

    companion object {
        private val AUTH_HINTS = listOf("auth", "401", "403", "unauthorized", "forbidden", "badauth", "bad auth", "permission")

        /** RootEncoder reports most failures as text; recognise auth rejections. */
        fun looksLikeAuthFailure(reason: String?): Boolean =
            reason != null && AUTH_HINTS.any { reason.contains(it, ignoreCase = true) }
    }
}
