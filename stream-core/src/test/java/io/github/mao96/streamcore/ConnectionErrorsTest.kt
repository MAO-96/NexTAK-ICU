package io.github.mao96.streamcore

import io.github.mao96.streamcore.select.ConnectionErrors
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionErrorsTest {
    @Test fun spotsUntrustedCertificates() {
        // Seen locally from RootEncoder against MediaMTX RTSPS/RTMPS with a self-signed certificate.
        assertTrue(ConnectionErrors.untrustedCertificate("Error configure stream, java.security.cert.CertPathValidatorException: Trust anchor for certification path not found."))
        assertTrue(ConnectionErrors.untrustedCertificate("javax.net.ssl.SSLHandshakeException: Chain validation failed"))
        assertFalse(ConnectionErrors.untrustedCertificate("Error configure stream, Connection refused"))
        assertFalse(ConnectionErrors.untrustedCertificate("disconnected"))
        assertFalse(ConnectionErrors.untrustedCertificate(null))
    }
}
