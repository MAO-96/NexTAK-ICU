package io.github.mao96.streamcore

import io.github.mao96.streamcore.cot.TakPackage
import io.github.mao96.streamcore.secure.CertImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixture: a throwaway data package laid out like the ones TAK servers hand out (test-only keys). */
class TakPackageTest {
    private val zip = javaClass.classLoader!!.getResourceAsStream("tak/package-zip.bin")!!.readBytes()

    @Test fun readsServerPasswordsAndFiles() {
        assertTrue(TakPackage.isZip(zip))
        val c = TakPackage.parseZip(zip)
        assertEquals("tak.example.com", c.host)
        assertEquals(8089, c.port)
        assertEquals("atakatak", c.clientPassword)
        assertNotNull(c.clientP12)
        assertNotNull(c.trustP12)
    }

    @Test fun clientIdentityAndTruststore() {
        val c = TakPackage.parseZip(zip)
        val id = TakPackage.identity(c.clientP12!!, c.clientPassword!!)
        assertEquals("CN=test-phone", id.subject)
        assertTrue(id.keyManagers.isNotEmpty())
        assertEquals(1, CertImport.parse(c.trustP12!!, c.trustPassword!!.toCharArray()).size)
    }

    @Test(expected = TakPackage.WrongPassword::class)
    fun wrongPassword() { TakPackage.identity(TakPackage.parseZip(zip).clientP12!!, "nope") }

    @Test(expected = TakPackage.NoKey::class)
    fun truststoreIsNotAClientCertificate() {
        val c = TakPackage.parseZip(zip)
        TakPackage.identity(c.trustP12!!, c.trustPassword!!)
    }
}
