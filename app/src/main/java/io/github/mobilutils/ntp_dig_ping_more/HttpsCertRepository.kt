package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateExpiredException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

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
    open val isProxyfied: Boolean = false
    open val proxyTarget: String? = null

    /** TLS handshake succeeded and the cert chain is fully trusted. */
    data class Success(
        val info: CertificateInfo,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : HttpsCertResult()

    /** No active network connection. */
    data object NoNetwork : HttpsCertResult()

    /** The hostname could not be resolved (or had no AAAA record when IPv6 is forced). */
    data class HostnameUnresolved(
        val host: String,
        override val isProxyfied: Boolean = false,
        val noAaaaRecord: Boolean = false,
        val noARecord: Boolean = false,
        val detail: String? = null,
        override val proxyTarget: String? = null,
    ) : HttpsCertResult()

    /** Connection or handshake timed out. */
    data class Timeout(
        val host: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : HttpsCertResult()

    /**
     * The leaf certificate is expired. The full chain is still extracted
     * and exposed so the UI can display each cert in the chain with a warning.
     */
    data class CertExpired(
        val chain: List<CertificateInfo>,
        val reason: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : HttpsCertResult()

    /**
      * The certificate chain is not trusted by the system (e.g. untrusted root,
      * unknown CA). The full certificate chain data is always extracted and exposed
      * so the UI can display each cert in the chain with a warning.
      */
    data class UntrustedChain(
        val chain: List<CertificateInfo>,
        val reason: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : HttpsCertResult()

     /** Any other error during the handshake or parsing phase. */
    data class Error(
        val message: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : HttpsCertResult()

    /** Proxy PAC fetch or evaluation failed — connection was not attempted. */
    data class ProxyError(
        val reason: String,
        override val isProxyfied: Boolean = true,
        override val proxyTarget: String? = null,
    ) : HttpsCertResult()

    /** Device lacks a routable IPv6 address while forced IPv6 DNS resolution is enabled. */
    data class NoIpv6Network(
        val message: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : HttpsCertResult()

    /** Device lacks a routable IPv4 address while forced IPv4 DNS resolution is enabled. */
    data class NoIpv4Network(
        val message: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : HttpsCertResult()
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

        const val ERROR_NO_CERT_IN_CHAIN = "No certificate in chain"
        const val ERROR_TLS_HANDSHAKE_FAILED = "TLS handshake failed"
        const val ERROR_NETWORK_UNREACHABLE = "Network is unreachable"
        const val ERROR_UNKNOWN = "Unknown error"
        const val ERROR_PROXY_CLOSED = "Proxy closed connection before sending CONNECT response"
        const val ERROR_UNKNOWN_HOST = "Unknown host"
        const val SAN_TYPE_DNS = TlsSupport.SAN_TYPE_DNS
        const val SAN_TYPE_IP = TlsSupport.SAN_TYPE_IP
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Fetches and parses the TLS certificate for [host]:[port].
     * Must be called from a coroutine; network I/O runs on [Dispatchers.IO].
     */
    suspend fun fetchCertificate(
        host: String,
        port: Int = 443,
    ): HttpsCertResult = fetchCertificate(host = host, port = port, addressFamily = DnsAddressFamily.SYSTEM)

    /**
     * Fetches and parses the TLS certificate for [host]:[port] with optional forced
     * IPv6 (AAAA-only) hostname resolution.
     */
    suspend fun fetchCertificate(
        host: String,
        port: Int,
        forceIpv6: Boolean,
    ): HttpsCertResult = fetchCertificate(
        host = host,
        port = port,
        addressFamily = if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM,
    )

    /**
     * Fetches and parses the TLS certificate for [host]:[port] honoring [addressFamily].
     */
    suspend fun fetchCertificate(
        host: String,
        port: Int,
        addressFamily: DnsAddressFamily,
    ): HttpsCertResult = withContext(Dispatchers.IO) {

        // Check for cancellation before SSL context setup
        ensureActive()
        val host = HostValidator.validateTargetHost(host).getOrElse { err ->
            val msg = err.message ?: "Invalid host"
            AppLogger.e(LogCategory.HTTPS_CERT, "Cert rejected invalid host: $msg")
            return@withContext HttpsCertResult.Error(msg)
        }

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
        var usedProxy = false
        var usedProxyTarget: String? = null

        try {
            // Check for cancellation before connection establishment
            ensureActive()

            // ── Establish connection (direct or proxied) ─────────────────
            val proxy = if (proxyResolver != null) {
                val targetUrl = "https://$host:$port"
                val resolution = when (addressFamily) {
                    DnsAddressFamily.IPV6_ONLY -> proxyResolver.resolveProxyStrict(targetUrl, true)
                    DnsAddressFamily.IPV4_ONLY -> proxyResolver.resolveProxyStrict(targetUrl, DnsAddressFamily.IPV4_ONLY)
                    DnsAddressFamily.SYSTEM -> proxyResolver.resolveProxyStrict(targetUrl)
                }
                when (resolution) {
                    is ProxyResolutionResult.Resolved -> resolution.proxy
                    is ProxyResolutionResult.NoProxyConfigured -> null
                    is ProxyResolutionResult.PacFetchFailed -> {
                        AppLogger.e(LogCategory.HTTPS_CERT, "Cert $host:$port PAC fetch failed: ${resolution.reason}")
                        return@withContext HttpsCertResult.ProxyError(resolution.reason)
                    }
                }
            } else {
                null
            }
            usedProxy = proxy != null && proxy.type() != Proxy.Type.DIRECT
            usedProxyTarget = if (usedProxy) {
                (proxy?.address() as? InetSocketAddress)?.let { "${it.hostString}:${it.port}" }
            } else {
                null
            }
            if (usedProxy) {
                resolvedTargetIp = "via-proxy"
            }

            socket = if (proxy != null && proxy.type() == Proxy.Type.HTTP) {
                // HTTP CONNECT tunneling for proxied SSL
                TlsSupport.createProxiedSSLSocket(
                    targetHost       = host,
                    targetPort       = port,
                    proxy            = proxy,
                    sslFactory       = sslContext.socketFactory,
                    hostResolver     = hostResolver,
                    addressFamily    = addressFamily,
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs    = READ_TIMEOUT_MS,
                )
            } else if (proxy != null && proxy.type() == Proxy.Type.SOCKS) {
                // SOCKS proxy: resolve the SOCKS proxy host via hostResolver when needed,
                // and pass the destination host unresolved (S4) for remote resolution by the proxy.
                val proxyAddr = proxy.address() as InetSocketAddress
                val proxyHostIsLiteral = DnsResolutionHelper.parseLiteralAddress(proxyAddr.hostString) != null
                val activeDns = if (!proxyHostIsLiteral) hostResolver.safeActiveDnsServer() else null
                val effectiveSocksProxy = if (
                    proxyAddr.isUnresolved ||
                    (activeDns != null && !proxyHostIsLiteral) ||
                    (addressFamily == DnsAddressFamily.IPV6_ONLY && proxyAddr.address !is Inet6Address) ||
                    (addressFamily == DnsAddressFamily.IPV4_ONLY && proxyAddr.address !is Inet4Address)
                ) {
                    val resolvedProxyAddr = hostResolver.resolve(proxyAddr.hostString, addressFamily)
                    Proxy(Proxy.Type.SOCKS, InetSocketAddress(resolvedProxyAddr, proxyAddr.port))
                } else {
                    proxy
                }
                val socksSocket = Socket(effectiveSocksProxy)
                try {
                    socksSocket.connect(InetSocketAddress.createUnresolved(host, port), CONNECT_TIMEOUT_MS)
                    socksSocket.soTimeout = READ_TIMEOUT_MS
                    (sslContext.socketFactory.createSocket(socksSocket, host, port, true) as SSLSocket).also { s ->
                        DnsResolutionHelper.applySniHostName(s, host)
                        s.soTimeout = READ_TIMEOUT_MS
                        s.useClientMode = true
                    }
                } catch (e: Throwable) {
                    runCatching { socksSocket.close() }
                    throw e
                }
            } else {
                // Direct connection
                val resolvedAddr = hostResolver.resolve(host, addressFamily)
                resolvedTargetIp = resolvedAddr.hostAddress
                val targetSocketAddr = InetSocketAddress(resolvedAddr, port)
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
            if (chain.isEmpty()) return@withContext HttpsCertResult.Error(ERROR_NO_CERT_IN_CHAIN, isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

            val chainInfo = TlsSupport.parseChain(host, port, chain, resolvedTargetIp)
            AppLogger.i(
                LogCategory.HTTPS_CERT,
                "Cert $host:$port status=${chainInfo.first().validityStatus} depth=${chainInfo.size} proxy=$usedProxy",
            )
            HttpsCertResult.Success(chainInfo.first(), isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: CertificateExpiredException) {
            // Chain was recorded before PKIX expiry check — always available.
            val chainInfo = TlsSupport.parseChain(host, port, recorder.chain!!, resolvedTargetIp)
            AppLogger.w(LogCategory.HTTPS_CERT, "Cert $host:$port expired (${chainInfo.first().notAfter})")
            HttpsCertResult.CertExpired(chainInfo, "Certificate expired ${chainInfo.first().notAfter}", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: SSLHandshakeException) {
            // Could be self-signed, wrong host, or other trust failure.
            // Chain was recorded before PKIX validation — always available.
            val chainInfo = TlsSupport.parseChain(host, port, recorder.chain!!, resolvedTargetIp)
            val reason = e.localizedMessage ?: ERROR_TLS_HANDSHAKE_FAILED

            // Distinguish expired specifically (PKIX embeds it in the handshake ex)
            val causeIsExpiry = generateSequence(e.cause) { it.cause }
                .any { it is CertificateExpiredException }
            if (causeIsExpiry) {
                AppLogger.w(LogCategory.HTTPS_CERT, "Cert $host:$port expired (${chainInfo.first().notAfter})")
                HttpsCertResult.CertExpired(chainInfo, "Certificate expired ${chainInfo.first().notAfter}", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)
            } else {
                AppLogger.w(LogCategory.HTTPS_CERT, "Cert $host:$port untrusted chain: $reason")
                HttpsCertResult.UntrustedChain(chainInfo, reason, isProxyfied = usedProxy, proxyTarget = usedProxyTarget)
            }

        } catch (e: NoIpv6NetworkException) {
            AppLogger.e(LogCategory.HTTPS_CERT, "Cert $host:$port failed: ${e.message ?: "Device has no routable IPv6 address"}")
            HttpsCertResult.NoIpv6Network(e.message ?: "Device has no routable IPv6 address", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: NoIpv4NetworkException) {
            AppLogger.e(LogCategory.HTTPS_CERT, "Cert $host:$port failed: ${e.message ?: "Device has no routable IPv4 address"}")
            HttpsCertResult.NoIpv4Network(e.message ?: "Device has no routable IPv4 address", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: SocketTimeoutException) {
            AppLogger.w(LogCategory.HTTPS_CERT, "Cert $host:$port timed out")
            HttpsCertResult.Timeout(host, isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: NoAaaaRecordException) {
            AppLogger.e(LogCategory.HTTPS_CERT, "Cert $host:$port failed: No AAAA record found for \"${e.host}\"")
            HttpsCertResult.HostnameUnresolved(host, isProxyfied = usedProxy, noAaaaRecord = true, proxyTarget = usedProxyTarget)

        } catch (e: NoARecordException) {
            AppLogger.e(LogCategory.HTTPS_CERT, "Cert $host:$port failed: No A record found for \"${e.host}\"")
            HttpsCertResult.HostnameUnresolved(host, isProxyfied = usedProxy, noARecord = true, proxyTarget = usedProxyTarget)

        } catch (e: CustomDnsResolutionException) {
            val msg = e.message ?: "Cannot resolve hostname \"$host\""
            AppLogger.e(LogCategory.HTTPS_CERT, "Cert $host:$port failed: $msg")
            HttpsCertResult.HostnameUnresolved(
                host = host,
                isProxyfied = usedProxy,
                noAaaaRecord = e.noAaaaRecord,
                noARecord = e.noARecord,
                detail = msg,
                proxyTarget = usedProxyTarget,
            )

        } catch (e: UnknownHostException) {
            AppLogger.e(LogCategory.HTTPS_CERT, "Cert $host:$port failed: Cannot resolve hostname \"$host\"")
            HttpsCertResult.HostnameUnresolved(host, isProxyfied = usedProxy, noAaaaRecord = false, proxyTarget = usedProxyTarget)

        } catch (e: java.net.ConnectException) {
            val msg = e.message.orEmpty()
            if (msg.contains("ENETUNREACH", ignoreCase = true) ||
                msg.contains(ERROR_NETWORK_UNREACHABLE, ignoreCase = true)
            ) {
                AppLogger.w(LogCategory.HTTPS_CERT, "Cert $host:$port no network")
                HttpsCertResult.NoNetwork
            } else {
                AppLogger.e(LogCategory.HTTPS_CERT, "Cert $host:$port connect failed", throwable = e)
                HttpsCertResult.Error("Connection refused or unreachable: ${e.localizedMessage}", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)
            }

        } catch (e: java.io.IOException) {
            val msg = e.message.orEmpty()
            if (msg.contains("ENETUNREACH", ignoreCase = true) ||
                msg.contains(ERROR_NETWORK_UNREACHABLE, ignoreCase = true)
            ) {
                AppLogger.w(LogCategory.HTTPS_CERT, "Cert $host:$port no network")
                HttpsCertResult.NoNetwork
            } else {
                AppLogger.e(LogCategory.HTTPS_CERT, "Cert $host:$port I/O error", throwable = e)
                HttpsCertResult.Error(e.localizedMessage ?: "I/O error", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)
            }

        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e(LogCategory.HTTPS_CERT, "Cert $host:$port failed", throwable = e)
            HttpsCertResult.Error(e.localizedMessage ?: ERROR_UNKNOWN, isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } finally {
            runCatching { socket?.close() }
        }
    }
}
