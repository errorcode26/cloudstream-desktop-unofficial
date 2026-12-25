package com.lagradost.cloudstream3.desktop.network.ssl

import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.Principal
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.X509TrustManager
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthorityCertificateTrustTest {

    @Suppress("DEPRECATION")
    private class DummyX509Certificate(private val keyAlgorithm: String) : X509Certificate() {
        private val key = object : PublicKey {
            override fun getAlgorithm(): String = keyAlgorithm
            override fun getFormat(): String = "X.509"
            override fun getEncoded(): ByteArray = ByteArray(0)
        }
        override fun getPublicKey(): PublicKey = key
        override fun checkValidity() {}
        override fun checkValidity(date: Date?) {}
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        @Deprecated("Deprecated in Java")
        override fun getIssuerDN(): Principal = Principal { "CN=Test" }
        @Deprecated("Deprecated in Java")
        override fun getSubjectDN(): Principal = Principal { "CN=Test" }
        override fun getNotBefore(): Date = Date()
        override fun getNotAfter(): Date = Date()
        override fun getTBSCertificate(): ByteArray = ByteArray(0)
        override fun getSignature(): ByteArray = ByteArray(0)
        override fun getSigAlgName(): String = "SHA256withRSA"
        override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
        override fun getEncoded(): ByteArray = ByteArray(0)
        override fun verify(key: PublicKey?) {}
        override fun verify(key: PublicKey?, sigProvider: String?) {}
        override fun toString(): String = "DummyX509Certificate($keyAlgorithm)"
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun getCriticalExtensionOIDs(): Set<String>? = null
        override fun getNonCriticalExtensionOIDs(): Set<String>? = null
        override fun getExtensionValue(oid: String?): ByteArray? = null
    }

    @Test
    fun testNormalizeAuthType_ConvertsGenericToRsaForRsaKey() {
        var capturedAuthType: String? = null
        val baseTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                capturedAuthType = authType
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val wrapped = AuthorityCertificateTrust.wrap(baseTm)
        val rsaCert = DummyX509Certificate("RSA")

        wrapped.checkServerTrusted(arrayOf(rsaCert), "GENERIC")
        assertEquals("RSA", capturedAuthType, "authType 'GENERIC' must be normalized to 'RSA' for RSA certificates")
    }

    @Test
    fun testNormalizeAuthType_ConvertsGenericToEcdsaForEcKey() {
        var capturedAuthType: String? = null
        val baseTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                capturedAuthType = authType
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val wrapped = AuthorityCertificateTrust.wrap(baseTm)
        val ecCert = DummyX509Certificate("EC")

        wrapped.checkServerTrusted(arrayOf(ecCert), "GENERIC")
        assertEquals("ECDSA", capturedAuthType, "authType 'GENERIC' must be normalized to 'ECDSA' for EC certificates")
    }

    @Test
    fun testNormalizeAuthType_PreservesStandardAuthType() {
        var capturedAuthType: String? = null
        val baseTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                capturedAuthType = authType
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val wrapped = AuthorityCertificateTrust.wrap(baseTm)
        val rsaCert = DummyX509Certificate("RSA")

        wrapped.checkServerTrusted(arrayOf(rsaCert), "ECDHE_RSA")
        assertEquals("ECDHE_RSA", capturedAuthType, "Standard authType 'ECDHE_RSA' must be preserved unchanged")
    }

    @Test
    fun testExtendedTrustManagerMethods_NormalizeAuthType() {
        var capturedSocketAuthType: String? = null
        var capturedEngineAuthType: String? = null

        val baseTm = object : javax.net.ssl.X509ExtendedTrustManager() {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?, socket: java.net.Socket?) {}
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?, engine: javax.net.ssl.SSLEngine?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?, socket: java.net.Socket?) {
                capturedSocketAuthType = authType
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?, engine: javax.net.ssl.SSLEngine?) {
                capturedEngineAuthType = authType
            }
        }

        val wrapped = AuthorityCertificateTrust.wrap(baseTm)
        val rsaCert = DummyX509Certificate("RSA")

        wrapped.checkServerTrusted(arrayOf(rsaCert), "GENERIC", null as java.net.Socket?)
        assertEquals("RSA", capturedSocketAuthType)

        wrapped.checkServerTrusted(arrayOf(rsaCert), "GENERIC", null as javax.net.ssl.SSLEngine?)
        assertEquals("RSA", capturedEngineAuthType)
    }

    @Test
    fun testAiaDownloadRejectsInsecureOrPrivateUrlsAndBoundsSize() {
        assertFalse(AuthorityCertificateTrust.isAllowedAiaUrl("ftp://example.com/ca.crt"))
        assertTrue(AuthorityCertificateTrust.isAllowedAiaUrl("http://93.184.216.34/ca.crt"))
        assertFalse(AuthorityCertificateTrust.isAllowedAiaUrl("https://127.0.0.1/ca.crt"))
        assertFalse(AuthorityCertificateTrust.isAllowedAiaUrl("https://localhost/ca.crt"))
        assertFalse(AuthorityCertificateTrust.isAllowedAiaUrl("https://192.168.1.10/ca.crt"))
        assertFalse(AuthorityCertificateTrust.isAllowedAiaUrl("https://0.1.2.3/ca.crt"))
        assertFalse(AuthorityCertificateTrust.isAllowedAiaUrl("https://198.18.0.1/ca.crt"))
        assertFalse(AuthorityCertificateTrust.isAllowedAiaUrl("https://240.0.0.1/ca.crt"))
        assertFalse(AuthorityCertificateTrust.isAllowedAiaUrl("https://[::127.0.0.1]/ca.crt"))
        assertFalse(AuthorityCertificateTrust.isAllowedAiaUrl("https://[64:ff9b::1]/ca.crt"))
        assertFalse(AuthorityCertificateTrust.isAllowedAiaUrl("https://[2002:7f00:1::1]/ca.crt"))

        val oversized = ByteArray(600_000) { 1 }
        assertNull(AuthorityCertificateTrust.readBoundedBytes(ByteArrayInputStream(oversized), 512 * 1024))

        val small = byteArrayOf(1, 2, 3)
        assertContentEquals(small, AuthorityCertificateTrust.readBoundedBytes(ByteArrayInputStream(small), 512 * 1024))

        assertFailsWith<java.net.UnknownHostException> {
            AuthorityCertificateTrust.resolvePublicAddresses("localhost")
        }
    }
}
