package io.github.mao96.pushstreamer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingSpaceTest {
    private val mb = 1024L * 1024

    @Test fun needsMarginToStart() {
        assertFalse(MediaSaver.roomToKeepRecording(0, 400 * mb))
        assertTrue(MediaSaver.roomToKeepRecording(0, 2048 * mb))
    }

    @Test fun stopsWhileThereIsStillRoomToCopyIntoGallery() {
        assertTrue(MediaSaver.roomToKeepRecording(1000 * mb, 1600 * mb))
        assertFalse(MediaSaver.roomToKeepRecording(1000 * mb, 1400 * mb))
    }
}
