package io.github.mobilutils.ntp_dig_ping_more

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Minimal zero-dependency ASN.1 DER X.509 v3 certificate & chain generator for offline TLS unit tests.
 */
internal object TestX509ChainHelper {

    data class GeneratedCert(
        val keyPair: KeyPair,
        val cert: X509Certificate,
    )

    private val UTC_TIME_FMT = DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'", Locale.US)
        .withZone(ZoneOffset.UTC)
    private val GEN_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'", Locale.US)
        .withZone(ZoneOffset.UTC)

    // OIDs (DER-encoded OBJECT IDENTIFIER values)
    private val OID_SHA256_WITH_RSA = derOid(1, 2, 840, 113549, 1, 1, 11)
    private val OID_CN = derOid(2, 5, 4, 3)
    private val OID_O = derOid(2, 5, 4, 10)
    private val OID_BASIC_CONSTRAINTS = derOid(2, 5, 29, 19)
    private val OID_SAN = derOid(2, 5, 29, 17)

    fun generateKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    fun generateCert(
        subjectCn: String,
        subjectOrg: String? = null,
        issuerCn: String = subjectCn,
        issuerOrg: String? = subjectOrg,
        subjectKeyPair: KeyPair = generateKeyPair(),
        signingKey: PrivateKey = subjectKeyPair.private,
        serialNumber: Long = System.nanoTime() and 0x7FFF_FFFF_FFFFL,
        notBefore: Instant = Instant.now().minusSeconds(3600),
        notAfter: Instant = Instant.now().plusSeconds(86400L * 90),
        isCa: Boolean = false,
        dnsSans: List<String> = emptyList(),
        ipSans: List<String> = emptyList(),
    ): GeneratedCert {
        val sigAlgSeq = derSequence(OID_SHA256_WITH_RSA, derNull())
        val extensions = mutableListOf<ByteArray>()

        if (isCa) {
            // BasicConstraints ::= SEQUENCE { cA BOOLEAN TRUE }
            val bcVal = derSequence(byteArrayOf(0x01, 0x01, 0xFF.toByte()))
            extensions.add(
                derSequence(
                    OID_BASIC_CONSTRAINTS,
                    byteArrayOf(0x01, 0x01, 0xFF.toByte()), // critical = TRUE
                    derOctetString(bcVal),
                )
            )
        }

        if (dnsSans.isNotEmpty() || ipSans.isNotEmpty()) {
            val sanEntries = mutableListOf<ByteArray>()
            dnsSans.forEach { dns ->
                sanEntries.add(derTag(0x82, dns.toByteArray(Charsets.US_ASCII)))
            }
            ipSans.forEach { ip ->
                sanEntries.add(derTag(0x87, InetAddress.getByName(ip).address))
            }
            val sanVal = derSequence(*sanEntries.toTypedArray())
            extensions.add(derSequence(OID_SAN, derOctetString(sanVal)))
        }

        val tbsElements = mutableListOf(
            derTag(0xA0, derInteger(BigInteger.valueOf(2))), // version = v3 (2)
            derInteger(BigInteger.valueOf(serialNumber.coerceAtLeast(1L))),
            sigAlgSeq,
            derName(issuerCn, issuerOrg),
            derSequence(derTime(notBefore), derTime(notAfter)),
            derName(subjectCn, subjectOrg),
            subjectKeyPair.public.encoded,
        )
        if (extensions.isNotEmpty()) {
            tbsElements.add(derTag(0xA3, derSequence(*extensions.toTypedArray())))
        }
        val tbsCert = derSequence(*tbsElements.toTypedArray())

        val signatureBytes = Signature.getInstance("SHA256withRSA").apply {
            initSign(signingKey)
            update(tbsCert)
        }.sign()

        val fullCertDer = derSequence(tbsCert, sigAlgSeq, derBitString(signatureBytes))
        val cf = CertificateFactory.getInstance("X.509")
        val cert = cf.generateCertificate(ByteArrayInputStream(fullCertDer)) as X509Certificate
        return GeneratedCert(subjectKeyPair, cert)
    }

    fun createTrustManager(vararg trustedRoots: X509Certificate): X509TrustManager {
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        trustedRoots.forEachIndexed { idx, cert ->
            ks.setCertificateEntry("root-$idx", cert)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(ks)
        }
        return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    fun createServerSocket(
        leafKey: PrivateKey,
        chain: Array<X509Certificate>,
    ): SSLServerSocket {
        val password = "changeit".toCharArray()
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("server", leafKey, password, chain)
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, password)
        }
        val ctx = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, null)
        }
        return ctx.serverSocketFactory.createServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
    }

    private fun derName(cn: String, org: String?): ByteArray {
        val rdns = mutableListOf<ByteArray>()
        if (!org.isNullOrBlank()) {
            rdns.add(derSet(derSequence(OID_O, derUtf8String(org))))
        }
        rdns.add(derSet(derSequence(OID_CN, derUtf8String(cn))))
        return derSequence(*rdns.toTypedArray())
    }

    private fun derTime(instant: Instant): ByteArray {
        val year = instant.atZone(ZoneOffset.UTC).year
        return if (year in 1950..2049) {
            derTag(0x17, UTC_TIME_FMT.format(instant).toByteArray(Charsets.US_ASCII))
        } else {
            derTag(0x18, GEN_TIME_FMT.format(instant).toByteArray(Charsets.US_ASCII))
        }
    }

    private fun derSequence(vararg parts: ByteArray): ByteArray = derTag(0x30, concat(*parts))
    private fun derSet(vararg parts: ByteArray): ByteArray = derTag(0x31, concat(*parts))
    private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())
    private fun derOctetString(bytes: ByteArray): ByteArray = derTag(0x04, bytes)
    private fun derUtf8String(text: String): ByteArray = derTag(0x0C, text.toByteArray(Charsets.UTF_8))
    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)
    private fun derBitString(bytes: ByteArray): ByteArray = derTag(0x03, byteArrayOf(0x00) + bytes)

    private fun derOid(vararg arcs: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val buf = mutableListOf<Int>()
            buf.add(v and 0x7F)
            v = v ushr 7
            while (v > 0) {
                buf.add((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            for (j in buf.lastIndex downTo 0) {
                out.write(buf[j])
            }
        }
        return derTag(0x06, out.toByteArray())
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> {
                out.write(0x81)
                out.write(len)
            }
            len < 65536 -> {
                out.write(0x82)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }
}
