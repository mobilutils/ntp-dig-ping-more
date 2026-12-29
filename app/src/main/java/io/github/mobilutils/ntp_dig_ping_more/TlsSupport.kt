package io.github.mobilutils.ntp_dig_ping_more

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/**
 * An [X509TrustManager] that wraps the system default PKIX trust manager.
 *
 * The full certificate chain is always recorded **before** PKIX validation runs so
 * untrusted or expired chains can still be inspected.
 *
 * When [allowUntrusted] is `true` (e.g. `curl -k`), PKIX validation errors are
 * captured into [lastVerifyError] instead of aborting `startHandshake()`.
 */
internal class RecordingTrustManager(
    private val systemTm: X509TrustManager,
    private val allowUntrusted: Boolean = false,
) : X509TrustManager {

    /** Populated on every [checkServerTrusted] call, regardless of validation outcome. */
    @Volatile
    var chain: Array<out X509Certificate>? = null
        private set

    /** Captures any PKIX validation failure encountered during [checkServerTrusted]. */
    @Volatile
    var lastVerifyError: CertificateException? = null
        private set

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        // Record BEFORE validation so untrusted/expired chains are still captured.
        this.chain = chain
        this.lastVerifyError = null
        try {
            systemTm.checkServerTrusted(chain, authType)
        } catch (e: CertificateException) {
            this.lastVerifyError = e
            if (!allowUntrusted) {
                throw e
            }
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
        systemTm.checkClientTrusted(chain, authType)

    override fun getAcceptedIssuers(): Array<X509Certificate> =
        systemTm.acceptedIssuers
}

/**
 * Shared TLS / X.509 / HTTP CONNECT helpers used by [HttpsCertRepository] and [CurlRepository].
 */
internal object TlsSupport {

    private const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000
    private const val DEFAULT_READ_TIMEOUT_MS = 10_000
    private const val EXPIRY_WARN_DAYS = 30L
    private const val MAX_CONNECT_LINE_BYTES = 16 * 1024
    private const val MAX_CONNECT_HEADER_LINES = 200

    const val SAN_TYPE_DNS = "DNS"
    const val SAN_TYPE_IP = "IP"

    private val UTC_DATE_FMT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
            .withZone(ZoneOffset.UTC)

    /**
     * Reads a single CRLF-terminated (or LF-terminated) US-ASCII line directly from [input]
     * without buffering any bytes beyond the newline.
     *
     * Returns `null` on immediate EOF (0 bytes read).
     */
    fun readCrLfLine(input: InputStream, maxBytes: Int = MAX_CONNECT_LINE_BYTES): String? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buf.size() == 0) null else String(buf.toByteArray(), Charsets.US_ASCII)
            }
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes[bytes.size - 1] == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, len, Charsets.US_ASCII)
            }
            if (buf.size() >= maxBytes) {
                throw IOException("Header line exceeds $maxBytes bytes")
            }
            buf.write(b)
        }
    }

    /**
     * Establishes an HTTP `CONNECT` tunnel through [proxy], then wraps the raw socket
     * with [sslFactory] for a transparent TLS handshake to [targetHost]:[targetPort].
     *
     * Response lines from the proxy are read with a byte-level CRLF scanner ([readCrLfLine])
     * so no post-header TLS handshake bytes are ever pre-buffered before wrapping the socket.
     *
     * @param onSocketCreated Optional hook invoked with the raw [Socket] prior to `connect()`,
     *                        and later with the wrapped [SSLSocket], allowing cancellation to close
     *                        any in-flight socket immediately.
     */
    // TODO: Proxy authentication is deferred — CONNECT does not send
    //       Proxy-Authorization headers. Add support when needed.
    suspend fun createProxiedSSLSocket(
        targetHost: String,
        targetPort: Int,
        proxy: Proxy,
        sslFactory: SSLSocketFactory,
        hostResolver: HostResolver,
        forceIpv6: Boolean = false,
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        onSocketCreated: ((Socket) -> Unit)? = null,
    ): SSLSocket = createProxiedSSLSocket(
        targetHost = targetHost,
        targetPort = targetPort,
        proxy = proxy,
        sslFactory = sslFactory,
        hostResolver = hostResolver,
        addressFamily = if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        onSocketCreated = onSocketCreated,
    )

    suspend fun resolveProxyInetAddress(
        proxyAddr: InetSocketAddress,
        hostResolver: HostResolver,
        addressFamily: DnsAddressFamily,
    ): InetAddress {
        val proxyHostIsLiteral = DnsResolutionHelper.parseLiteralAddress(proxyAddr.hostString) != null
        val activeDns = if (!proxyHostIsLiteral) hostResolver.safeActiveDnsServer() else null
        return if (
            proxyAddr.isUnresolved ||
            (activeDns != null && !proxyHostIsLiteral) ||
            (addressFamily == DnsAddressFamily.IPV6_ONLY && proxyAddr.address !is Inet6Address) ||
            (addressFamily == DnsAddressFamily.IPV4_ONLY && proxyAddr.address !is Inet4Address)
        ) {
            hostResolver.resolve(proxyAddr.hostString, addressFamily)
        } else {
            proxyAddr.address
        }
    }

    suspend fun resolveSocksProxy(
        proxy: Proxy,
        hostResolver: HostResolver,
        addressFamily: DnsAddressFamily,
    ): Proxy {
        val proxyAddr = proxy.address() as InetSocketAddress
        val resolved = resolveProxyInetAddress(proxyAddr, hostResolver, addressFamily)
        return if (resolved === proxyAddr.address && !proxyAddr.isUnresolved) {
            proxy
        } else {
            Proxy(Proxy.Type.SOCKS, InetSocketAddress(resolved, proxyAddr.port))
        }
    }

    suspend fun createProxiedSSLSocket(
        targetHost: String,
        targetPort: Int,
        proxy: Proxy,
        sslFactory: SSLSocketFactory,
        hostResolver: HostResolver,
        addressFamily: DnsAddressFamily,
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        onSocketCreated: ((Socket) -> Unit)? = null,
    ): SSLSocket {
        val safeTargetHost = HostValidator.requireValidTargetHost(targetHost)
        if (targetPort !in 1..65535) {
            throw IllegalArgumentException("Invalid CONNECT target port: $targetPort")
        }
        val unwrappedTargetHost = safeTargetHost.removePrefix("[").removeSuffix("]")

        val proxyAddr = proxy.address() as InetSocketAddress
        val resolvedProxyAddr = resolveProxyInetAddress(proxyAddr, hostResolver, addressFamily)

        val rawSocket = Socket()
        onSocketCreated?.invoke(rawSocket)
        try {
            rawSocket.connect(
                InetSocketAddress(resolvedProxyAddr, proxyAddr.port),
                connectTimeoutMs.coerceAtLeast(1),
            )
            rawSocket.soTimeout = readTimeoutMs.coerceAtLeast(1)

            val formattedTarget = if (unwrappedTargetHost.contains(":")) {
                "[$unwrappedTargetHost]"
            } else {
                unwrappedTargetHost
            }
            val connectRequest = "CONNECT $formattedTarget:$targetPort HTTP/1.1\r\n" +
                "Host: $formattedTarget:$targetPort\r\n" +
                "\r\n"
            rawSocket.getOutputStream().apply {
                write(connectRequest.toByteArray(Charsets.US_ASCII))
                flush()
            }

            val input = rawSocket.getInputStream()
            val statusLine = readCrLfLine(input)
                ?: throw IOException("Proxy closed connection before sending CONNECT response")

            if (!statusLine.contains(" 200 ")) {
                throw IOException("Proxy CONNECT failed: $statusLine")
            }

            var lineCount = 0
            while (true) {
                val line = readCrLfLine(input) ?: break
                if (line.isEmpty()) break
                lineCount++
                if (lineCount > MAX_CONNECT_HEADER_LINES) {
                    throw IOException("Proxy CONNECT response exceeded $MAX_CONNECT_HEADER_LINES header lines")
                }
            }

            val sslSocket = sslFactory.createSocket(
                rawSocket,
                unwrappedTargetHost,
                targetPort,
                /* autoClose = */ true,
            ) as SSLSocket
            onSocketCreated?.invoke(sslSocket)
            DnsResolutionHelper.applySniHostName(sslSocket, unwrappedTargetHost)
            sslSocket.soTimeout = readTimeoutMs.coerceAtLeast(1)
            sslSocket.useClientMode = true
            return sslSocket
        } catch (e: Throwable) {
            runCatching { rawSocket.close() }
            throw e
        }
    }

    /** Formats an [Instant] in UTC using `"yyyy-MM-dd HH:mm:ss"`. */
    fun formatUtc(instant: Instant): String = UTC_DATE_FMT.format(instant)

    /**
     * Parses every certificate in [chain] and returns a list ordered
     * leaf -> intermediate(s) -> root.
     */
    fun parseChain(
        host: String,
        port: Int,
        chain: Array<out X509Certificate>,
        resolvedIp: String? = null,
    ): List<CertificateInfo> {
        val now = Instant.now()
        return chain.mapIndexed { index, cert ->
            val notBeforeInstant = cert.notBefore.toInstant()
            val notAfterInstant = cert.notAfter.toInstant()
            val isExpired = now.isAfter(notAfterInstant)
            val daysLeft = ChronoUnit.DAYS.between(now, notAfterInstant)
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
                notBefore = "${formatUtc(notBeforeInstant)} UTC",
                notAfter = "${formatUtc(notAfterInstant)} UTC",
                validityStatus = status,
                daysUntilExpiry = daysLeft,
                serialNumber = cert.serialNumber.toString(16).uppercase(Locale.US),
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

    /** Parses an [X500Principal] into its component parts. */
    fun parseDn(principal: X500Principal): DistinguishedName {
        val rfc2253 = principal.getName(X500Principal.RFC2253)
        return DistinguishedName(
            cn = dnComponent(rfc2253, "CN"),
            o = dnComponent(rfc2253, "O"),
            ou = dnComponent(rfc2253, "OU"),
            c = dnComponent(rfc2253, "C"),
        )
    }

    private fun dnComponent(rfc2253: String, attr: String): String? {
        val pattern = Regex("""(?:^|,)\s*${Regex.escape(attr)}=([^,]*)""", RegexOption.IGNORE_CASE)
        return pattern.find(rfc2253)?.groupValues?.getOrNull(1)?.trim()?.ifEmpty { null }
    }

    /** Computes a colon-separated hex fingerprint of the certificate's DER encoding. */
    fun fingerprint(cert: X509Certificate, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(cert.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    /** Extracts Subject Alternative Names from the certificate extension. */
    fun parseSans(cert: X509Certificate): List<SanEntry> {
        return try {
            cert.subjectAlternativeNames?.mapNotNull { san ->
                val typeCode = (san[0] as? Int) ?: return@mapNotNull null
                val value = san[1]?.toString() ?: return@mapNotNull null
                when (typeCode) {
                    2 -> SanEntry(SAN_TYPE_DNS, value)
                    7 -> SanEntry(SAN_TYPE_IP, value)
                    else -> null
                }
            }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Returns the public key size in bits, or -1 if the type is not recognised. */
    fun keySize(cert: X509Certificate): Int = when (val key = cert.publicKey) {
        is RSAPublicKey -> key.modulus.bitLength()
        is ECPublicKey -> key.params?.order?.bitLength() ?: -1
        else -> -1
    }
}
