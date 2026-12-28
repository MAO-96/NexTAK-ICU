package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.Protocol
import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.select.HostKind
import io.github.mao96.streamcore.select.NetworkState
import io.github.mao96.streamcore.select.ProtocolSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolSelectorTest {
    private val p = ServerProfile("s24", "k", hosts = listOf("192.168.0.10", "100.100.1.2"), tlsHost = "tak.example.com")
    private fun list(prof: ServerProfile, net: NetworkState, lock: Protocol? = null) =
        ProtocolSelector.candidates(prof, net, lock).map { "${it.protocol}@${it.host}" }

    @Test fun customUrlWithNamePlaceholderStillHasARoute() {
        val net = NetworkState(onLocalNetwork = false, vpnActive = false)
        assertEquals(listOf("RTMP@live.example.com"), list(ServerProfile.custom("rtmp://live.example.com/app/{name}"), net))
        assertEquals(listOf("SRT@203.0.113.5"), list(ServerProfile.custom("srt://203.0.113.5:8890?streamid=publish:{name}"), net))
    }

    @Test fun publicOnlyUsesEncrypted() {
        assertEquals(listOf("RTSPS@tak.example.com", "RTMPS@tak.example.com"), list(p, NetworkState(onLocalNetwork = false, vpnActive = false)))
    }

    @Test fun lanOrder() {
        assertEquals(
            listOf("RTSP@192.168.0.10", "RTMP@192.168.0.10", "RTSPS@tak.example.com", "RTMPS@tak.example.com"),
            list(p, NetworkState(onLocalNetwork = true, vpnActive = false)),
        )
    }

    @Test fun vpnBeforeLan() {
        val l = list(p, NetworkState(onLocalNetwork = true, vpnActive = true))
        assertEquals("RTSP@100.100.1.2", l.first())
    }

    @Test fun srtFirstWhenEnabled() {
        val l = list(p.copy(srtEnabled = true), NetworkState(onLocalNetwork = true, vpnActive = false))
        assertEquals("SRT@192.168.0.10", l.first())
        val pub = list(p.copy(srtEnabled = true), NetworkState(onLocalNetwork = false, vpnActive = false))
        assertEquals(listOf("SRT@tak.example.com", "RTSPS@tak.example.com", "RTMPS@tak.example.com"), pub)
    }

    @Test fun neverUnencryptedOnPublicHost() {
        val prof = p.copy(hosts = listOf("203.0.113.5"))
        val all = ProtocolSelector.candidates(prof, NetworkState(onLocalNetwork = true, vpnActive = true))
        assertTrue(all.all { it.protocol.encrypted || it.hostKind != HostKind.PUBLIC })
    }

    @Test fun lockedProtocol() {
        assertEquals(listOf("RTMPS@tak.example.com"), list(p, NetworkState(onLocalNetwork = true, vpnActive = false), Protocol.RTMPS))
    }

    @Test fun offline() = assertEquals(emptyList<String>(), list(p, NetworkState(true, true, connected = false)))

    @Test fun lanWarning() {
        val c = ProtocolSelector.candidates(p, NetworkState(onLocalNetwork = true, vpnActive = true))
        assertTrue(c.first { it.host == "192.168.0.10" }.showUnencryptedWarning)
        assertTrue(!c.first { it.host == "100.100.1.2" }.showUnencryptedWarning)
    }
}
