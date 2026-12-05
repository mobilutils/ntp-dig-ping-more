package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.cert.CertificateExpiredException
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

// ─────────────────────────────────────────────────────────────────────────────
// Domain models
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Parsed fields from an X.509 Distinguished Name.
 */
data class DistinguishedName(
    val cn: String?,
    val o:  String?,
    val ou: String?,
    val c:  String?,
)

/**
 * A single Subject Alternative Name entry.
 *
 * @param type  SAN_TYPE_DNS or SAN_TYPE_IP
 * @param value The hostname or IP address string.
 */
data class SanEntry(val type: String, val value: String)

/** Validity status derived from the certificate's expiry date. */
enum class CertValidityStatus {
    /** Certificate is valid and expires more than 30 days from now. */
    VALID,
    /** Certificate is valid but expires within the next 30 days. */
    EXPIRING_SOON,
    /** Certificate has already expired. */
    EXPIRED,
}

/**
 * All metadata extracted from an X.509 TLS certificate in the chain.
 *
 * All date strings are ISO-8601 formatted in UTC.
 *
 * @param chainPosition 0-based index in the chain (0 = leaf, 1 = first intermediate, etc.)
 */
data class CertificateInfo(
    val host: String,
    val port: Int,
    val subject: DistinguishedName,
    val issuer:  DistinguishedName,
    val notBefore:          String,
    val notAfter:           String,
    val validityStatus:     CertValidityStatus,
    val daysUntilExpiry:    Long,    // negative = already expired
    val serialNumber:       String,  // hexadecimal
    val sha256Fingerprint:  String,  // colon-separated upper-case hex
    val sha1Fingerprint:    String,  // colon-separated upper-case hex
    val subjectAltNames:    List<SanEntry>,
    val keyAlgorithm:       String,  // e.g. "RSA"
    val keySize:            Int,     // e.g. 2048; -1 if unknown
    val version:            Int,     // X.509 certificate version (1, 2, or 3)
    val signatureAlgorithm: String,  // e.g. "SHA256withRSA"
    val chainDepth:         Int,     // number of certs in chain (1 = leaf only)
    val chainPosition:      Int,      // 0-based index (0 = leaf)
    val resolvedIp:         String? = null,
)

// ─────────────────────────────────────────────────────────────────────────────
// Result sealed hierarchy
// ─────────────────────────────────────────────────────────────────────────────

sealed class HttpsCertResult {
    /** TLS handshake succeeded and the cert chain is fully trusted. */
    data class Success(val info: CertificateInfo) : HttpsCertResult()

    /** No active network connection. */
    data object NoNetwork : HttpsCertResult()

    /** The hostname could not be resolved. */
    data class HostnameUnresolved(val host: String) : HttpsCertResult()

    /** Connection or handshake timed out. */
    data class Timeout(val host: String) : HttpsCertResult()

    /**
     * The leaf certificate is expired. The full chain is still extracted
     * and exposed so the UI can display each cert in the chain with a warning.
     */
    data class CertExpired(val chain: List<CertificateInfo>, val reason: String) : HttpsCertResult()

    /**
      * The certificate chain is not trusted by the system (e.g. untrusted root,
      * unknown CA). The full certificate chain data is always extracted and exposed
      * so the UI can display each cert in the chain with a warning.
      */
    data class UntrustedChain(val chain: List<CertificateInfo>, val reason: String) : HttpsCertResult()

     /** Any other error during the handshake or parsing phase. */
    data class Error(val message: String) : HttpsCertResult()

    /** Proxy PAC fetch or evaluation failed — connection was not attempted. */
    data class ProxyError(val reason: String) : HttpsCertResult()

    /** Device lacks a routable IPv6 address while forced IPv6 DNS resolution is enabled. */
    data class NoIpv6Network(val message: String) : HttpsCertResult()
}

// ─────────────────────────────────────────────────────────────────────────────
// Recording TrustManager
// ─────────────────────────────────────────────────────────────────────────────

/**
 * A [X509TrustManager] that wraps the system default PKIX trust manager.
 *
 * The full chain is recorded **before** calling the system trust manager,
 * so untrusted or expired chains are still captured for inspection.
 * The system manager's [checkServerTrusted] still enforces PKIX rules —
 * if validation fails the exception propagates but the chain is already recorded.
 */
private class RecordingTrustManager(private val systemTm: X509TrustManager) : X509TrustManager {

    /** Populated on every [checkServerTrusted] call, regardless of validation outcome. */
    var chain: Array<out X509Certificate>? = null
        private set

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        // Record BEFORE validation so untrusted/expired chains are still captured.
        this.chain = chain
        systemTm.checkServerTrusted(chain, authType)
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
        systemTm.checkClientTrusted(chain, authType)

    override fun getAcceptedIssuers(): Array<X509Certificate> =
        systemTm.acceptedIssuers
}

// ─────────────────────────────────────────────────────────────────────────────
// Repository
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Connects to an HTTPS endpoint, performs a TLS handshake, and extracts
 * metadata from the peer's leaf certificate.
 *
 * TLS validation follows the standard Android PKIX chain — no security
 * shortcuts are taken. Expired and self-signed certificates are detected
 * by catching the specific exceptions and mapped to dedicated result types
 * so the UI can still display the parsed certificate fields.
 */
class HttpsCertRepository(
    private val proxyResolver: ProxyResolver? = null,
    private val hostResolver: HostResolver = AndroidHostResolver(),
) {

    companion object {
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS    = 10_000

        private val ISO_FMT = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        private val EXPIRY_WARN_DAYS = 30L

        const val ERROR_NO_CERT_IN_CHAIN = "No certificate in chain"
        const val ERROR_TLS_HANDSHAKE_FAILED = "TLS handshake failed"
        const val ERROR_NETWORK_UNREACHABLE = "Network is unreachable"
        const val ERROR_UNKNOWN = "Unknown error"
        const val ERROR_PROXY_CLOSED = "Proxy closed connection before sending CONNECT response"
        const val ERROR_UNKNOWN_HOST = "Unknown host"
        const val SAN_TYPE_DNS = "DNS"
        const val SAN_TYPE_IP = "IP"
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Fetches and parses the TLS certificate for [host]:[port].
     * Must be called from a coroutine; network I/O runs on [Dispatchers.IO].
     */
    suspend fun fetchCertificate(
        host: String,
        port: Int = 443,
    ): HttpsCertResult = fetchCertificate(host = host, port = port, forceIpv6 = false)

    /**
     * Fetches and parses the TLS certificate for [host]:[port] with optional forced
     * IPv6 (AAAA-only) hostname resolution.
     */
    suspend fun fetchCertificate(
        host: String,
        port: Int,
        forceIpv6: Boolean,
    ): HttpsCertResult = withContext(Dispatchers.IO) {

        // Check for cancellation before SSL context setup
        ensureActive()

        // ── Build the recording SSLContext ────────────────────────────────
        val systemTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        systemTmf.init(null as java.security.KeyStore?) // use system key store
        val systemTm = systemTmf.trustManagers
            .filterIsInstance<X509TrustManager>()
            .firstOrNull()
            ?: return@withContext HttpsCertResult.Error("No system X509TrustManager found")

        val recorder = RecordingTrustManager(systemTm)

        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf(recorder), null)

        var socket: SSLSocket? = null
        var resolvedTargetIp: String? = null

        try {
            // Check for cancellation before connection establishment
            ensureActive()

            // ── Establish connection (direct or proxied) ─────────────────
            val proxy = if (proxyResolver != null) {
                val targetUrl = "https://$host:$port"
                val resolution = if (forceIpv6) {
                    proxyResolver.resolveProxyStrict(targetUrl, true)
                } else {
                    proxyResolver.resolveProxyStrict(targetUrl)
                }
                when (resolution) {
                    is ProxyResolutionResult.Resolved -> resolution.proxy
                    is ProxyResolutionResult.NoProxyConfigured -> null
                    is ProxyResolutionResult.PacFetchFailed ->
                        return@withContext HttpsCertResult.ProxyError(resolution.reason)
                }
            } else {
                null
            }

            socket = if (proxy != null && proxy.type() == Proxy.Type.HTTP) {
                // HTTP CONNECT tunneling for proxied SSL
                createProxiedSSLSocket(
                    targetHost  = host,
                    targetPort  = port,
                    proxy       = proxy,
                    sslFactory  = sslContext.socketFactory,
                    forceIpv6   = forceIpv6,
                )
            } else {
                // Direct connection (no proxy, or SOCKS proxy handled by Socket)
                val targetSocketAddr = if (proxy == null || proxy.type() == Proxy.Type.DIRECT) {
                    val resolvedAddr = hostResolver.resolve(host, forceIpv6)
                    resolvedTargetIp = resolvedAddr.hostAddress
                    InetSocketAddress(resolvedAddr, port)
                } else {
                    InetSocketAddress(host, port)
                }
                (sslContext.socketFactory.createSocket() as SSLSocket).also { s ->
                    DnsResolutionHelper.applySniHostName(s, host)
                    s.connect(targetSocketAddr, CONNECT_TIMEOUT_MS)
                    s.soTimeout = READ_TIMEOUT_MS
                    s.useClientMode = true
                }
            }

            // Check for cancellation before TLS handshake
            ensureActive()

            // ── Attempt handshake ─────────────────────────────────────────
            // Will throw SSLHandshakeException if chain is untrusted/expired.
            socket.startHandshake()

            // ── Parse the trusted chain ───────────────────────────────────
            val chain = recorder.chain
                ?: socket.session.peerCertificates.filterIsInstance<X509Certificate>().toTypedArray()
            if (chain.isEmpty()) return@withContext HttpsCertResult.Error(ERROR_NO_CERT_IN_CHAIN)

            val chainInfo = parseChain(host, port, chain, resolvedTargetIp)
            HttpsCertResult.Success(chainInfo.first())

        } catch (e: CertificateExpiredException) {
            // Chain was recorded before PKIX expiry check — always available.
            val chainInfo = parseChain(host, port, recorder.chain!!, resolvedTargetIp)
            HttpsCertResult.CertExpired(chainInfo, "Certificate expired ${chainInfo.first().notAfter}")

        } catch (e: SSLHandshakeException) {
            // Could be self-signed, wrong host, or other trust failure.
            // Chain was recorded before PKIX validation — always available.
            val chainInfo = parseChain(host, port, recorder.chain!!, resolvedTargetIp)
            val reason = e.localizedMessage ?: ERROR_TLS_HANDSHAKE_FAILED

            // Distinguish expired specifically (PKIX embeds it in the handshake ex)
            val causeIsExpiry = generateSequence(e.cause) { it.cause }
                .any { it is CertificateExpiredException }
            if (causeIsExpiry) {
                HttpsCertResult.CertExpired(chainInfo, "Certificate expired ${chainInfo.first().notAfter}")
            } else {
                HttpsCertResult.UntrustedChain(chainInfo, reason)
            }

        } catch (e: NoIpv6NetworkException) {
            HttpsCertResult.NoIpv6Network(e.message ?: "Device has no routable IPv6 address")

        } catch (e: SocketTimeoutException) {
            HttpsCertResult.Timeout(host)

        } catch (e: UnknownHostException) {
            HttpsCertResult.HostnameUnresolved(host)

        } catch (e: java.net.ConnectException) {
            val msg = e.message.orEmpty()
            if (msg.contains("ENETUNREACH", ignoreCase = true) ||
                msg.contains(ERROR_NETWORK_UNREACHABLE, ignoreCase = true)
            ) {
                HttpsCertResult.NoNetwork
            } else {
                HttpsCertResult.Error("Connection refused or unreachable: ${e.localizedMessage}")
            }

        } catch (e: java.io.IOException) {
            val msg = e.message.orEmpty()
            if (msg.contains("ENETUNREACH", ignoreCase = true) ||
                msg.contains(ERROR_NETWORK_UNREACHABLE, ignoreCase = true)
            ) {
                HttpsCertResult.NoNetwork
            } else {
                HttpsCertResult.Error(e.localizedMessage ?: "I/O error")
            }

        } catch (e: Exception) {
            HttpsCertResult.Error(e.localizedMessage ?: ERROR_UNKNOWN)

        } finally {
            runCatching { socket?.close() }
        }
    }
    // ── CONNECT tunnel (proxied SSL) ───────────────────────────────────────────

    /**
     * Establishes an HTTP CONNECT tunnel through [proxy], then wraps the raw
     * socket with SSL for a transparent TLS handshake to [targetHost]:[targetPort].
     *
     * Steps:
     *  1. Open a raw TCP [Socket] to the proxy address.
     *  2. Send `CONNECT targetHost:targetPort HTTP/1.1\r\n\r\n`.
     *  3. Read the proxy's response; expect `HTTP/1.x 200 ...`.
     *  4. Wrap the raw socket with [sslFactory] for the real TLS handshake.
     *
     * @throws java.io.IOException if the proxy rejects the CONNECT or if the
     *         connection cannot be established within [CONNECT_TIMEOUT_MS].
     */
    // TODO: Proxy authentication is deferred — CONNECT does not send
    //       Proxy-Authorization headers. Add support when needed.
    private suspend fun createProxiedSSLSocket(
        targetHost: String,
        targetPort: Int,
        proxy: java.net.Proxy,
        sslFactory: javax.net.ssl.SSLSocketFactory,
        forceIpv6: Boolean = false,
    ): SSLSocket {
        val proxyAddr = proxy.address() as InetSocketAddress
        val resolvedProxyAddr = if (proxyAddr.isUnresolved || (forceIpv6 && proxyAddr.address !is Inet6Address)) {
            hostResolver.resolve(proxyAddr.hostString, forceIpv6)
        } else {
            proxyAddr.address
        }

        // 1. Raw TCP connection to the proxy
        val rawSocket = Socket()
        rawSocket.connect(
            InetSocketAddress(resolvedProxyAddr, proxyAddr.port),
            CONNECT_TIMEOUT_MS,
        )
        rawSocket.soTimeout = READ_TIMEOUT_MS

        // 2. Send CONNECT request
        val connectRequest = "CONNECT $targetHost:$targetPort HTTP/1.1\r\n" +
                "Host: $targetHost:$targetPort\r\n" +
                "\r\n"
        rawSocket.getOutputStream().apply {
            write(connectRequest.toByteArray(Charsets.US_ASCII))
            flush()
        }

        // 3. Read the proxy's response status line and headers
        val reader = BufferedReader(InputStreamReader(rawSocket.getInputStream(), Charsets.US_ASCII))
        val statusLine = reader.readLine()
            ?: throw java.io.IOException("Proxy closed connection before sending CONNECT response")

        // Expect "HTTP/1.x 200 ..."
        if (!statusLine.contains(" 200 ")) {
            rawSocket.close()
            throw java.io.IOException("Proxy CONNECT failed: $statusLine")
        }

        // Consume remaining headers until the blank line
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
        }

        // 4. Wrap with SSL — autoClose=true so closing SSLSocket also closes rawSocket
        val sslSocket = sslFactory.createSocket(
            rawSocket, targetHost, targetPort, /* autoClose = */ true,
        ) as SSLSocket
        DnsResolutionHelper.applySniHostName(sslSocket, targetHost)
        sslSocket.soTimeout = READ_TIMEOUT_MS
        sslSocket.useClientMode = true

        return sslSocket
    }

    // ── Certificate parsing ───────────────────────────────────────────────────

     /**
       * Parses every certificate in the chain and returns a list ordered
       * leaf → intermediate(s) → root.
       */
    private fun parseChain(
        host: String,
        port: Int,
        chain: Array<out X509Certificate>,
        resolvedIp: String? = null,
     ): List<CertificateInfo> {
        return chain.mapIndexed { index, cert ->
            val now = Date()
            val notAfter = cert.notAfter
            val isExpired = now.after(notAfter)
            val daysLeft = TimeUnit.MILLISECONDS.toDays(notAfter.time - now.time)
            val status = when {
                isExpired -> CertValidityStatus.EXPIRED
                daysLeft <= EXPIRY_WARN_DAYS -> CertValidityStatus.EXPIRING_SOON
                else -> CertValidityStatus.VALID
             }

            CertificateInfo(
                host = host,
                port = port,
                subject = parseDn(cert.subjectX500Principal),
                issuer = parseDn(cert.issuerX500Principal),
                notBefore = "${ISO_FMT.format(cert.notBefore)} UTC",
                notAfter = "${ISO_FMT.format(cert.notAfter)} UTC",
                validityStatus = status,
                daysUntilExpiry = daysLeft,
                serialNumber = cert.serialNumber.toString(16).uppercase(),
                sha256Fingerprint = fingerprint(cert, "SHA-256"),
                sha1Fingerprint = fingerprint(cert, "SHA-1"),
                subjectAltNames = parseSans(cert),
                keyAlgorithm = cert.publicKey.algorithm,
                keySize = keySize(cert),
                version = cert.version,
                signatureAlgorithm = cert.sigAlgName,
                chainDepth = chain.size,
                chainPosition = index,
                resolvedIp = resolvedIp,
             )
         }
     }

    /** Parses a [X500Principal] into its component parts. */
    private fun parseDn(principal: X500Principal): DistinguishedName {
        // RFC 2253 format: CN=foo,O=bar,OU=baz,C=US
        val rfc2253 = principal.getName(X500Principal.RFC2253)
        return DistinguishedName(
            cn = dnComponent(rfc2253, "CN"),
            o  = dnComponent(rfc2253, "O"),
            ou = dnComponent(rfc2253, "OU"),
            c  = dnComponent(rfc2253, "C"),
        )
    }

    /**
     * Extracts a single attribute value from an RFC 2253 DN string.
     *
     * Handles quoted values and escaped commas (simplified — sufficient for
     * most real-world certs).
     */
    private fun dnComponent(rfc2253: String, attr: String): String? {
        // Regex: attr=<value> where value stops at an unescaped comma
        val pattern = Regex("""(?:^|,)\s*${Regex.escape(attr)}=([^,]*)""", RegexOption.IGNORE_CASE)
        return pattern.find(rfc2253)?.groupValues?.getOrNull(1)?.trim()?.ifEmpty { null }
    }

    /** Computes a colon-separated hex fingerprint of the certificate's DER encoding. */
    private fun fingerprint(cert: X509Certificate, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(cert.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    /** Extracts Subject Alternative Names from the certificate extension. */
    @Suppress("UNCHECKED_CAST")
    private fun parseSans(cert: X509Certificate): List<SanEntry> {
        return try {
            cert.subjectAlternativeNames?.mapNotNull { san ->
                val typeCode = (san[0] as? Int) ?: return@mapNotNull null
                val value    = san[1]?.toString() ?: return@mapNotNull null
                when (typeCode) {
                    2  -> SanEntry(SAN_TYPE_DNS, value)   // dNSName
                    7  -> SanEntry(SAN_TYPE_IP,  value)   // iPAddress
                    else -> null                   // skip URI, email, etc.
                }
            }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Returns the public key size in bits, or -1 if the type is not recognised. */
    private fun keySize(cert: X509Certificate): Int = when (val key = cert.publicKey) {
        is RSAPublicKey -> key.modulus.bitLength()
        is ECPublicKey  -> key.params?.order?.bitLength() ?: -1
        else            -> -1
    }
}
