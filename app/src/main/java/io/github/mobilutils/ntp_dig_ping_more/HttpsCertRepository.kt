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
import java.security.cert.CertPathBuilderException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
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
 * Structured diagnosis category for TLS certificate verification failures so the UI can
 * pinpoint the failing certificate and explain the failure without scraping reason strings.
 */
enum class CertFailureDiagnosisKind {
    LEAF_EXPIRED,
    INTERMEDIATE_OR_ROOT_EXPIRED,
    SELF_SIGNED_LEAF,
    UNTRUSTED_ROOT_CA,
    HOSTNAME_MISMATCH,
    OTHER_TLS_ERROR,
}

/**
 * Result of splitting a raw pasted target string into host and port fields for HTTPS Cert.
 */
data class SplitHttpsTarget(
    val host: String,
    val port: String,
    val droppedPathOrQuery: Boolean = false,
)

/**
 * Pure splitter for pasted HTTPS Cert target inputs (`https://host:8443/docs?a=1`,
 * `http://host/path`, `[2001:db8::1]:8443`, `host:8443`, or plain `host`), while leaving
 * [HostValidator.validateTargetHost] unchanged.
 */
object HttpsCertTargetSplitter {

    private const val DEFAULT_HTTPS_PORT = "443"

    fun split(rawInput: String, currentPort: String = DEFAULT_HTTPS_PORT): SplitHttpsTarget {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return SplitHttpsTarget(host = "", port = currentPort, droppedPathOrQuery = false)
        }

        val (hasExplicitScheme, afterScheme) = when {
            trimmed.startsWith("https://", ignoreCase = true) -> true to trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> true to trimmed.substring(7)
            else -> false to trimmed
        }

        if (!hasExplicitScheme && DnsResolutionHelper.parseIpv6LiteralStrict(trimmed) != null) {
            return SplitHttpsTarget(host = trimmed, port = currentPort, droppedPathOrQuery = false)
        }

        val delimIdx = listOf(
            afterScheme.indexOf('/'),
            afterScheme.indexOf('?'),
            afterScheme.indexOf('#'),
        ).filter { it >= 0 }.minOrNull()

        val rawAuthority = if (delimIdx != null) afterScheme.substring(0, delimIdx) else afterScheme
        val remainder = if (delimIdx != null) afterScheme.substring(delimIdx) else ""
        val droppedPathOrQuery = remainder.isNotEmpty() && remainder != "/"

        val authority = if (hasExplicitScheme) {
            rawAuthority.substringAfterLast('@').trim()
        } else {
            rawAuthority.trim()
        }

        val defaultPort = if (hasExplicitScheme) DEFAULT_HTTPS_PORT else currentPort

        if (authority.startsWith("[")) {
            val closeIdx = authority.indexOf(']')
            if (closeIdx > 1) {
                val innerHost = authority.substring(1, closeIdx)
                val afterBracket = authority.substring(closeIdx + 1)
                if (afterBracket.isEmpty()) {
                    return SplitHttpsTarget(
                        host = innerHost,
                        port = defaultPort,
                        droppedPathOrQuery = droppedPathOrQuery,
                    )
                }
                if (afterBracket.startsWith(":")) {
                    val portStr = afterBracket.substring(1)
                    val validPort = portStr.takeIf { it.all(Char::isDigit) }
                        ?.toIntOrNull()?.takeIf { it in 1..65535 }
                    if (validPort != null) {
                        return SplitHttpsTarget(
                            host = innerHost,
                            port = validPort.toString(),
                            droppedPathOrQuery = droppedPathOrQuery,
                        )
                    }
                }
            }
        }

        if (DnsResolutionHelper.parseIpv6LiteralStrict(authority) != null) {
            return SplitHttpsTarget(
                host = authority,
                port = defaultPort,
                droppedPathOrQuery = droppedPathOrQuery,
            )
        }

        val firstColon = authority.indexOf(':')
        val lastColon = authority.lastIndexOf(':')
        if (firstColon > 0 && firstColon == lastColon && lastColon < authority.length - 1) {
            val candidateHost = authority.substring(0, lastColon).trim()
            val candidatePortStr = authority.substring(lastColon + 1).trim()
            val validPort = candidatePortStr.takeIf { it.all(Char::isDigit) }
                ?.toIntOrNull()?.takeIf { it in 1..65535 }
            if (candidateHost.isNotEmpty() && validPort != null) {
                return SplitHttpsTarget(
                    host = candidateHost,
                    port = validPort.toString(),
                    droppedPathOrQuery = droppedPathOrQuery,
                )
            }
        }

        return SplitHttpsTarget(
            host = authority,
            port = defaultPort,
            droppedPathOrQuery = droppedPathOrQuery,
        )
    }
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
        val chain: List<CertificateInfo> = listOf(info),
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
     * A certificate in the chain is expired. The full chain is still extracted
     * and exposed so the UI can display each cert in the chain with a warning.
     */
    data class CertExpired(
        val chain: List<CertificateInfo>,
        val reason: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
        val failedChainPosition: Int = 0,
        val diagnosisKind: CertFailureDiagnosisKind = CertFailureDiagnosisKind.LEAF_EXPIRED,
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
        val failedChainPosition: Int = 0,
        val diagnosisKind: CertFailureDiagnosisKind = CertFailureDiagnosisKind.OTHER_TLS_ERROR,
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
    private val trustManagerOverride: X509TrustManager? = null,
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

        /**
         * Identifies the 0-based chain index and diagnosis kind for an expired certificate chain.
         */
        internal fun diagnoseExpiredChain(
            chain: List<CertificateInfo>,
        ): Pair<Int, CertFailureDiagnosisKind> {
            val failedPos = chain.indexOfFirst { it.validityStatus == CertValidityStatus.EXPIRED }
                .takeIf { it >= 0 } ?: 0
            val kind = if (failedPos == 0) {
                CertFailureDiagnosisKind.LEAF_EXPIRED
            } else {
                CertFailureDiagnosisKind.INTERMEDIATE_OR_ROOT_EXPIRED
            }
            return failedPos to kind
        }

        /**
         * Classifies an untrusted TLS handshake failure and pinpoints the 0-based chain index
         * responsible (leaf for self-signed / hostname mismatch, root/top-most cert for untrusted CA).
         */
        internal fun diagnoseUntrustedChain(
            chain: List<CertificateInfo>,
            rawChain: Array<out X509Certificate>? = null,
            error: Throwable? = null,
        ): Pair<Int, CertFailureDiagnosisKind> {
            val causes = if (error != null) generateSequence(error) { it.cause }.toList() else emptyList()
            val messagesLower = causes.mapNotNull { it.message?.lowercase(Locale.US) }

            val isHostnameMismatch = causes.any { it is SSLPeerUnverifiedException } ||
                messagesLower.any { msg ->
                    msg.contains("hostname") ||
                        msg.contains("host name") ||
                        msg.contains("no subject alternative") ||
                        msg.contains("subject alternative") ||
                        msg.contains("does not match")
                }
            if (isHostnameMismatch) {
                return 0 to CertFailureDiagnosisKind.HOSTNAME_MISMATCH
            }

            if (chain.isEmpty()) {
                return 0 to CertFailureDiagnosisKind.OTHER_TLS_ERROR
            }

            val leafIsSelfSigned = if (rawChain != null && rawChain.isNotEmpty()) {
                rawChain[0].subjectX500Principal == rawChain[0].issuerX500Principal
            } else {
                chain.first().subject == chain.first().issuer
            }

            if (chain.size == 1 && leafIsSelfSigned) {
                return 0 to CertFailureDiagnosisKind.SELF_SIGNED_LEAF
            }

            val isTrustPathError = causes.any {
                it is CertPathValidatorException ||
                    it is CertPathBuilderException ||
                    it is CertificateException
            } || messagesLower.any { msg ->
                msg.contains("trust anchor") ||
                    msg.contains("certification path") ||
                    msg.contains("pkix") ||
                    msg.contains("untrusted") ||
                    msg.contains("self-signed") ||
                    msg.contains("self signed") ||
                    msg.contains("unknown ca") ||
                    msg.contains("certificate_unknown")
            }

            if (isTrustPathError || chain.size > 1) {
                return (chain.size - 1).coerceAtLeast(0) to CertFailureDiagnosisKind.UNTRUSTED_ROOT_CA
            }

            return 0 to CertFailureDiagnosisKind.OTHER_TLS_ERROR
        }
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
        timeoutMs: Long? = null,
    ): HttpsCertResult = withContext(Dispatchers.IO) {
        val connectTimeoutMs = (timeoutMs ?: CONNECT_TIMEOUT_MS.toLong())
            .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        val readTimeoutMs = (timeoutMs ?: READ_TIMEOUT_MS.toLong())
            .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()

        // Check for cancellation before SSL context setup
        ensureActive()
        val host = HostValidator.validateTargetHost(host).getOrElse { err ->
            val msg = err.message ?: "Invalid host"
            AppLogger.e(LogCategory.HTTPS_CERT, "Cert rejected invalid host: $msg")
            return@withContext HttpsCertResult.Error(msg)
        }

        // ── Build the recording SSLContext ────────────────────────────────
        val systemTm = trustManagerOverride ?: run {
            val systemTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            systemTmf.init(null as java.security.KeyStore?) // use system key store
            systemTmf.trustManagers
                .filterIsInstance<X509TrustManager>()
                .firstOrNull()
                ?: return@withContext HttpsCertResult.Error("No system X509TrustManager found")
        }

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
                    connectTimeoutMs = connectTimeoutMs,
                    readTimeoutMs    = readTimeoutMs,
                )
            } else if (proxy != null && proxy.type() == Proxy.Type.SOCKS) {
                // SOCKS proxy: resolve the SOCKS proxy host via hostResolver when needed,
                // and pass the destination host unresolved (S4) for remote resolution by the proxy.
                val effectiveSocksProxy = TlsSupport.resolveSocksProxy(proxy, hostResolver, addressFamily)
                val socksSocket = Socket(effectiveSocksProxy)
                try {
                    socksSocket.connect(InetSocketAddress.createUnresolved(host, port), connectTimeoutMs)
                    socksSocket.soTimeout = readTimeoutMs
                    (sslContext.socketFactory.createSocket(socksSocket, host, port, true) as SSLSocket).also { s ->
                        DnsResolutionHelper.applySniHostName(s, host)
                        s.soTimeout = readTimeoutMs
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
                    s.connect(targetSocketAddr, connectTimeoutMs)
                    s.soTimeout = readTimeoutMs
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
            HttpsCertResult.Success(
                info = chainInfo.first(),
                isProxyfied = usedProxy,
                proxyTarget = usedProxyTarget,
                chain = chainInfo,
            )

        } catch (e: CertificateExpiredException) {
            // Chain was recorded before PKIX expiry check — always available.
            val rawChain = recorder.chain
            if (rawChain.isNullOrEmpty()) {
                return@withContext HttpsCertResult.Error(
                    e.localizedMessage ?: ERROR_TLS_HANDSHAKE_FAILED,
                    isProxyfied = usedProxy,
                    proxyTarget = usedProxyTarget,
                )
            }
            val chainInfo = TlsSupport.parseChain(host, port, rawChain, resolvedTargetIp)
            val (failedPos, diagnosisKind) = diagnoseExpiredChain(chainInfo)
            val failedCert = chainInfo.getOrElse(failedPos) { chainInfo.first() }
            AppLogger.w(LogCategory.HTTPS_CERT, "Cert $host:$port expired (${failedCert.notAfter})")
            HttpsCertResult.CertExpired(
                chain = chainInfo,
                reason = "Certificate expired ${failedCert.notAfter}",
                isProxyfied = usedProxy,
                proxyTarget = usedProxyTarget,
                failedChainPosition = failedPos,
                diagnosisKind = diagnosisKind,
            )

        } catch (e: SSLHandshakeException) {
            // Could be self-signed, wrong host, or other trust failure.
            // Chain was recorded before PKIX validation — always available when server sent certs.
            val rawChain = recorder.chain
            val reason = e.localizedMessage ?: ERROR_TLS_HANDSHAKE_FAILED
            if (rawChain.isNullOrEmpty()) {
                AppLogger.w(LogCategory.HTTPS_CERT, "Cert $host:$port TLS handshake failed without peer chain: $reason")
                return@withContext HttpsCertResult.Error(reason, isProxyfied = usedProxy, proxyTarget = usedProxyTarget)
            }
            val chainInfo = TlsSupport.parseChain(host, port, rawChain, resolvedTargetIp)

            // Distinguish expired specifically (PKIX embeds it in the handshake ex)
            val causeIsExpiry = generateSequence(e.cause) { it.cause }
                .any { it is CertificateExpiredException }
            if (causeIsExpiry) {
                val (failedPos, diagnosisKind) = diagnoseExpiredChain(chainInfo)
                val failedCert = chainInfo.getOrElse(failedPos) { chainInfo.first() }
                AppLogger.w(LogCategory.HTTPS_CERT, "Cert $host:$port expired (${failedCert.notAfter})")
                HttpsCertResult.CertExpired(
                    chain = chainInfo,
                    reason = "Certificate expired ${failedCert.notAfter}",
                    isProxyfied = usedProxy,
                    proxyTarget = usedProxyTarget,
                    failedChainPosition = failedPos,
                    diagnosisKind = diagnosisKind,
                )
            } else {
                val (failedPos, diagnosisKind) = diagnoseUntrustedChain(chainInfo, rawChain, e)
                AppLogger.w(LogCategory.HTTPS_CERT, "Cert $host:$port untrusted chain: $reason")
                HttpsCertResult.UntrustedChain(
                    chain = chainInfo,
                    reason = reason,
                    isProxyfied = usedProxy,
                    proxyTarget = usedProxyTarget,
                    failedChainPosition = failedPos,
                    diagnosisKind = diagnosisKind,
                )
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
            ensureActive()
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
            ensureActive()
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
