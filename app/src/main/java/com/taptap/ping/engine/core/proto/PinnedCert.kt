package com.taptap.ping.engine.core.proto

import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Certificate pinning for entries carrying `pcs` (pinnedCA256,
 * v1.0.10): the SHA-256 fingerprint of the server certificate
 * (self-signed on the user's gRPC account, `insecure=0` + `pcs`).
 *
 * Before v1.0.10 the parser stored `pcs` but nothing read it:
 * TlsUtil/OneringTls fell back to the platform default, which
 * rejects a self-signed certificate, so every SNI/Onering check
 * on such an account failed TLS — including the control item —
 * and proved nothing about the bug/SNI being tested.
 *
 * Rules when `pcs` is non-blank (pin wins over `insecure`):
 * - Accept iff ANY certificate in the presented chain has a
 *   SHA-256 fingerprint equal to the pin (leaf for a self-signed
 *   server cert; the CA cert when the pin names the CA, as the
 *   field name pinnedCA256 suggests). Hostname/SNI is NOT checked:
 *   the whole point of the check modes is replacing the SNI with
 *   a bug domain while the server keeps presenting its own cert.
 * - A malformed pin rejects (fail closed) — never silently fall
 *   back to platform default or trust-all.
 * Entries without `pcs` keep the old behaviour exactly:
 * insecure = trust-all, otherwise platform default.
 */
object PinnedCert {

    /**
     * Normalize a `pcs` value to 64 lowercase hex chars, or null
     * when it is not a SHA-256 fingerprint. Accepts plain hex
     * (v2rayNG form), colon/space/hyphen-separated hex (openssl
     * form), an optional `sha256:` or `0x` prefix, any case.
     */
    fun normalize(pcs: String): String? {
        var s = pcs.trim()
        if (s.startsWith("sha256:", ignoreCase = true)) s = s.substring(7)
        if (s.startsWith("0x", ignoreCase = true)) s = s.substring(2)
        s = s.filterNot { it == ':' || it == ' ' || it == '-' || it == '\t' }
            .lowercase()
        if (s.length != 64) return null
        if (!s.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return s
    }

    /** SHA-256 fingerprint (lowercase hex) of a DER-encoded cert. */
    fun fingerprint(encoded: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(encoded)
            .joinToString("") { "%02x".format(it) }

    /**
     * Verify [chainEncoded] (DER bytes, leaf first) against the
     * `pcs` pin. Throws [CertificateException] on a malformed pin,
     * an empty chain, or no matching certificate.
     */
    fun verifyEncoded(chainEncoded: List<ByteArray>, pcs: String) {
        val pin = normalize(pcs)
            ?: throw CertificateException("pin pcs tidak valid (bukan fingerprint SHA-256)")
        if (chainEncoded.isEmpty()) {
            throw CertificateException("Sertifikat server kosong")
        }
        val pinBytes = pin.toByteArray(Charsets.US_ASCII)
        val match = chainEncoded.any { encoded ->
            MessageDigest.isEqual(
                fingerprint(encoded).toByteArray(Charsets.US_ASCII),
                pinBytes,
            )
        }
        if (!match) {
            throw CertificateException("Sertifikat server tidak cocok dengan pin pcs")
        }
    }

    /**
     * TrustManager for the platform SSLSocket path (TlsUtil):
     * pin-only verification, no hostname check. Extends
     * [X509ExtendedTrustManager] so Conscrypt's hostname-aware
     * overloads land here too instead of doing their own
     * hostname verification against the (replaced) SNI.
     */
    fun trustManager(pcs: String): X509ExtendedTrustManager =
        object : X509ExtendedTrustManager() {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException("client certificate tidak diterima")
            }

            override fun checkClientTrusted(
                chain: Array<X509Certificate>, authType: String, socket: Socket,
            ) = checkClientTrusted(chain, authType)

            override fun checkClientTrusted(
                chain: Array<X509Certificate>, authType: String, engine: SSLEngine,
            ) = checkClientTrusted(chain, authType)

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                verifyEncoded(chain.map { it.encoded }, pcs)
            }

            override fun checkServerTrusted(
                chain: Array<X509Certificate>, authType: String, socket: Socket,
            ) = checkServerTrusted(chain, authType)

            override fun checkServerTrusted(
                chain: Array<X509Certificate>, authType: String, engine: SSLEngine,
            ) = checkServerTrusted(chain, authType)

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
}
