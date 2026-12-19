package io.github.mao96.streamcore.power

/**
 * Decides when to lower picture quality to save the phone: when it runs hot, or when the battery
 * is low and not charging. Low battery uses hysteresis (enter at [LOW_ENTER]%, leave at
 * [LOW_EXIT]% or on charging) so quality does not flap around one percentage point.
 * Pure Kotlin, unit-tested.
 */
class PowerPolicy {

    data class Reading(val percent: Int?, val charging: Boolean, val temperatureC: Float? = null)

    var lowBattery = false
        private set

    /** Feeds a battery reading; returns true when [lowBattery] changed. */
    fun onBattery(r: Reading): Boolean {
        val p = r.percent ?: return false
        val next = when {
            r.charging -> false
            lowBattery -> p < LOW_EXIT
            else -> p <= LOW_ENTER
        }
        if (next == lowBattery) return false
        lowBattery = next
        return true
    }

    companion object {
        const val LOW_ENTER = 15
        const val LOW_EXIT = 20
    }
}
