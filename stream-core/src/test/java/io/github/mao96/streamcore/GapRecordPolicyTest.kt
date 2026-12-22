package io.github.mao96.streamcore

import io.github.mao96.streamcore.service.GapRecordPolicy
import io.github.mao96.streamcore.service.GapRecordPolicy.Action
import io.github.mao96.streamcore.service.StreamStatus.State
import org.junit.Assert.assertEquals
import org.junit.Test

class GapRecordPolicyTest {
    @Test fun neverConnectedNeverRecords() {
        val p = GapRecordPolicy()
        assertEquals(Action.NONE, p.onState(State.CONNECTING))
        assertEquals(Action.NONE, p.onState(State.RECONNECTING))
        assertEquals(Action.NONE, p.onState(State.WAITING_FOR_NETWORK))
    }

    @Test fun dropRecordsUntilBack() {
        val p = GapRecordPolicy()
        p.onState(State.CONNECTING)
        assertEquals(Action.STOP_SOON, p.onState(State.STREAMING))
        assertEquals(Action.START, p.onState(State.RECONNECTING))
        assertEquals(Action.START, p.onState(State.CONNECTING))
        assertEquals(Action.START, p.onState(State.WAITING_FOR_NETWORK))
        assertEquals(Action.STOP_SOON, p.onState(State.STREAMING))
    }

    @Test fun stoppingEndsAndForgets() {
        val p = GapRecordPolicy()
        p.onState(State.STREAMING)
        assertEquals(Action.STOP_NOW, p.onState(State.IDLE))
        assertEquals(Action.NONE, p.onState(State.RECONNECTING))
    }
}
