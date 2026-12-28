package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.ProfileHistory
import io.github.mao96.streamcore.config.ServerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileHistoryTest {
    private val a = ServerProfile("cam1", "secret-key", listOf("203.0.113.5", "203.0.113.6"), "live.example.com", srtEnabled = true)
    private val b = ServerProfile("cam2", "k2", listOf("203.0.113.7"))
    private val c = ServerProfile.custom("rtmps://user:pw@live.example.com:443/app/streamkey-{name}")

    @Test fun labelsNeverShowSecrets() {
        assertEquals("cam1 @ live.example.com", ProfileHistory.entryFor(a).label)
        assertEquals("cam2 @ 203.0.113.7", ProfileHistory.entryFor(b).label)
        val l = ProfileHistory.entryFor(c).label
        assertEquals("rtmps://live.example.com:443", l)
        val json = ProfileHistory.encode(listOf(ProfileHistory.entryFor(a), ProfileHistory.entryFor(c)))
        assertFalse(json.contains("secret-key")); assertFalse(json.contains("pw")); assertFalse(json.contains("streamkey"))
    }

    @Test fun sameServerSameEntryNewKeyStillSame() {
        assertEquals(ProfileHistory.entryFor(a).id, ProfileHistory.entryFor(a.copy(key = "rotated")).id)
        assertNotEquals(ProfileHistory.entryFor(a).id, ProfileHistory.entryFor(b).id)
    }

    @Test fun roundTripAndRebuild() {
        val list = listOf(a, b, c).map(ProfileHistory::entryFor)
        val back = ProfileHistory.decode(ProfileHistory.encode(list))
        assertEquals(list, back)
        assertEquals(a, back[0].toProfile("secret-key", null))
        assertEquals(c, back[2].toProfile(null, c.customUrl))
        assertNull(back[0].toProfile(null, null))
    }

    @Test fun newestFirstAndCapped() {
        var l = emptyList<ProfileHistory.Entry>()
        repeat(ProfileHistory.MAX + 3) { l = ProfileHistory.upsert(l, ProfileHistory.entryFor(b.copy(device = "cam$it"))) }
        assertEquals(ProfileHistory.MAX, l.size)
        assertEquals("cam${ProfileHistory.MAX + 2}", l.first().device)
        l = ProfileHistory.upsert(l, ProfileHistory.entryFor(b.copy(device = "cam5")))
        assertEquals("cam5", l.first().device); assertEquals(ProfileHistory.MAX, l.size)
    }

    @Test fun userNameWinsAndRoundTrips() {
        val e = ProfileHistory.entryFor(c, " HQ ")
        assertEquals("HQ", e.label)
        assertEquals(e, ProfileHistory.decode(ProfileHistory.encode(listOf(e))).single())
        assertEquals(ProfileHistory.entryFor(c).id, e.id)
    }

    @Test fun junkIsIgnored() {
        assertEquals(emptyList<ProfileHistory.Entry>(), ProfileHistory.decode("{"))
        assertEquals("?", ProfileHistory.labelOf("not a url"))
    }
}
