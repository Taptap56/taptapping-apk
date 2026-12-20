package com.taptap.ping

import com.taptap.ping.engine.core.LinkParser
import com.taptap.ping.engine.core.proto.PinnedCert
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.math.BigInteger
import java.security.MessageDigest
import java.security.Principal
import java.security.PublicKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date

class PinnedCertTest {

    // Stand-in DER bytes; the pin only ever hashes the encoding.
    private val certEncoded = "fake-self-signed-cert-der".toByteArray()
    private val otherEncoded = "some-other-cert-der".toByteArray()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    @Test
    fun `matching fingerprint is accepted`() {
        PinnedCert.verifyEncoded(listOf(certEncoded), sha256Hex(certEncoded))
    }

    @Test
    fun `matching fingerprint anywhere in chain is accepted`() {
        // pinnedCA256 may name the CA cert, not the leaf.
        PinnedCert.verifyEncoded(
            listOf(otherEncoded, certEncoded),
            sha256Hex(certEncoded),
        )
    }

    @Test
    fun `mismatched fingerprint is rejected`() {
        assertThrows(CertificateException::class.java) {
            PinnedCert.verifyEncoded(listOf(certEncoded), sha256Hex(otherEncoded))
        }
    }

    @Test
    fun `empty chain is rejected`() {
        assertThrows(CertificateException::class.java) {
            PinnedCert.verifyEncoded(emptyList(), sha256Hex(certEncoded))
        }
    }

    @Test
    fun `pcs formats parse - plain, colon, space, uppercase, prefixed`() {
        val hex = sha256Hex(certEncoded)
        assertEquals(hex, PinnedCert.normalize(hex))
        assertEquals(hex, PinnedCert.normalize(hex.uppercase()))
        val colon = hex.chunked(2).joinToString(":").uppercase()
        assertEquals(hex, PinnedCert.normalize(colon))
        val spaced = hex.chunked(2).joinToString(" ")
        assertEquals(hex, PinnedCert.normalize(spaced))
        assertEquals(hex, PinnedCert.normalize("sha256:$hex"))
        assertEquals(hex, PinnedCert.normalize("  $hex  "))
        // And the colon form verifies end to end.
        PinnedCert.verifyEncoded(listOf(certEncoded), colon)
    }

    @Test
    fun `malformed pcs is rejected, never ignored`() {
        assertNull(PinnedCert.normalize(""))
        assertNull(PinnedCert.normalize("abc"))
        assertNull(PinnedCert.normalize("z".repeat(64)))
        assertNull(PinnedCert.normalize(sha256Hex(certEncoded).dropLast(2)))
        assertThrows(CertificateException::class.java) {
            PinnedCert.verifyEncoded(listOf(certEncoded), "bukan-fingerprint")
        }
    }

    @Test
    fun `trust manager accepts matching and rejects mismatching cert`() {
        val tm = PinnedCert.trustManager(sha256Hex(certEncoded))
        tm.checkServerTrusted(arrayOf(FakeCert(certEncoded)), "RSA")
        assertThrows(CertificateException::class.java) {
            tm.checkServerTrusted(arrayOf(FakeCert(otherEncoded)), "RSA")
        }
    }

    @Test
    fun `vmess grpc json pcs survives import`() {
        val pin = sha256Hex(certEncoded)
        val json = """{"v":"2","ps":"grpc","add":"203.0.113.10","port":"2097",""" +
            """"id":"00000000-0000-0000-0000-000000000000","aid":"0","scy":"auto",""" +
            """"net":"grpc","type":"gun","host":"ws.example.com","path":"vmess-grpc",""" +
            """"tls":"tls","sni":"ws.example.com","pcs":"$pin"}"""
        val item = LinkParser.parseVmessJson(json)
        assertEquals(pin, item?.pinnedCA256)
        assertEquals("vmess-grpc", item?.serviceName)
    }

    private class FakeCert(private val encoded: ByteArray) : X509Certificate() {
        override fun toString(): String = "FakeCert"
        override fun getEncoded(): ByteArray = encoded
        override fun verify(key: PublicKey) {}
        override fun verify(key: PublicKey, sigProvider: String) {}
        override fun getPublicKey(): PublicKey = throw UnsupportedOperationException()
        override fun checkValidity() {}
        override fun checkValidity(date: Date) {}
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        override fun getIssuerDN(): Principal = Principal { "CN=fake" }
        override fun getSubjectDN(): Principal = Principal { "CN=fake" }
        override fun getNotBefore(): Date = Date(0)
        override fun getNotAfter(): Date = Date(Long.MAX_VALUE)
        override fun getTBSCertificate(): ByteArray = encoded
        override fun getSignature(): ByteArray = ByteArray(0)
        override fun getSigAlgName(): String = "SHA256withRSA"
        override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun getCriticalExtensionOIDs(): Set<String>? = null
        override fun getNonCriticalExtensionOIDs(): Set<String>? = null
        override fun getExtensionValue(oid: String): ByteArray? = null
    }
}
