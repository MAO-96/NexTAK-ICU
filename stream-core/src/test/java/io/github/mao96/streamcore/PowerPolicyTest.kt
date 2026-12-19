package io.github.mao96.streamcore

import io.github.mao96.streamcore.power.PowerPolicy
import io.github.mao96.streamcore.power.PowerPolicy.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerPolicyTest {
    @Test fun lowBatteryEntersAtFifteenAndLeavesAtTwenty() {
        val p = PowerPolicy()
        assertFalse(p.onBattery(Reading(16, charging = false)))
        assertTrue(p.onBattery(Reading(15, charging = false)))
        assertTrue(p.lowBattery)
        assertFalse(p.onBattery(Reading(19, charging = false)))
        assertTrue(p.lowBattery)
        assertTrue(p.onBattery(Reading(20, charging = false)))
        assertFalse(p.lowBattery)
    }

    @Test fun chargingClearsLowBattery() {
        val p = PowerPolicy()
        p.onBattery(Reading(5, charging = false))
        assertTrue(p.onBattery(Reading(5, charging = true)))
        assertFalse(p.lowBattery)
        assertFalse(p.onBattery(Reading(3, charging = true)))
    }

    @Test fun unknownLevelChangesNothing() {
        val p = PowerPolicy()
        assertFalse(p.onBattery(Reading(null, charging = false)))
        assertEquals(false, p.lowBattery)
    }
}
