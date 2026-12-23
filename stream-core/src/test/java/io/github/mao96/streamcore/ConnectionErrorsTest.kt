package io.github.mao96.streamcore

import io.github.mao96.streamcore.select.ConnectionErrors
import io.github.mao96.streamcore.select.ConnectionErrors.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun sortsCommonFailures() {

        assertEquals(Kind.UNTRUSTED_CERT, ConnectionErrors.classify("javax.net.ssl.SSLHandshakeException: Chain validation failed"))
        assertEquals(Kind.AUTH, ConnectionErrors.classify("Error configure stream, 401 Unauthorized"))
        assertEquals(Kind.AUTH, ConnectionErrors.classify("source rejected the user name or password"))
        assertEquals(Kind.DNS, ConnectionErrors.classify("Error configure stream, Unable to resolve host \"tak.example.com\": No address associated with hostname"))
        assertEquals(Kind.UNREACHABLE, ConnectionErrors.classify("failed to connect to /203.0.113.5 (port 8554): connect failed: ENETUNREACH (Network is unreachable)"))
        assertEquals(Kind.REFUSED, ConnectionErrors.classify("failed to connect to /203.0.113.5 (port 8554) after 5000ms: isConnected failed: ECONNREFUSED (Connection refused)"))
        assertEquals(Kind.TIMEOUT, ConnectionErrors.classify("failed to connect to /203.0.113.5 (port 8890) after 5000ms"+": timeout"))
        assertEquals(Kind.DROPPED, ConnectionErrors.classify("disconnected"))
        assertEquals(Kind.SOURCE_UNREACHABLE, ConnectionErrors.classify("source unreachable: rtsp://203.0.113.9/live"))
        assertEquals(Kind.SOURCE_ENDED, ConnectionErrors.classify("source ended: rtsp://203.0.113.9/live"))
        assertEquals(Kind.OTHER, ConnectionErrors.classify("something odd"))
        assertNull(ConnectionErrors.classify(null))
    }
}
