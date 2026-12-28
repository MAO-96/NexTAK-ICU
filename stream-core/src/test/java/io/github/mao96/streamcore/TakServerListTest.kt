package io.github.mao96.streamcore

import io.github.mao96.streamcore.cot.TakServerList
import io.github.mao96.streamcore.cot.TakServerList.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TakServerListTest {
    private fun e(host: String, port: Int = 8089, subject: String = "CN=alpha,O=Team") =
        Entry(TakServerList.idFor(host, port, subject), host, port, subject, false)

    @Test fun sameServerSameId() {
        assertEquals(TakServerList.idFor("Tak.Example.com", 8089, "CN=a"), TakServerList.idFor("tak.example.com", 8089, "CN=a"))
        assertNotEquals(TakServerList.idFor("tak.example.com", 8089, "CN=a"), TakServerList.idFor("tak.example.com", 8089, "CN=b"))
        assertNotEquals(TakServerList.idFor("tak.example.com", 8089, "CN=a"), TakServerList.idFor("tak.example.com", 8443, "CN=a"))
    }

    @Test fun upsertPutsNewestFirstAndReplaces() {
        val a = e("203.0.113.1"); val b = e("203.0.113.2")
        var l = TakServerList.upsert(emptyList(), a)
        l = TakServerList.upsert(l, b)
        assertEquals(listOf(b, a), l)
        l = TakServerList.upsert(l, a.copy(hasTrust = true))
        assertEquals(listOf(a.copy(hasTrust = true), b), l)
    }

    @Test fun keepsAtMostMax() {
        var l = emptyList<Entry>()
        repeat(TakServerList.MAX + 5) { l = TakServerList.upsert(l, e("203.0.113.$it")) }
        assertEquals(TakServerList.MAX, l.size)
        assertEquals("203.0.113.${TakServerList.MAX + 4}", l.first().host)
    }

    @Test fun roundTripsAndSkipsJunk() {
        val l = listOf(e("tak.example.com"), e("203.0.113.9", 8443, "CN=bravo"))
        assertEquals(l, TakServerList.decode(TakServerList.encode(l)))
        assertEquals(emptyList<Entry>(), TakServerList.decode("not json"))
        assertEquals(emptyList<Entry>(), TakServerList.decode(null))
        assertEquals(1, TakServerList.decode("""[{"id":"zz","host":"x"},{"id":"${l[0].id}","host":"tak.example.com"}]""").size)
    }

    @Test fun userName() {
        assertEquals("alpha", e("h").user)
        assertEquals("bravo", e("h", subject = "O=Team,CN=bravo").user)
        assertEquals("plain", e("h", subject = "plain").user)
    }
}
