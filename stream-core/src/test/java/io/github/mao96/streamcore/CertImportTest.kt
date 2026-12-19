package io.github.mao96.streamcore

import io.github.mao96.streamcore.config.ServerProfile
import io.github.mao96.streamcore.secure.CertImport
import io.github.mao96.streamcore.secure.TrustRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CertImportTest {
    private fun res(name: String) = javaClass.classLoader!!.getResourceAsStream("certs/$name")!!.readBytes()

    @Test fun readsPemAndDer() {
        assertEquals("CN=Test CA", CertImport.parse(res("ca.pem")).single().subjectX500Principal.name)
        assertEquals("CN=Test CA", CertImport.parse(res("ca.der")).single().subjectX500Principal.name)
    }

    @Test(expected = CertImport.NeedsPassword::class)
    fun p12AsksForPassword() { CertImport.parse(res("trust-p12.bin")) }

    @Test(expected = CertImport.WrongPassword::class)
    fun p12WrongPassword() { CertImport.parse(res("trust-p12.bin"), "nope".toCharArray()) }

    @Test fun p12WithPassword() {
        assertEquals("CN=Test CA", CertImport.parse(res("trust-p12.bin"), "secret".toCharArray()).single().subjectX500Principal.name)
    }

    @Test(expected = CertImport.NoCertificates::class)
    fun garbageRejected() { CertImport.parse("hello".toByteArray()) }

    @Test fun pemRoundTripAndTrust() {
        val certs = CertImport.parse(res("ca.pem"))
        assertEquals(certs, CertImport.fromPem(CertImport.toPem(certs)))
        val tm = CertImport.trustManager(certs)
        // The self-signed CA itself is accepted as a server chain once imported.
        tm.checkServerTrusted(certs.toTypedArray(), "RSA")
        assertTrue(tm.acceptedIssuers.any { it == certs[0] })
    }

    @Test(expected = java.security.cert.CertificateException::class)
    fun notTrustedWithoutImport() {
        CertImport.trustManager(emptyList()).checkServerTrusted(CertImport.parse(res("ca.pem")).toTypedArray(), "RSA")
    }

    @Test fun tlsTargets() {
        assertEquals("tak.example.com" to 8322, TrustRepository.tlsTarget(ServerProfile("d", "k", tlsHost = "tak.example.com")))
        assertEquals("h.example.com" to 8443, TrustRepository.tlsTarget(ServerProfile.custom("rtmps://h.example.com:8443/live/x")))
        assertNull(TrustRepository.tlsTarget(ServerProfile.custom("rtsp://h.example.com/live")))
    }
}
