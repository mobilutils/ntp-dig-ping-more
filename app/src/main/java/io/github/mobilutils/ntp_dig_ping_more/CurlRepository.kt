package io.github.mobilutils.ntp_dig_ping_more

import android.os.Build
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.ConnectException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToLong

// ─────────────────────────────────────────────────────────────────────────────
// Domain models
// ─────────────────────────────────────────────────────────────────────────────

enum class CurlLineKind {
    INFO,
    REQ,
    RESP,
    BODY,
    ERROR,
    TIMING,
}

data class CurlLine(
    val kind: CurlLineKind,
    val text: String,
)

data class CurlResolveRule(
    val host: String,
    val port: Int,
    val addresses: List<String>,
) {
    /** Formats this rule as a curl `--resolve` CLI spec (`host:port:addr[,addr]...`). */
    fun toCliSpec(): String = "$host:$port:${addresses.joinToString(",")}"

    /** Returns `true` if this rule applies to [targetHost] and [targetPort]. */
    fun matches(targetHost: String, targetPort: Int): Boolean {
        if (port != targetPort) return false
        if (host == "*") return true
        return normalizeHostForMatch(host).equals(normalizeHostForMatch(targetHost), ignoreCase = true)
    }

    companion object {
        internal fun normalizeHostForMatch(raw: String): String =
            raw.trim().removePrefix("[").removeSuffix("]").trimEnd('.')

        /**
         * Parses a curl `--resolve` rule of the form `[+]host:port:addr[,addr]...`.
         *
         * Splits on the first two `:` boundaries (supporting bracketed hosts and unbracketed
         * IPv6 address literals) and validates that every address is an IPv4/IPv6 literal.
         */
        fun parse(rawSpec: String): CurlResolveRule {
            val trimmed = rawSpec.trim().removePrefix("+")
            if (trimmed.isEmpty()) {
                throw CurlBadTargetException("Empty --resolve rule")
            }

            val rawHost: String
            val restAfterHost: String
            if (trimmed.startsWith("[")) {
                val closeIdx = trimmed.indexOf(']')
                if (closeIdx <= 1 || closeIdx + 1 >= trimmed.length || trimmed[closeIdx + 1] != ':') {
                    throw CurlBadTargetException("Invalid --resolve format (expected host:port:addr): $rawSpec")
                }
                rawHost = trimmed.substring(1, closeIdx).trim()
                restAfterHost = trimmed.substring(closeIdx + 2)
            } else {
                val firstColon = trimmed.indexOf(':')
                if (firstColon <= 0) {
                    throw CurlBadTargetException("Invalid --resolve format (expected host:port:addr): $rawSpec")
                }
                rawHost = trimmed.substring(0, firstColon).trim()
                restAfterHost = trimmed.substring(firstColon + 1)
            }

            val secondColon = restAfterHost.indexOf(':')
            if (secondColon <= 0) {
                throw CurlBadTargetException("Invalid --resolve format (expected host:port:addr): $rawSpec")
            }

            val portStr = restAfterHost.substring(0, secondColon).trim()
            val addrListRaw = restAfterHost.substring(secondColon + 1).trim()

            val normalizedHost = if (rawHost == "*") {
                "*"
            } else {
                val h = rawHost.removePrefix("[").removeSuffix("]")
                HostValidator.validateTargetHost(h).getOrElse { err ->
                    throw CurlBadTargetException(err.message ?: "Invalid host in --resolve: $rawHost")
                }
            }

            val port = portStr.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: throw CurlBadTargetException("Invalid port in --resolve: $portStr")

            if (addrListRaw.isEmpty()) {
                throw CurlBadTargetException("Missing IP address in --resolve: $rawSpec")
            }

            val rawTokens = addrListRaw.split(',').map { it.trim() }
            if (rawTokens.any { it.isEmpty() }) {
                throw CurlBadTargetException("Empty IP address in --resolve: $rawSpec")
            }

            val normalizedAddrs = rawTokens.map { token ->
                if (DnsResolutionHelper.parseLiteralAddress(token) == null) {
                    throw CurlBadTargetException("Invalid IP literal in --resolve: $token")
                }
                token.removePrefix("[").removeSuffix("]")
            }

            return CurlResolveRule(
                host = normalizedHost,
                port = port,
                addresses = normalizedAddrs,
            )
        }
    }
}

data class CurlRequest(
    val host: String,
    val port: Int? = null,
    val path: String = "/",
    val https: Boolean = true,
    val verbose: Boolean = false,
    val head: Boolean = false,
    val include: Boolean = false,
    val followRedirects: Boolean = false,
    val insecure: Boolean = false,
    val timing: Boolean = false,
    val compressed: Boolean = false,
    val forceIpv6: Boolean = false,
    val strictIpv6Flag: Boolean = false,
    val forceIpv4: Boolean = false,
    val strictIpv4Flag: Boolean = false,
    val method: String? = null,
    val headers: List<Pair<String, String>> = emptyList(),
    val userAgent: String? = null,
    val maxTimeSec: Int = 30,
    val resolveRules: List<CurlResolveRule> = emptyList(),
    val dnsServer: String? = null,
) {
    internal val effectiveDnsFamily: DnsAddressFamily
        get() = when {
            forceIpv6 -> DnsAddressFamily.IPV6_ONLY
            forceIpv4 -> DnsAddressFamily.IPV4_ONLY
            else -> DnsAddressFamily.SYSTEM
        }
}

data class CurlResult(
    val lines: List<CurlLine>,
    val httpStatus: Int? = null,
    val curlExitCode: Int = 0,
    val proxyUsed: Boolean = false,
    val isIpv6: Boolean = false,
    val tlsBypassedWarning: Boolean = false,
    val durationMs: Long = 0L,
    val truncated: Boolean = false,
    val resolveOverrideIp: String? = null,
    val isForcedIpv4: Boolean = false,
    val resolvedIp: String? = null,
    val proxyTarget: String? = null,
    val proxyBypassedByResolve: Boolean = false,
    val hops: List<CurlHop> = emptyList(),
    val finalUrl: String? = null,
    val responseBody: String? = null,
    val tlsInfo: CurlTlsInfo? = null,
    val timingBreakdown: CurlTimingBreakdown? = null,
) {
    fun toPlainText(): String = lines.joinToString("\n") { it.text }
}

data class ParsedCurlTarget(
    val host: String,
    val port: Int?,
    val path: String,
    val httpsFromScheme: Boolean?,
)

sealed class ResolveTargetParseResult {
    data class Success(
        val host: String,
        val port: Int,
        val path: String,
        val addresses: List<String>,
        val httpsFromScheme: Boolean?,
    ) : ResolveTargetParseResult() {
        val rule: CurlResolveRule get() = CurlResolveRule(host = host, port = port, addresses = addresses)

        /**
         * Formats the parsed target back into a standard URL/target string without `:port:ip`,
         * omitting default ports (`443` for HTTPS, `80` for HTTP).
         */
        fun toTargetUrlString(defaultHttps: Boolean, includeScheme: Boolean = false): String {
            val effectiveHttps = httpsFromScheme ?: defaultHttps
            val schemePrefix = if (includeScheme) {
                if (effectiveHttps) "https://" else "http://"
            } else {
                ""
            }
            val isDefaultPort = (effectiveHttps && port == 443) || (!effectiveHttps && port == 80)
            val formattedHost = if (host.contains(':')) "[$host]" else host
            val hostPort = if (isDefaultPort) formattedHost else "$formattedHost:$port"
            val cleanPath = if (path == "/") "" else path
            return "$schemePrefix$hostPort$cleanPath"
        }
    }

    sealed class Error : ResolveTargetParseResult() {
        data object MissingFormat : Error()
        data class UnsupportedScheme(val scheme: String) : Error()
        data class InvalidHost(val host: String) : Error()
        data class InvalidPort(val port: String) : Error()
        data class InvalidIp(val ip: String) : Error()
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Internal exceptions
// ─────────────────────────────────────────────────────────────────────────────

private class CurlTimeoutException(val elapsedMs: Long) : IOException("Operation timed out after $elapsedMs ms")
private class CurlCertVerificationException(message: String) : IOException(message)
private class CurlTooManyRedirectsException : IOException("Maximum (10) redirects followed")
private class CurlProxyException(message: String) : IOException(message)
private class CurlBadTargetException(message: String) : IOException(message)

// ─────────────────────────────────────────────────────────────────────────────
// Repository
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Own HTTP/1.1 client built directly on [Socket] and [SSLSocket].
 *
 * Provides full visibility into wire request/response headers, DNS resolution,
 * TLS certificate details, PAC/MDM proxy routing (HTTP `CONNECT`, HTTP absolute-form,
 * and SOCKS), forced IPv6 (`AAAA`-only), redirect header-stripping, and `-m` timing budgets.
 */
open class CurlRepository(
    private val proxyResolver: ProxyResolver? = null,
    private val hostResolver: HostResolver = AndroidHostResolver(),
    private val defaultUserAgent: String = "ntp_dig_ping_more/1.0",
) {

    companion object {
        const val MAX_BODY_BYTES = 256 * 1024
        private const val MAX_COMPRESSED_WIRE_BYTES = 2 * 1024 * 1024
        private const val MAX_REDIRECTS = 10
        private const val MAX_CONNECT_TIMEOUT_MS = 10_000L
        private const val MAX_HEADER_LINE_BYTES = 32 * 1024
        private const val MAX_HEADER_COUNT = 256
        private const val DEFAULT_SOCKET_WAIT_MS = 10_000L

        private val SENSITIVE_REDIRECT_HEADERS = setOf(
            "authorization",
            "cookie",
            "proxy-authorization",
        )

        /**
         * Parses a user-entered target (e.g. `notes.phttp.com`, `https://example.com:8443/api?x=1`,
         * `[::1]:8080/health`, `127.0.0.1/status`) into host, optional port, normalized path, and
         * optional scheme override.
         */
        fun parseTarget(rawInput: String): ParsedCurlTarget {
            if (rawInput.any { HostValidator.isControlChar(it) }) {
                throw CurlBadTargetException("Target URL must not contain control characters")
            }
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) {
                throw CurlBadTargetException("Empty target URL or host")
            }

            var httpsFromScheme: Boolean? = null
            val withoutScheme = when {
                trimmed.startsWith("https://", ignoreCase = true) -> {
                    httpsFromScheme = true
                    trimmed.substring(8)
                }
                trimmed.startsWith("http://", ignoreCase = true) -> {
                    httpsFromScheme = false
                    trimmed.substring(7)
                }
                trimmed.contains("://") -> {
                    val scheme = trimmed.substringBefore("://")
                    throw CurlBadTargetException("Unsupported URL scheme: $scheme")
                }
                else -> trimmed
            }

            // Strip any URL fragment (#...) before splitting authority and path
            val noFragment = withoutScheme.substringBefore('#')
            val slashIdx = noFragment.indexOf('/')
            val queryIdx = noFragment.indexOf('?')
            val pathStart = listOf(slashIdx, queryIdx).filter { it >= 0 }.minOrNull()

            val authority: String
            val path: String
            if (pathStart != null) {
                authority = noFragment.substring(0, pathStart)
                val rawPath = noFragment.substring(pathStart)
                path = if (rawPath.startsWith("?")) "/$rawPath" else rawPath.ifEmpty { "/" }
            } else {
                authority = noFragment
                path = "/"
            }

            val cleanAuthority = authority.substringAfterLast('@').trim()
            if (cleanAuthority.isEmpty()) {
                throw CurlBadTargetException("Missing host in target: $rawInput")
            }

            val (rawParsedHost, port) = parseAuthority(cleanAuthority)
            val host = HostValidator.validateTargetHost(rawParsedHost).getOrElse { err ->
                throw CurlBadTargetException(err.message ?: "Invalid host in target: $rawParsedHost")
            }
            if (!isValidRequestTarget(path)) {
                throw CurlBadTargetException("Target URL path must not contain whitespace or control characters")
            }
            return ParsedCurlTarget(
                host = host,
                port = port,
                path = path,
                httpsFromScheme = httpsFromScheme,
            )
        }

        /**
         * Parses a Target input when the `--resolve` option is enabled, supporting:
         *  - `host:port:ip[,ip2]`
         *  - `host/path:port:ip1,ip2`
         *  - `host:port:ip1,ip2/path`
         * with optional `http://`/`https://` scheme and `#fragment`, plus IPv4/IPv6 literals.
         */
        fun parseResolveTarget(rawInput: String): ResolveTargetParseResult {
            if (rawInput.any { HostValidator.isControlChar(it) }) {
                return ResolveTargetParseResult.Error.InvalidHost(HostValidator.sanitizeForDisplay(rawInput))
            }
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) return ResolveTargetParseResult.Error.MissingFormat

            var httpsFromScheme: Boolean? = null
            val withoutScheme = when {
                trimmed.startsWith("https://", ignoreCase = true) -> {
                    httpsFromScheme = true
                    trimmed.substring(8)
                }
                trimmed.startsWith("http://", ignoreCase = true) -> {
                    httpsFromScheme = false
                    trimmed.substring(7)
                }
                trimmed.contains("://") -> {
                    val scheme = trimmed.substringBefore("://")
                    return ResolveTargetParseResult.Error.UnsupportedScheme(scheme)
                }
                else -> trimmed
            }

            val noFragment = withoutScheme.substringBefore('#').trim()
            if (noFragment.isEmpty()) return ResolveTargetParseResult.Error.MissingFormat

            val slashIdx = noFragment.indexOf('/')
            val queryIdx = noFragment.indexOf('?')
            val pathStart = listOf(slashIdx, queryIdx).filter { it >= 0 }.minOrNull()

            if (pathStart == null) {
                val authority = noFragment.substringAfterLast('@').trim()
                return parseHostPortIpSegment(
                    segment = authority,
                    path = "/",
                    httpsFromScheme = httpsFromScheme,
                )
            }

            val beforePath = noFragment.substring(0, pathStart).substringAfterLast('@').trim()
            val rawPath = noFragment.substring(pathStart)

            // 1. Try host:port:ip[,ip]/path first when authority before '/' or '?' has 2+ colons
            if (hasAtLeastTwoColonsOutsideBrackets(beforePath)) {
                val normPath = if (rawPath.startsWith("?")) "/$rawPath" else rawPath.ifEmpty { "/" }
                val res = parseHostPortIpSegment(
                    segment = beforePath,
                    path = normPath,
                    httpsFromScheme = httpsFromScheme,
                )
                if (res is ResolveTargetParseResult.Success) return res
                if (!hasAtLeastTwoColonsOutsideBrackets(rawPath)) {
                    return res
                }
            }

            // 2. Try host/path:port:ip[,ip]
            val cleanHost = beforePath.removePrefix("[").removeSuffix("]").trim()
            if (cleanHost == "*" || !HostValidator.isValidTargetHost(cleanHost)) {
                return ResolveTargetParseResult.Error.InvalidHost(beforePath)
            }

            val colonIndices = rawPath.indices.filter { rawPath[it] == ':' }
            if (colonIndices.size < 2) {
                return ResolveTargetParseResult.Error.MissingFormat
            }

            for (idx in 0 until colonIndices.size - 1) {
                val c1 = colonIndices[idx]
                val c2 = colonIndices[idx + 1]
                val pathPart = rawPath.substring(0, c1)
                val portPart = rawPath.substring(c1 + 1, c2).trim()
                val ipPart = rawPath.substring(c2 + 1).trim()
                val ips = splitAndValidateIpLiterals(ipPart)
                if (ips != null) {
                    val port = portPart.toIntOrNull()?.takeIf { it in 1..65535 }
                        ?: return ResolveTargetParseResult.Error.InvalidPort(portPart)
                    val normPath = if (pathPart.startsWith("?")) "/$pathPart" else pathPart.ifEmpty { "/" }
                    if (!isValidRequestTarget(normPath)) {
                        return ResolveTargetParseResult.Error.MissingFormat
                    }
                    return ResolveTargetParseResult.Success(
                        host = cleanHost,
                        port = port,
                        path = normPath,
                        addresses = ips,
                        httpsFromScheme = httpsFromScheme,
                    )
                }
            }

            val firstC1 = colonIndices.first()
            val firstC2 = colonIndices[1]
            val candidatePort = rawPath.substring(firstC1 + 1, firstC2).trim()
            val candidateIp = rawPath.substring(firstC2 + 1).trim()
            val parsedPort = candidatePort.toIntOrNull()?.takeIf { it in 1..65535 }
            return if (parsedPort == null) {
                ResolveTargetParseResult.Error.InvalidPort(candidatePort)
            } else {
                val badToken = candidateIp.split(',').map { it.trim() }
                    .firstOrNull { it.isEmpty() || DnsResolutionHelper.parseLiteralAddress(it) == null }
                    ?: candidateIp
                ResolveTargetParseResult.Error.InvalidIp(badToken)
            }
        }

        private fun hasAtLeastTwoColonsOutsideBrackets(s: String): Boolean {
            var depth = 0
            var colons = 0
            for (ch in s) {
                when (ch) {
                    '[' -> depth++
                    ']' -> if (depth > 0) depth--
                    ':' -> if (depth == 0) colons++
                }
            }
            return colons >= 2
        }

        private fun splitAndValidateIpLiterals(ipPart: String): List<String>? {
            if (ipPart.isEmpty()) return null
            val tokens = ipPart.split(',').map { it.trim() }
            if (tokens.any { it.isEmpty() || DnsResolutionHelper.parseLiteralAddress(it) == null }) {
                return null
            }
            return tokens.map { it.removePrefix("[").removeSuffix("]") }
        }

        private fun parseHostPortIpSegment(
            segment: String,
            path: String,
            httpsFromScheme: Boolean?,
        ): ResolveTargetParseResult {
            val cleanSegment = segment.trim().removePrefix("+")
            if (cleanSegment.isEmpty()) return ResolveTargetParseResult.Error.MissingFormat

            val rawHost: String
            val restAfterHost: String
            if (cleanSegment.startsWith("[")) {
                val closeIdx = cleanSegment.indexOf(']')
                if (closeIdx <= 1 || closeIdx + 1 >= cleanSegment.length || cleanSegment[closeIdx + 1] != ':') {
                    return ResolveTargetParseResult.Error.MissingFormat
                }
                rawHost = cleanSegment.substring(1, closeIdx).trim()
                restAfterHost = cleanSegment.substring(closeIdx + 2)
            } else {
                val firstColon = cleanSegment.indexOf(':')
                if (firstColon < 0) return ResolveTargetParseResult.Error.MissingFormat
                rawHost = cleanSegment.substring(0, firstColon).trim()
                restAfterHost = cleanSegment.substring(firstColon + 1)
            }

            val secondColon = restAfterHost.indexOf(':')
            if (secondColon < 0) {
                return ResolveTargetParseResult.Error.MissingFormat
            }

            val cleanHost = rawHost.removePrefix("[").removeSuffix("]").trim()
            if (cleanHost == "*" || !HostValidator.isValidTargetHost(cleanHost)) {
                return ResolveTargetParseResult.Error.InvalidHost(rawHost)
            }
            if (!isValidRequestTarget(path)) {
                return ResolveTargetParseResult.Error.MissingFormat
            }

            val portPart = restAfterHost.substring(0, secondColon).trim()
            val port = portPart.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: return ResolveTargetParseResult.Error.InvalidPort(portPart)

            val ipPart = restAfterHost.substring(secondColon + 1).trim()
            val ips = splitAndValidateIpLiterals(ipPart)
            if (ips == null) {
                val badToken = if (ipPart.isEmpty()) {
                    ""
                } else {
                    ipPart.split(',').map { it.trim() }
                        .firstOrNull { it.isEmpty() || DnsResolutionHelper.parseLiteralAddress(it) == null }
                        ?: ipPart
                }
                return ResolveTargetParseResult.Error.InvalidIp(badToken)
            }

            return ResolveTargetParseResult.Success(
                host = cleanHost,
                port = port,
                path = path,
                addresses = ips,
                httpsFromScheme = httpsFromScheme,
            )
        }

        /**
         * Strips `:port:ip[,ip2]` from a valid `--resolve` target input back to a standard
         * `host[:port][/path]` string, returning `null` if [rawInput] is not a valid resolve target.
         */
        fun stripResolveTarget(rawInput: String, defaultHttps: Boolean): Pair<String, Boolean?>? {
            val parsed = parseResolveTarget(rawInput) as? ResolveTargetParseResult.Success ?: return null
            return parsed.toTargetUrlString(defaultHttps = defaultHttps, includeScheme = false) to parsed.httpsFromScheme
        }

        data class ResolveRuleToTargetConversion(
            val resolveTarget: String?,
            val hasMultipleMatchingRules: Boolean,
            val hasUnconvertibleRules: Boolean,
        )

        /**
         * Converts a standard target + [resolveRules] list (e.g. from JSON/MDM presets) into
         * single-target `host[:/path]:port:ip[,ip2]` syntax when a non-wildcard rule matches
         * the target's host and effective port.
         */
        fun convertRulesToResolveTarget(
            rawTarget: String,
            https: Boolean,
            resolveRules: List<String>,
        ): ResolveRuleToTargetConversion? {
            if (resolveRules.isEmpty()) return null
            val parsedTarget = runCatching { parseTarget(rawTarget) }.getOrNull()
                ?: return ResolveRuleToTargetConversion(
                    resolveTarget = null,
                    hasMultipleMatchingRules = false,
                    hasUnconvertibleRules = true,
                )
            val effectiveHttps = parsedTarget.httpsFromScheme ?: https
            val effectivePort = parsedTarget.port ?: if (effectiveHttps) 443 else 80
            val targetHostNorm = CurlResolveRule.normalizeHostForMatch(parsedTarget.host)

            val matchingExact = mutableListOf<CurlResolveRule>()
            var hasOtherRules = false
            resolveRules.forEach { spec ->
                val rule = runCatching { CurlResolveRule.parse(spec) }.getOrNull()
                if (rule != null &&
                    rule.host != "*" &&
                    rule.port == effectivePort &&
                    CurlResolveRule.normalizeHostForMatch(rule.host).equals(targetHostNorm, ignoreCase = true)
                ) {
                    matchingExact.add(rule)
                } else {
                    hasOtherRules = true
                }
            }

            if (matchingExact.isEmpty()) {
                return ResolveRuleToTargetConversion(
                    resolveTarget = null,
                    hasMultipleMatchingRules = false,
                    hasUnconvertibleRules = true,
                )
            }

            val first = matchingExact.first()
            val formattedHost = if (parsedTarget.host.contains(':')) "[${parsedTarget.host}]" else parsedTarget.host
            val cleanPath = if (parsedTarget.path == "/") "" else parsedTarget.path
            val resolved = "$formattedHost$cleanPath:$effectivePort:${first.addresses.joinToString(",")}"
            return ResolveRuleToTargetConversion(
                resolveTarget = resolved,
                hasMultipleMatchingRules = matchingExact.size > 1,
                hasUnconvertibleRules = hasOtherRules,
            )
        }

        private fun parseAuthority(authority: String): Pair<String, Int?> {
            if (authority.startsWith("[")) {
                val closeIdx = authority.indexOf(']')
                if (closeIdx <= 1) {
                    throw CurlBadTargetException("Invalid IPv6 host syntax: $authority")
                }
                val innerHost = authority.substring(1, closeIdx)
                val remainder = authority.substring(closeIdx + 1)
                if (remainder.isEmpty()) return innerHost to null
                if (!remainder.startsWith(":")) {
                    throw CurlBadTargetException("Unexpected characters after IPv6 literal: $authority")
                }
                val portStr = remainder.substring(1)
                val port = portStr.toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: throw CurlBadTargetException("Invalid port: $portStr")
                return innerHost to port
            }

            // Check unbracketed IPv6 literal (e.g. "2001:db8::1")
            if (DnsResolutionHelper.parseLiteralAddress(authority) is Inet6Address) {
                return authority to null
            }

            val colonIdx = authority.lastIndexOf(':')
            if (colonIdx > 0 && colonIdx < authority.length - 1) {
                val potentialHost = authority.substring(0, colonIdx)
                val portStr = authority.substring(colonIdx + 1)
                val port = portStr.toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: throw CurlBadTargetException("Invalid port: $portStr")
                return potentialHost to port
            }
            if (colonIdx == authority.length - 1) {
                throw CurlBadTargetException("Empty port in target: $authority")
            }

            return authority to null
        }

        private val HTTP_TCHAR_EXTRA: Set<Char> = setOf(
            '!', '#', '$', '%', '&', '\'', '*', '+', '-', '.', '^', '_', '`', '|', '~',
        )

        /**
         * Returns `true` when [value] is a valid RFC 9110 `token` (`1*tchar`), suitable for HTTP
         * methods and header field names.
         */
        internal fun isValidHttpToken(value: String): Boolean =
            value.isNotEmpty() && value.all { ch ->
                (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || (ch in HTTP_TCHAR_EXTRA)
            }

        /**
         * Returns `true` when [value] is non-empty and free of whitespace and control characters,
         * suitable for an HTTP/1.1 `request-target` (`origin-form` or `absolute-form`).
         */
        internal fun isValidRequestTarget(value: String): Boolean =
            value.isNotEmpty() && value.none { it.isWhitespace() || HostValidator.isControlChar(it) }

        /**
         * Strips CR (`\r`), LF (`\n`), NUL, DEL (`0x7F`), and all C0/Unicode control characters
         * except horizontal tab (`\t`), then trims leading/trailing spaces and tabs.
         */
        internal fun sanitizeHeaderToken(value: String): String = buildString(value.length) {
            for (ch in value) {
                val code = ch.code
                if ((code in 0x00..0x08) || (code in 0x0A..0x1F) || code == 0x7F ||
                    (ch != '\t' && ch.category == CharCategory.CONTROL)
                ) {
                    continue
                }
                append(ch)
            }
        }.trim { it == ' ' || it == '\t' }

        internal fun stripSensitiveHeadersOnRedirect(
            headers: List<Pair<String, String>>,
            fromHost: String,
            fromPort: Int,
            fromHttps: Boolean,
            toHost: String,
            toPort: Int,
            toHttps: Boolean,
        ): List<Pair<String, String>> {
            val hostChanged = !fromHost.equals(toHost, ignoreCase = true)
            val portChanged = fromPort != toPort
            val downgraded = fromHttps && !toHttps
            if (!hostChanged && !portChanged && !downgraded) return headers
            return headers.filterNot { (name, _) ->
                name.trim().lowercase(Locale.US) in SENSITIVE_REDIRECT_HEADERS
            }
        }
    }

    open suspend fun execute(request: CurlRequest): CurlResult = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        val maxBudgetMs = request.maxTimeSec.coerceAtLeast(1) * 1000L
        val outputLines = mutableListOf<CurlLine>()

        val activeSocketRef = AtomicReference<Socket?>(null)
        val completionHandle = coroutineContext.job.invokeOnCompletion {
            runCatching { activeSocketRef.get()?.close() }
        }

        fun elapsedMs(): Long = (System.nanoTime() - startNs) / 1_000_000L
        fun elapsedSec(): Double = (System.nanoTime() - startNs) / 1_000_000_000.0
        fun remainingMs(): Long = maxBudgetMs - elapsedMs()
        fun checkDeadline() {
            if (remainingMs() <= 0L) {
                throw CurlTimeoutException(elapsedMs())
            }
        }

        var currentHost = request.host.trim().removePrefix("[").removeSuffix("]")
        var currentHttps = request.https
        var currentPort = request.port ?: defaultPort(currentHttps)
        var currentPath = request.path.ifEmpty { "/" }.let { if (it.startsWith("/")) it else "/$it" }
        var currentMethod = request.method?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() }
            ?: if (request.head) "HEAD" else "GET"
        var currentHeaders = request.headers
        var redirectCount = 0
        var proxyUsed = false
        var proxyTarget: String? = null
        var proxyBypassedByResolve = false
        val targetDnsFamily = request.effectiveDnsFamily
        var effectiveIpv6 = DnsResolutionHelper.isEffectiveIpv6(currentHost, targetDnsFamily)
        var effectiveForcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(currentHost, targetDnsFamily)
        var tlsBypassedWarning = false
        var lastRemoteIp: String? = null
        var lastTargetIp: String? = null
        var resolveOverrideIp: String? = null
        var lastHttpStatus: Int? = null
        var lastBodySize = 0L
        var lastTruncated = false
        var lastResponseBody: String? = null
        var lastHopWasHttps = false
        val recordedHops = mutableListOf<CurlHop>()
        var pendingStrippedSensitiveHeaders: List<String> = emptyList()

        var timeNamelookup = 0.0
        var timeConnect = 0.0
        var timeAppConnect = 0.0
        var timeStartTransfer = 0.0

        try {
            ensureActive()
            if (request.host.any { HostValidator.isControlChar(it) }) {
                throw CurlBadTargetException("Target host must not contain control characters")
            }
            if (currentHost.isEmpty()) {
                throw CurlBadTargetException("Empty host")
            }
            if (request.path.isNotEmpty() && !isValidRequestTarget(request.path)) {
                throw CurlBadTargetException("Request path must not contain whitespace or control characters")
            }
            if (request.method != null && request.method.any { HostValidator.isControlChar(it) }) {
                throw CurlBadTargetException("Invalid HTTP method: ${HostValidator.sanitizeForDisplay(request.method)}")
            }

            if (request.verbose && request.resolveRules.isNotEmpty()) {
                request.resolveRules.forEach { rule ->
                    outputLines.add(CurlLine(CurlLineKind.INFO, "* Added ${rule.toCliSpec()} to DNS cache"))
                }
            }

            while (true) {
                ensureActive()
                checkDeadline()

                val hopStartNs = System.nanoTime()
                var hopTlsInfo: CurlTlsInfo? = null
                lastHopWasHttps = currentHttps

                currentHost = HostValidator.validateTargetHost(currentHost).getOrElse { err ->
                    throw CurlBadTargetException(err.message ?: "Invalid target host")
                }
                if (currentPort !in 1..65535) {
                    throw CurlBadTargetException("Invalid port: $currentPort")
                }
                if (!currentPath.startsWith("/") || !isValidRequestTarget(currentPath)) {
                    throw CurlBadTargetException("Request path must not contain whitespace or control characters")
                }
                if (!isValidHttpToken(currentMethod)) {
                    throw CurlBadTargetException("Invalid HTTP method: ${HostValidator.sanitizeForDisplay(currentMethod)}")
                }

                val hopUrl = buildUrlString(currentHttps, currentHost, currentPort, currentPath)
                val matchedResolveRule = findMatchingResolveRule(request.resolveRules, currentHost, currentPort)

                // 2. Proxy resolution (evaluated per hop BEFORE target DNS; bypassed when --resolve matches)
                val proxy: Proxy? = if (matchedResolveRule != null) {
                    if (proxyResolver != null) {
                        proxyBypassedByResolve = true
                    }
                    null
                } else if (proxyResolver != null) {
                    val resolution = when (targetDnsFamily) {
                        DnsAddressFamily.IPV6_ONLY -> proxyResolver.resolveProxyStrict(hopUrl, forceIpv6Override = true)
                        DnsAddressFamily.IPV4_ONLY -> proxyResolver.resolveProxyStrict(hopUrl, addressFamilyOverride = DnsAddressFamily.IPV4_ONLY)
                        DnsAddressFamily.SYSTEM -> proxyResolver.resolveProxyStrict(hopUrl, forceIpv6Override = false)
                    }
                    when (resolution) {
                        is ProxyResolutionResult.Resolved -> resolution.proxy
                        is ProxyResolutionResult.NoProxyConfigured -> null
                        is ProxyResolutionResult.PacFetchFailed -> {
                            proxyUsed = true
                            throw CurlProxyException(resolution.reason)
                        }
                    }
                } else {
                    null
                }

                val isHttpProxy = proxy != null && proxy.type() == Proxy.Type.HTTP
                val isSocksProxy = proxy != null && proxy.type() == Proxy.Type.SOCKS
                val isProxied = isHttpProxy || isSocksProxy
                if (isProxied) {
                    proxyUsed = true
                    (proxy?.address() as? InetSocketAddress)?.let {
                        proxyTarget = "${it.hostString}:${it.port}"
                    }
                    lastTargetIp = "via-proxy"
                } else {
                    lastTargetIp = null
                }

                // 3. Resolve target addresses (--resolve cache hit > DIRECT DNS > proxied)
                val resolvedAddresses: List<InetAddress> = if (matchedResolveRule != null) {
                    val pinnedAddrs = buildPinnedAddresses(
                        rule = matchedResolveRule,
                        targetHost = currentHost,
                        strictIpv6Flag = request.strictIpv6Flag,
                        preferIpv6 = request.forceIpv6,
                        strictIpv4Flag = request.strictIpv4Flag,
                        preferIpv4 = request.forceIpv4,
                    )
                    effectiveIpv6 = pinnedAddrs.firstOrNull() is Inet6Address
                    effectiveForcedIpv4 = false
                    if (resolveOverrideIp == null) {
                        resolveOverrideIp = pinnedAddrs.firstOrNull()?.hostAddress
                            ?: matchedResolveRule.addresses.firstOrNull()
                    }
                    timeNamelookup = elapsedSec()
                    if (request.verbose) {
                        outputLines.add(
                            CurlLine(CurlLineKind.INFO, "* Hostname $currentHost was found in DNS cache")
                        )
                    }
                    pinnedAddrs
                } else if (!isProxied) {
                    effectiveIpv6 = DnsResolutionHelper.isEffectiveIpv6(currentHost, targetDnsFamily)
                    effectiveForcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(currentHost, targetDnsFamily)
                    val activeDns = hostResolver.safeActiveDnsServer()
                    val isLiteralTarget = DnsResolutionHelper.parseLiteralAddress(currentHost) != null
                    if (request.verbose && activeDns != null && !isLiteralTarget) {
                        outputLines.add(
                            CurlLine(CurlLineKind.INFO, "* DNS server: ${activeDns.formatTrace()}")
                        )
                    }
                    val addrs = try {
                        withContext(DnsTimeoutBudget(remainingMs().coerceAtLeast(1L))) {
                            hostResolver.resolveAll(currentHost, targetDnsFamily)
                        }
                    } catch (e: Throwable) {
                        if (request.verbose) {
                            outputLines.add(
                                CurlLine(
                                    CurlLineKind.INFO,
                                    "* DNS lookup failed for $currentHost (dnsFamily=$targetDnsFamily): ${e.message ?: e::class.java.simpleName}",
                                )
                            )
                        }
                        throw e
                    }
                    timeNamelookup = elapsedSec()
                    if (request.verbose) {
                        val ipv6List = addrs.filterIsInstance<Inet6Address>().mapNotNull { it.hostAddress }
                        val ipv4List = addrs.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
                        outputLines.add(CurlLine(CurlLineKind.INFO, "* Host $currentHost:$currentPort was resolved."))
                        outputLines.add(
                            CurlLine(
                                CurlLineKind.INFO,
                                "* IPv6: ${if (ipv6List.isEmpty()) "(none)" else ipv6List.joinToString(", ")}",
                            )
                        )
                        outputLines.add(
                            CurlLine(
                                CurlLineKind.INFO,
                                "* IPv4: ${if (ipv4List.isEmpty()) "(none)" else ipv4List.joinToString(", ")}",
                            )
                        )
                    }
                    addrs
                } else {
                    effectiveIpv6 = DnsResolutionHelper.isEffectiveIpv6(currentHost, targetDnsFamily)
                    effectiveForcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(currentHost, targetDnsFamily)
                    timeNamelookup = elapsedSec()
                    emptyList()
                }

                checkDeadline()

                // 4. Connect (+ HTTP CONNECT tunnel if HTTPS via HTTP proxy)
                var recorder: RecordingTrustManager? = null
                val connectedSocket: Socket = when {
                    isHttpProxy && currentHttps -> {
                        val (sslCtx, rec) = buildSslContext(request.insecure)
                        recorder = rec
                        val proxySockAddr = proxy!!.address() as InetSocketAddress
                        if (request.verbose) {
                            outputLines.add(
                                CurlLine(
                                    CurlLineKind.INFO,
                                    "* Trying proxy ${proxySockAddr.hostString}:${proxySockAddr.port}...",
                                )
                            )
                            outputLines.add(
                                CurlLine(
                                    CurlLineKind.INFO,
                                    "* Establish HTTP proxy tunnel to $currentHost:$currentPort",
                                )
                            )
                        }
                        val connectTimeout = minOf(MAX_CONNECT_TIMEOUT_MS, remainingMs()).coerceAtLeast(1L).toInt()
                        val readTimeout = remainingMs().coerceAtLeast(1L).toInt()
                        val sslSocket = try {
                            TlsSupport.createProxiedSSLSocket(
                                targetHost = currentHost,
                                targetPort = currentPort,
                                proxy = proxy,
                                sslFactory = sslCtx.socketFactory,
                                hostResolver = hostResolver,
                                addressFamily = targetDnsFamily,
                                connectTimeoutMs = connectTimeout,
                                readTimeoutMs = readTimeout,
                                onSocketCreated = { activeSocketRef.set(it) },
                            )
                        } catch (e: UnknownHostException) {
                            throw CurlProxyException("Could not resolve proxy host ${proxySockAddr.hostString}: ${e.message ?: "unknown host"}")
                        }
                        lastRemoteIp = (sslSocket.remoteSocketAddress as? InetSocketAddress)?.address?.hostAddress
                        timeConnect = elapsedSec()
                        if (request.verbose) {
                            outputLines.add(
                                CurlLine(
                                    CurlLineKind.INFO,
                                    "* Connected to ${proxySockAddr.hostString} (${lastRemoteIp ?: proxySockAddr.hostString}) port ${proxySockAddr.port}",
                                )
                            )
                        }
                        sslSocket
                    }

                    isHttpProxy && !currentHttps -> {
                        val proxyAddr = proxy!!.address() as InetSocketAddress
                        val resolvedProxyAddr = try {
                            withContext(DnsTimeoutBudget(remainingMs().coerceAtLeast(1L))) {
                                TlsSupport.resolveProxyInetAddress(proxyAddr, hostResolver, targetDnsFamily)
                            }
                        } catch (e: UnknownHostException) {
                            throw CurlProxyException("Could not resolve proxy host ${proxyAddr.hostString}: ${e.message ?: "unknown host"}")
                        }
                        val rawSocket = Socket()
                        activeSocketRef.set(rawSocket)
                        val proxyIp = resolvedProxyAddr.hostAddress ?: proxyAddr.hostString
                        if (request.verbose) {
                            outputLines.add(CurlLine(CurlLineKind.INFO, "* Trying $proxyIp:${proxyAddr.port}..."))
                        }
                        val connectTimeout = minOf(MAX_CONNECT_TIMEOUT_MS, remainingMs()).coerceAtLeast(1L).toInt()
                        rawSocket.connect(InetSocketAddress(resolvedProxyAddr, proxyAddr.port), connectTimeout)
                        rawSocket.soTimeout = remainingMs().coerceAtLeast(1L).toInt()
                        lastRemoteIp = proxyIp
                        timeConnect = elapsedSec()
                        if (request.verbose) {
                            outputLines.add(
                                CurlLine(
                                    CurlLineKind.INFO,
                                    "* Connected to ${proxyAddr.hostString} ($proxyIp) port ${proxyAddr.port}",
                                )
                            )
                        }
                        rawSocket
                    }

                    isSocksProxy -> {
                        val proxySockAddr = proxy!!.address() as InetSocketAddress
                        val effectiveSocksProxy = try {
                            withContext(DnsTimeoutBudget(remainingMs().coerceAtLeast(1L))) {
                                TlsSupport.resolveSocksProxy(proxy, hostResolver, targetDnsFamily)
                            }
                        } catch (e: UnknownHostException) {
                            throw CurlProxyException("Could not resolve proxy host ${proxySockAddr.hostString}: ${e.message ?: "unknown host"}")
                        }
                        if (request.verbose) {
                            outputLines.add(
                                CurlLine(
                                    CurlLineKind.INFO,
                                    "* Trying SOCKS proxy ${proxySockAddr.hostString}:${proxySockAddr.port}...",
                                )
                            )
                        }
                        val socksSocket = Socket(effectiveSocksProxy)
                        activeSocketRef.set(socksSocket)
                        val connectTimeout = minOf(MAX_CONNECT_TIMEOUT_MS, remainingMs()).coerceAtLeast(1L).toInt()
                        socksSocket.connect(InetSocketAddress.createUnresolved(currentHost, currentPort), connectTimeout)
                        socksSocket.soTimeout = remainingMs().coerceAtLeast(1L).toInt()
                        lastRemoteIp = (socksSocket.remoteSocketAddress as? InetSocketAddress)?.address?.hostAddress
                        timeConnect = elapsedSec()
                        if (request.verbose) {
                            outputLines.add(
                                CurlLine(
                                    CurlLineKind.INFO,
                                    "* Connected to $currentHost via SOCKS proxy ${proxySockAddr.hostString}:${proxySockAddr.port}",
                                )
                            )
                        }
                        if (currentHttps) {
                            val (sslCtx, rec) = buildSslContext(request.insecure)
                            recorder = rec
                            val sslSocket = sslCtx.socketFactory.createSocket(
                                socksSocket,
                                currentHost,
                                currentPort,
                                true,
                            ) as SSLSocket
                            activeSocketRef.set(sslSocket)
                            sslSocket
                        } else {
                            socksSocket
                        }
                    }

                    else -> {
                        val rawSocket = connectDirect(
                            host = currentHost,
                            port = currentPort,
                            addresses = resolvedAddresses,
                            verbose = request.verbose,
                            outputLines = outputLines,
                            remainingMs = { remainingMs() },
                            elapsedMs = { elapsedMs() },
                            onSocketCreated = { activeSocketRef.set(it) },
                        )
                        val remoteInet = (rawSocket.remoteSocketAddress as? InetSocketAddress)?.address
                        lastRemoteIp = remoteInet?.hostAddress
                        if (matchedResolveRule != null && remoteInet != null) {
                            effectiveIpv6 = remoteInet is Inet6Address
                            resolveOverrideIp = remoteInet.hostAddress
                        }
                        timeConnect = elapsedSec()
                        if (currentHttps) {
                            val (sslCtx, rec) = buildSslContext(request.insecure)
                            recorder = rec
                            val sslSocket = sslCtx.socketFactory.createSocket(
                                rawSocket,
                                currentHost,
                                currentPort,
                                true,
                            ) as SSLSocket
                            activeSocketRef.set(sslSocket)
                            sslSocket
                        } else {
                            rawSocket
                        }
                    }
                }

                try {
                    checkDeadline()

                    // 5. TLS handshake & verification (HTTPS only)
                    if (currentHttps && connectedSocket is SSLSocket) {
                        DnsResolutionHelper.applySniHostName(connectedSocket, currentHost)
                        configureAlpnHttp11(connectedSocket)
                        connectedSocket.soTimeout = remainingMs().coerceAtLeast(1L).toInt()
                        connectedSocket.useClientMode = true
                        if (request.verbose && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            outputLines.add(CurlLine(CurlLineKind.INFO, "* ALPN: offers http/1.1"))
                        }
                        connectedSocket.startHandshake()
                        timeAppConnect = elapsedSec()

                        val session = connectedSocket.session
                        val chain = recorder?.chain
                            ?: runCatching {
                                session.peerCertificates.filterIsInstance<X509Certificate>().toTypedArray()
                            }.getOrDefault(emptyArray())

                        if (request.verbose) {
                            outputLines.add(
                                CurlLine(
                                    CurlLineKind.INFO,
                                    "* SSL connection using ${session.protocol} / ${session.cipherSuite}",
                                )
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                val negotiated = runCatching { connectedSocket.applicationProtocol }.getOrNull()
                                if (!negotiated.isNullOrEmpty()) {
                                    outputLines.add(CurlLine(CurlLineKind.INFO, "* ALPN: server accepted $negotiated"))
                                }
                            }
                            if (chain.isNotEmpty()) {
                                appendVerboseCertLines(
                                    outputLines = outputLines,
                                    host = currentHost,
                                    port = currentPort,
                                    chain = chain,
                                    resolvedIp = lastRemoteIp,
                                )
                            }
                        }

                        val pkixError = recorder?.lastVerifyError
                        val hostnameMatches = HttpsURLConnection.getDefaultHostnameVerifier()
                            .verify(currentHost, session)

                        val verifyFailureReason: String? = when {
                            pkixError != null -> pkixError.localizedMessage ?: pkixError.message ?: "PKIX validation failed"
                            !hostnameMatches -> "SSL: no alternative certificate subject name matches target host name '$currentHost'"
                            else -> null
                        }

                        if (verifyFailureReason != null) {
                            if (!request.insecure) {
                                throw CurlCertVerificationException(verifyFailureReason)
                            }
                            tlsBypassedWarning = true
                            if (request.verbose) {
                                outputLines.add(
                                    CurlLine(
                                        CurlLineKind.INFO,
                                        "* SSL certificate verify result: $verifyFailureReason (continuing, -k)",
                                    )
                                )
                            }
                        } else if (request.verbose) {
                            outputLines.add(CurlLine(CurlLineKind.INFO, "* SSL certificate verify ok."))
                        }

                        hopTlsInfo = buildCurlTlsInfo(
                            socket = connectedSocket,
                            host = currentHost,
                            port = currentPort,
                            chain = chain,
                            resolvedIp = lastRemoteIp,
                            verificationSkipped = request.insecure && verifyFailureReason != null,
                            verified = verifyFailureReason == null,
                        )
                    }

                    checkDeadline()

                    // 6. Build and send HTTP/1.1 request
                    val requestTarget = if (isHttpProxy && !currentHttps) {
                        val hostHeader = DnsResolutionHelper.buildHostHeader(currentHost, currentPort, "http")
                        "http://$hostHeader$currentPath"
                    } else {
                        currentPath
                    }

                    val wireRequestLines = buildRequestLines(
                        method = currentMethod,
                        requestTarget = requestTarget,
                        host = currentHost,
                        port = currentPort,
                        https = currentHttps,
                        compressed = request.compressed,
                        userAgent = request.userAgent?.takeIf { it.isNotBlank() } ?: defaultUserAgent,
                        userHeaders = currentHeaders,
                    )
                    val hopRequestHeaders = parseHeaderLines(wireRequestLines.drop(1))

                    if (request.verbose) {
                        wireRequestLines.forEach { line ->
                            outputLines.add(CurlLine(CurlLineKind.REQ, "> $line"))
                        }
                        outputLines.add(CurlLine(CurlLineKind.REQ, "> "))
                    }

                    val requestPayload = buildString {
                        wireRequestLines.forEach { append(it).append("\r\n") }
                        append("\r\n")
                    }
                    connectedSocket.soTimeout = remainingMs().coerceAtLeast(1L).toInt()
                    connectedSocket.getOutputStream().apply {
                        write(requestPayload.toByteArray(Charsets.ISO_8859_1))
                        flush()
                    }

                    // 7. Parse response status line & headers (byte-level CRLF scanner)
                    val bufferedIn = BufferedInputStream(connectedSocket.getInputStream())
                    var parsedHeaders: ParsedResponseHeaders
                    while (true) {
                        checkDeadline()
                        connectedSocket.soTimeout = remainingMs().coerceAtLeast(1L).toInt()
                        parsedHeaders = readResponseHeaders(bufferedIn)
                        if (timeStartTransfer == 0.0) {
                            timeStartTransfer = elapsedSec()
                        } else {
                            timeStartTransfer = elapsedSec()
                        }
                        // Skip interim 100 Continue responses
                        if (parsedHeaders.statusCode == 100) {
                            if (request.verbose) {
                                outputLines.add(CurlLine(CurlLineKind.RESP, "< ${parsedHeaders.statusLine}"))
                                parsedHeaders.headers.forEach { (k, v) ->
                                    outputLines.add(CurlLine(CurlLineKind.RESP, "< $k: $v"))
                                }
                                outputLines.add(CurlLine(CurlLineKind.RESP, "< "))
                            }
                            continue
                        }
                        break
                    }

                    lastHttpStatus = parsedHeaders.statusCode

                    // Emit response headers (deduped under -v with -i / -I)
                    if (request.verbose) {
                        outputLines.add(CurlLine(CurlLineKind.RESP, "< ${parsedHeaders.statusLine}"))
                        parsedHeaders.headers.forEach { (k, v) ->
                            outputLines.add(CurlLine(CurlLineKind.RESP, "< $k: $v"))
                        }
                        outputLines.add(CurlLine(CurlLineKind.RESP, "< "))
                    } else if (request.include || request.head) {
                        outputLines.add(CurlLine(CurlLineKind.RESP, parsedHeaders.statusLine))
                        parsedHeaders.headers.forEach { (k, v) ->
                            outputLines.add(CurlLine(CurlLineKind.RESP, "$k: $v"))
                        }
                        if (!request.head && !currentMethod.equals("HEAD", ignoreCase = true)) {
                            outputLines.add(CurlLine(CurlLineKind.RESP, ""))
                        }
                    }

                    // 8. Redirects (-L)
                    val location = parsedHeaders.firstHeader("Location")
                    val hopReasonPhrase = parseReasonPhrase(parsedHeaders.statusLine)
                    if (request.followRedirects &&
                        parsedHeaders.statusCode in setOf(301, 302, 303, 307, 308) &&
                        !location.isNullOrBlank()
                    ) {
                        val hopDurationMs = ((System.nanoTime() - hopStartNs) / 1_000_000L).coerceAtLeast(0L)
                        recordedHops.add(
                            CurlHop(
                                hopNumber = recordedHops.size + 1,
                                method = currentMethod,
                                url = hopUrl,
                                scheme = if (currentHttps) "https" else "http",
                                host = currentHost,
                                port = currentPort,
                                path = currentPath,
                                statusCode = parsedHeaders.statusCode,
                                reasonPhrase = hopReasonPhrase,
                                durationMs = hopDurationMs,
                                remoteIp = lastRemoteIp,
                                pinnedByResolve = matchedResolveRule != null,
                                locationHeader = location,
                                strippedSensitiveHeaders = pendingStrippedSensitiveHeaders,
                                requestHeaders = hopRequestHeaders,
                                responseHeaders = parsedHeaders.headers,
                                tlsInfo = hopTlsInfo,
                            )
                        )

                        if (redirectCount >= MAX_REDIRECTS) {
                            throw CurlTooManyRedirectsException()
                        }
                        redirectCount++

                        val nextTarget = resolveRedirectTarget(hopUrl, location)
                        val nextHeaders = stripSensitiveHeadersOnRedirect(
                            headers = currentHeaders,
                            fromHost = currentHost,
                            fromPort = currentPort,
                            fromHttps = currentHttps,
                            toHost = nextTarget.host,
                            toPort = nextTarget.port ?: defaultPort(nextTarget.https),
                            toHttps = nextTarget.https,
                        )
                        val keptLower = nextHeaders.map { it.first.trim().lowercase(Locale.US) }.toSet()
                        pendingStrippedSensitiveHeaders = currentHeaders
                            .map { it.first.trim() }
                            .filter { it.isNotEmpty() && it.lowercase(Locale.US) !in keptLower }
                            .distinctBy { it.lowercase(Locale.US) }
                        currentHeaders = nextHeaders
                        if (parsedHeaders.statusCode in setOf(301, 302, 303) &&
                            !currentMethod.equals("HEAD", ignoreCase = true)
                        ) {
                            currentMethod = "GET"
                        }

                        currentHttps = nextTarget.https
                        currentHost = nextTarget.host
                        currentPort = nextTarget.port ?: defaultPort(currentHttps)
                        currentPath = nextTarget.path

                        if (request.verbose) {
                            val nextUrl = buildUrlString(currentHttps, currentHost, currentPort, currentPath)
                            outputLines.add(CurlLine(CurlLineKind.INFO, "* Issue another request to this URL: '$nextUrl'"))
                        }

                        runCatching { connectedSocket.close() }
                        activeSocketRef.set(null)
                        continue
                    }

                    // 9. Body framing & decoding
                    val hasNoBody = currentMethod.equals("HEAD", ignoreCase = true) ||
                        parsedHeaders.statusCode in 100..199 ||
                        parsedHeaders.statusCode == 204 ||
                        parsedHeaders.statusCode == 304

                    if (!hasNoBody) {
                        connectedSocket.soTimeout = remainingMs().coerceAtLeast(1L).toInt()
                        val bodyOutcome = readAndDecodeBody(
                            input = bufferedIn,
                            headers = parsedHeaders,
                            compressedRequested = request.compressed,
                            socketToCloseOnCap = connectedSocket,
                            remainingMs = { remainingMs() },
                            elapsedMs = { elapsedMs() },
                        )
                        lastBodySize = bodyOutcome.decodedByteCount
                        lastTruncated = bodyOutcome.truncated

                        if (!request.head) {
                            when {
                                bodyOutcome.isBinary -> {
                                    val suffix = if (bodyOutcome.truncated) "+" else ""
                                    outputLines.add(
                                        CurlLine(
                                            CurlLineKind.INFO,
                                            "(binary output suppressed, ${bodyOutcome.decodedByteCount}$suffix bytes)",
                                        )
                                    )
                                }
                                bodyOutcome.decodedBytes.isNotEmpty() -> {
                                    val text = decodeBodyText(
                                        bytes = bodyOutcome.decodedBytes,
                                        contentType = parsedHeaders.firstHeader("Content-Type"),
                                    )
                                    lastResponseBody = text
                                    text.split("\n").forEach { rawLine ->
                                        outputLines.add(CurlLine(CurlLineKind.BODY, rawLine.removeSuffix("\r")))
                                    }
                                }
                            }
                        }
                    }

                    val finalHopDurationMs = ((System.nanoTime() - hopStartNs) / 1_000_000L).coerceAtLeast(0L)
                    recordedHops.add(
                        CurlHop(
                            hopNumber = recordedHops.size + 1,
                            method = currentMethod,
                            url = hopUrl,
                            scheme = if (currentHttps) "https" else "http",
                            host = currentHost,
                            port = currentPort,
                            path = currentPath,
                            statusCode = parsedHeaders.statusCode,
                            reasonPhrase = hopReasonPhrase,
                            durationMs = finalHopDurationMs,
                            remoteIp = lastRemoteIp,
                            pinnedByResolve = matchedResolveRule != null,
                            locationHeader = location,
                            strippedSensitiveHeaders = pendingStrippedSensitiveHeaders,
                            requestHeaders = hopRequestHeaders,
                            responseHeaders = parsedHeaders.headers,
                            tlsInfo = hopTlsInfo,
                        )
                    )

                    break
                } finally {
                    runCatching { connectedSocket.close() }
                    activeSocketRef.compareAndSet(connectedSocket, null)
                }
            }

            val totalSec = elapsedSec()
            val effectiveUrl = buildUrlString(currentHttps, currentHost, currentPort, currentPath)
            if (request.timing) {
                appendTimingLines(
                    outputLines = outputLines,
                    timeNamelookup = timeNamelookup,
                    timeConnect = timeConnect,
                    timeAppConnect = timeAppConnect,
                    timeStartTransfer = timeStartTransfer,
                    timeTotal = totalSec,
                    httpCode = lastHttpStatus ?: 0,
                    remoteIp = lastRemoteIp.orEmpty(),
                    sizeDownload = lastBodySize,
                    numRedirects = redirectCount,
                    urlEffective = effectiveUrl,
                )
            }

            val totalDurationMs = elapsedMs().coerceAtLeast(0L)
            val timingBreakdown = computeTimingBreakdown(
                timeNamelookupSec = timeNamelookup,
                timeConnectSec = timeConnect,
                timeAppConnectSec = timeAppConnect,
                timeStartTransferSec = timeStartTransfer,
                timeTotalSec = totalSec,
                finalHopWasHttps = lastHopWasHttps,
            )
            AppLogger.i(
                LogCategory.CURL,
                "Curl $currentMethod ${if (currentHttps) "https" else "http"}://$currentHost:$currentPort$currentPath -> HTTP ${lastHttpStatus ?: "-"} (${totalDurationMs}ms, proxy=$proxyUsed, ipv6=$effectiveIpv6)",
            )
            CurlResult(
                lines = outputLines,
                httpStatus = lastHttpStatus,
                curlExitCode = 0,
                proxyUsed = proxyUsed,
                isIpv6 = effectiveIpv6,
                tlsBypassedWarning = tlsBypassedWarning,
                durationMs = totalDurationMs,
                truncated = lastTruncated,
                resolveOverrideIp = resolveOverrideIp,
                isForcedIpv4 = effectiveForcedIpv4,
                resolvedIp = resolveOverrideIp ?: lastTargetIp ?: lastRemoteIp,
                proxyTarget = proxyTarget,
                proxyBypassedByResolve = proxyBypassedByResolve,
                hops = recordedHops.toList(),
                finalUrl = effectiveUrl,
                responseBody = lastResponseBody,
                tlsInfo = recordedHops.lastOrNull { it.tlsInfo != null }?.tlsInfo,
                timingBreakdown = timingBreakdown,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ensureActive()
            val (exitCode, errorText) = mapError(e, currentHost, currentPort, elapsedMs())
            AppLogger.e(
                LogCategory.CURL,
                "Curl $currentMethod $currentHost:$currentPort failed (exit=$exitCode): $errorText",
                throwable = e,
            )
            outputLines.add(CurlLine(CurlLineKind.ERROR, errorText))
            CurlResult(
                lines = outputLines,
                httpStatus = lastHttpStatus,
                curlExitCode = exitCode,
                proxyUsed = proxyUsed,
                isIpv6 = effectiveIpv6,
                tlsBypassedWarning = tlsBypassedWarning,
                durationMs = elapsedMs().coerceAtLeast(0L),
                truncated = lastTruncated,
                resolveOverrideIp = resolveOverrideIp,
                isForcedIpv4 = effectiveForcedIpv4,
                resolvedIp = resolveOverrideIp ?: lastTargetIp ?: lastRemoteIp,
                proxyTarget = proxyTarget,
                proxyBypassedByResolve = proxyBypassedByResolve,
                hops = recordedHops.toList(),
                finalUrl = recordedHops.lastOrNull()?.url,
                responseBody = lastResponseBody,
                tlsInfo = recordedHops.lastOrNull { it.tlsInfo != null }?.tlsInfo,
            )
        } finally {
            completionHandle.dispose()
            runCatching { activeSocketRef.getAndSet(null)?.close() }
        }
    }

    // ── --resolve helpers ────────────────────────────────────────────────────

    private fun findMatchingResolveRule(
        rules: List<CurlResolveRule>,
        host: String,
        port: Int,
    ): CurlResolveRule? {
        if (rules.isEmpty()) return null
        val normHost = CurlResolveRule.normalizeHostForMatch(host)
        return rules.lastOrNull {
            it.port == port && it.host != "*" &&
                CurlResolveRule.normalizeHostForMatch(it.host).equals(normHost, ignoreCase = true)
        } ?: rules.lastOrNull { it.port == port && it.host == "*" }
    }

    private fun buildPinnedAddresses(
        rule: CurlResolveRule,
        targetHost: String,
        strictIpv6Flag: Boolean,
        preferIpv6: Boolean,
        strictIpv4Flag: Boolean = false,
        preferIpv4: Boolean = false,
    ): List<InetAddress> {
        val parsed = rule.addresses.map { addrStr ->
            val literal = DnsResolutionHelper.parseLiteralAddress(addrStr)
                ?: throw CurlBadTargetException("Invalid IP literal in --resolve: $addrStr")
            runCatching {
                if (literal is Inet6Address && literal.scopeId != 0) {
                    Inet6Address.getByAddress(targetHost, literal.address, literal.scopeId)
                } else {
                    InetAddress.getByAddress(targetHost, literal.address)
                }
            }.getOrElse { literal }
        }
        return when {
            strictIpv6Flag -> {
                val v6 = parsed.filterIsInstance<Inet6Address>()
                if (v6.isEmpty()) {
                    throw UnknownHostException("No IPv6 address in --resolve for $targetHost")
                }
                v6
            }
            strictIpv4Flag -> {
                val v4 = parsed.filterIsInstance<Inet4Address>()
                if (v4.isEmpty()) {
                    throw UnknownHostException("No IPv4 address in --resolve for $targetHost")
                }
                v4
            }
            preferIpv6 -> {
                val v6 = parsed.filterIsInstance<Inet6Address>()
                val v4 = parsed.filter { it !is Inet6Address }
                v6 + v4
            }
            preferIpv4 -> {
                val v4 = parsed.filterIsInstance<Inet4Address>()
                val v6 = parsed.filterIsInstance<Inet6Address>()
                v4 + v6
            }
            else -> parsed
        }
    }

    // ── Connection & TLS helpers ──────────────────────────────────────────────

    private suspend fun connectDirect(
        host: String,
        port: Int,
        addresses: List<InetAddress>,
        verbose: Boolean,
        outputLines: MutableList<CurlLine>,
        remainingMs: () -> Long,
        elapsedMs: () -> Long,
        onSocketCreated: (Socket) -> Unit,
    ): Socket {
        var lastError: Throwable? = null
        for (addr in addresses) {
            coroutineContext.ensureActive()
            val rem = remainingMs()
            if (rem <= 0L) throw CurlTimeoutException(elapsedMs())

            val ipLabel = addr.hostAddress ?: host
            if (verbose) {
                outputLines.add(CurlLine(CurlLineKind.INFO, "* Trying $ipLabel:$port..."))
            }
            val sock = Socket()
            onSocketCreated(sock)
            try {
                val connectTimeout = minOf(MAX_CONNECT_TIMEOUT_MS, rem).coerceAtLeast(1L).toInt()
                sock.connect(InetSocketAddress(addr, port), connectTimeout)
                sock.soTimeout = remainingMs().coerceAtLeast(1L).toInt()
                if (verbose) {
                    outputLines.add(CurlLine(CurlLineKind.INFO, "* Connected to $host ($ipLabel) port $port"))
                }
                return sock
            } catch (e: Throwable) {
                runCatching { sock.close() }
                lastError = e
                if (remainingMs() <= 0L) {
                    throw CurlTimeoutException(elapsedMs())
                }
            }
        }
        throw lastError ?: ConnectException("Failed to connect to $host port $port")
    }

    private fun buildSslContext(insecure: Boolean): Pair<SSLContext, RecordingTrustManager> {
        val systemTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        systemTmf.init(null as KeyStore?)
        val systemTm = systemTmf.trustManagers
            .filterIsInstance<X509TrustManager>()
            .firstOrNull()
            ?: throw SSLException("No system X509TrustManager found")
        val recorder = RecordingTrustManager(systemTm, allowUntrusted = insecure)
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf(recorder), null)
        return sslContext to recorder
    }

    private fun configureAlpnHttp11(socket: SSLSocket) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val params = socket.sslParameters
                params.applicationProtocols = arrayOf("http/1.1")
                socket.sslParameters = params
            }
        }
    }

    private fun buildCurlTlsInfo(
        socket: SSLSocket,
        host: String,
        port: Int,
        chain: Array<out X509Certificate>,
        resolvedIp: String?,
        verificationSkipped: Boolean,
        verified: Boolean,
    ): CurlTlsInfo {
        val session = socket.session
        val alpn = extractAlpnProtocol(socket)
        val leafCert = chain.firstOrNull()
        val parsedLeaf = if (chain.isNotEmpty()) {
            TlsSupport.parseChain(host, port, chain, resolvedIp).firstOrNull()
        } else {
            null
        }
        return CurlTlsInfo(
            protocol = session.protocol.orEmpty(),
            cipherSuite = session.cipherSuite.orEmpty(),
            alpnProtocol = alpn,
            subjectDn = leafCert?.subjectX500Principal?.name,
            issuerDn = leafCert?.issuerX500Principal?.name,
            subjectAltNames = parsedLeaf?.subjectAltNames?.map { "${it.type}:${it.value}" }.orEmpty(),
            notBeforeIso = leafCert?.notBefore?.toInstant()?.toString(),
            notAfterIso = leafCert?.notAfter?.toInstant()?.toString(),
            daysUntilExpiry = parsedLeaf?.daysUntilExpiry,
            verificationSkipped = verificationSkipped,
            verified = verified,
        )
    }

    private fun extractAlpnProtocol(socket: SSLSocket): String? {
        val raw = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                runCatching { socket.applicationProtocol }.getOrNull()
            Build.VERSION.SDK_INT == 0 ->
                runCatching {
                    SSLSocket::class.java.getMethod("getApplicationProtocol").invoke(socket) as? String
                }.getOrNull()
            else -> null
        }
        return raw?.takeIf { it.isNotEmpty() }
    }

    private fun parseHeaderLines(lines: List<String>): List<Pair<String, String>> =
        lines.mapNotNull { line ->
            val colonIdx = line.indexOf(':')
            if (colonIdx > 0) {
                line.substring(0, colonIdx).trim() to line.substring(colonIdx + 1).trim()
            } else {
                null
            }
        }

    private fun parseReasonPhrase(statusLine: String): String {
        val match = Regex("""^HTTP/\S+\s+\d{3}(?:\s+(.*))?$""").find(statusLine.trim())
        return match?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    private fun computeTimingBreakdown(
        timeNamelookupSec: Double,
        timeConnectSec: Double,
        timeAppConnectSec: Double,
        timeStartTransferSec: Double,
        timeTotalSec: Double,
        finalHopWasHttps: Boolean,
    ): CurlTimingBreakdown {
        val nlMs = (timeNamelookupSec * 1000.0).roundToLong().coerceAtLeast(0L)
        val connMs = (timeConnectSec * 1000.0).roundToLong().coerceAtLeast(nlMs)
        val hasTls = finalHopWasHttps && timeAppConnectSec > 0.0
        val appConnMs = if (hasTls) {
            (timeAppConnectSec * 1000.0).roundToLong().coerceAtLeast(connMs)
        } else {
            connMs
        }
        val startTransferMs = (timeStartTransferSec * 1000.0).roundToLong().coerceAtLeast(appConnMs)
        val totalMs = maxOf((timeTotalSec * 1000.0).roundToLong(), startTransferMs)
        return CurlTimingBreakdown(
            nameLookupMs = nlMs,
            connectDeltaMs = (connMs - nlMs).coerceAtLeast(0L),
            tlsDeltaMs = if (hasTls) (appConnMs - connMs).coerceAtLeast(0L) else 0L,
            waitDeltaMs = (startTransferMs - maxOf(appConnMs, connMs)).coerceAtLeast(0L),
            transferDeltaMs = (totalMs - startTransferMs).coerceAtLeast(0L),
            totalMs = totalMs,
        )
    }

    private fun appendVerboseCertLines(
        outputLines: MutableList<CurlLine>,
        host: String,
        port: Int,
        chain: Array<out X509Certificate>,
        resolvedIp: String?,
    ) {
        val parsed = TlsSupport.parseChain(host, port, chain, resolvedIp).firstOrNull() ?: return
        val cert = chain.first()
        outputLines.add(CurlLine(CurlLineKind.INFO, "* Server certificate:"))
        outputLines.add(CurlLine(CurlLineKind.INFO, "*  subject: ${cert.subjectX500Principal.name}"))
        outputLines.add(CurlLine(CurlLineKind.INFO, "*  start date: ${parsed.notBefore}"))
        outputLines.add(CurlLine(CurlLineKind.INFO, "*  expire date: ${parsed.notAfter}"))
        if (parsed.subjectAltNames.isNotEmpty()) {
            val sanStr = parsed.subjectAltNames.take(6).joinToString(", ") { "${it.type}:${it.value}" } +
                if (parsed.subjectAltNames.size > 6) ", ..." else ""
            outputLines.add(CurlLine(CurlLineKind.INFO, "*  subjectAltName: $sanStr"))
        }
        outputLines.add(CurlLine(CurlLineKind.INFO, "*  issuer: ${cert.issuerX500Principal.name}"))
    }

    // ── Request builder ───────────────────────────────────────────────────────

    internal fun buildRequestLines(
        method: String,
        requestTarget: String,
        host: String,
        port: Int,
        https: Boolean,
        compressed: Boolean,
        userAgent: String,
        userHeaders: List<Pair<String, String>>,
    ): List<String> {
        if (!isValidHttpToken(method)) {
            throw CurlBadTargetException("Invalid HTTP method: ${HostValidator.sanitizeForDisplay(method)}")
        }
        if (!isValidRequestTarget(requestTarget)) {
            throw CurlBadTargetException("Invalid HTTP request-target: contains whitespace or control characters")
        }
        val validHost = HostValidator.validateTargetHost(host).getOrElse { err ->
            throw CurlBadTargetException(err.message ?: "Invalid HTTP host")
        }

        val sanitizedUserHeaders = userHeaders.mapNotNull { (rawName, rawValue) ->
            if (rawName.any { HostValidator.isControlChar(it) }) {
                throw CurlBadTargetException("Invalid HTTP header name: ${HostValidator.sanitizeForDisplay(rawName)}")
            }
            val name = rawName.trim { it == ' ' || it == '\t' }
            if (name.isEmpty()) {
                null
            } else {
                if (!isValidHttpToken(name)) {
                    throw CurlBadTargetException("Invalid HTTP header name: ${HostValidator.sanitizeForDisplay(name)}")
                }
                name to sanitizeHeaderToken(rawValue)
            }
        }
        val userHeaderNamesLower = sanitizedUserHeaders.map { it.first.lowercase(Locale.US) }.toSet()
        val sanitizedUserAgent = sanitizeHeaderToken(userAgent)
            .ifEmpty { sanitizeHeaderToken(defaultUserAgent) }
            .ifEmpty { "ntp_dig_ping_more/1.0" }

        val lines = mutableListOf<String>()
        lines.add("$method $requestTarget HTTP/1.1")

        val defaultHeaders = buildList {
            add("Host" to DnsResolutionHelper.buildHostHeader(validHost, port, if (https) "https" else "http"))
            add("User-Agent" to sanitizedUserAgent)
            add("Accept" to "*/*")
            if (compressed) {
                add("Accept-Encoding" to "gzip, deflate")
            }
            add("Connection" to "close")
        }

        defaultHeaders.forEach { (name, value) ->
            if (name.lowercase(Locale.US) !in userHeaderNamesLower) {
                lines.add("$name: $value")
            }
        }
        sanitizedUserHeaders.forEach { (name, value) ->
            lines.add("$name: $value")
        }
        return lines
    }

    // ── Response parser ───────────────────────────────────────────────────────

    private data class ParsedResponseHeaders(
        val statusLine: String,
        val statusCode: Int,
        val headers: List<Pair<String, String>>,
    ) {
        fun firstHeader(name: String): String? =
            headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
    }

    private fun readResponseHeaders(input: InputStream): ParsedResponseHeaders {
        val statusLine = TlsSupport.readCrLfLine(input, MAX_HEADER_LINE_BYTES)
            ?: throw EOFException("Server closed connection without sending HTTP response")
        val statusCode = parseStatusCode(statusLine)

        val headers = mutableListOf<Pair<String, String>>()
        while (true) {
            val line = TlsSupport.readCrLfLine(input, MAX_HEADER_LINE_BYTES) ?: break
            if (line.isEmpty()) break
            if (headers.size >= MAX_HEADER_COUNT) {
                throw IOException("Response exceeded $MAX_HEADER_COUNT headers")
            }
            val colonIdx = line.indexOf(':')
            if (colonIdx > 0) {
                val name = line.substring(0, colonIdx).trim()
                val value = line.substring(colonIdx + 1).trim()
                headers.add(name to value)
            }
        }
        return ParsedResponseHeaders(statusLine, statusCode, headers)
    }

    private fun parseStatusCode(statusLine: String): Int {
        val match = Regex("""^HTTP/\S+\s+(\d{3})(?:\s|$)""").find(statusLine.trim())
            ?: throw IOException("Malformed HTTP status line: $statusLine")
        return match.groupValues[1].toInt()
    }

    // ── Body framing & decoding ───────────────────────────────────────────────

    private data class BodyOutcome(
        val decodedBytes: ByteArray,
        val decodedByteCount: Long,
        val truncated: Boolean,
        val isBinary: Boolean,
    )

    private fun readAndDecodeBody(
        input: InputStream,
        headers: ParsedResponseHeaders,
        compressedRequested: Boolean,
        socketToCloseOnCap: Socket,
        remainingMs: () -> Long,
        elapsedMs: () -> Long,
    ): BodyOutcome {
        val transferEncoding = headers.firstHeader("Transfer-Encoding")
        val isChunked = transferEncoding?.split(',')?.any {
            it.trim().equals("chunked", ignoreCase = true)
        } == true
        val contentLength = if (!isChunked) {
            headers.firstHeader("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it >= 0L }
        } else {
            null
        }

        val contentEncoding = headers.firstHeader("Content-Encoding")?.trim()?.lowercase(Locale.US)
        val shouldDecompress = compressedRequested && (contentEncoding == "gzip" || contentEncoding == "x-gzip" || contentEncoding == "deflate")
        val wireLimit = if (shouldDecompress) MAX_COMPRESSED_WIRE_BYTES else MAX_BODY_BYTES

        val wireStream: InputStream = when {
            isChunked -> ChunkedBodyInputStream(input)
            contentLength != null -> BoundedLengthInputStream(input, contentLength)
            else -> input
        }

        val limitedWireStream = CappedInputStream(wireStream, wireLimit)
        var customInflater: Inflater? = null
        val decodedStream: InputStream = if (shouldDecompress) {
            when (contentEncoding) {
                "gzip", "x-gzip" -> GZIPInputStream(limitedWireStream)
                "deflate" -> createDeflateStream(limitedWireStream).also { customInflater = it.second }.first
                else -> limitedWireStream
            }
        } else {
            limitedWireStream
        }

        val contentType = headers.firstHeader("Content-Type")
        val binaryContentType = isBinaryContentType(contentType)

        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var totalDecoded = 0L
        var truncated = false
        var detectedBinary = binaryContentType

        try {
            while (true) {
                if (remainingMs() <= 0L) {
                    throw CurlTimeoutException(elapsedMs())
                }
                val n = decodedStream.read(buf)
                if (n == -1) {
                    if (limitedWireStream.hitCap) {
                        truncated = true
                        runCatching { socketToCloseOnCap.close() }
                    }
                    break
                }
                if (n == 0) continue

                // Binary check on initial bytes
                if (!detectedBinary && totalDecoded < 8192L) {
                    for (i in 0 until n) {
                        if (buf[i] == 0.toByte()) {
                            detectedBinary = true
                            break
                        }
                    }
                }

                if (detectedBinary) {
                    totalDecoded += n
                    // Close early for binary responses once detected
                    runCatching { socketToCloseOnCap.close() }
                    break
                }

                val spaceLeft = MAX_BODY_BYTES - out.size()
                if (n > spaceLeft) {
                    if (spaceLeft > 0) {
                        out.write(buf, 0, spaceLeft)
                        totalDecoded += spaceLeft
                    }
                    truncated = true
                    runCatching { socketToCloseOnCap.close() }
                    break
                } else {
                    out.write(buf, 0, n)
                    totalDecoded += n
                }
            }

            return BodyOutcome(
                decodedBytes = if (detectedBinary) ByteArray(0) else out.toByteArray(),
                decodedByteCount = totalDecoded,
                truncated = truncated,
                isBinary = detectedBinary,
            )
        } finally {
            if (decodedStream !== limitedWireStream) {
                runCatching { decodedStream.close() }
            }
            runCatching { customInflater?.end() }
        }
    }

    private fun createDeflateStream(raw: InputStream): Pair<InputStream, Inflater> {
        val pb = PushbackInputStream(raw, 2)
        val header = ByteArray(2)
        val read = pb.read(header)
        if (read > 0) {
            pb.unread(header, 0, read)
        }
        val isZlib = if (read == 2) {
            val b0 = header[0].toInt() and 0xFF
            val b1 = header[1].toInt() and 0xFF
            (b0 and 0x0F) == 8 && ((b0 shl 8) or b1) % 31 == 0
        } else {
            false
        }
        val inflater = Inflater(!isZlib)
        return InflaterInputStream(pb, inflater) to inflater
    }

    private fun isBinaryContentType(contentType: String?): Boolean {
        if (contentType.isNullOrBlank()) return false
        val mime = contentType.substringBefore(';').trim().lowercase(Locale.US)
        return mime.startsWith("image/") ||
            mime.startsWith("audio/") ||
            mime.startsWith("video/") ||
            mime.startsWith("font/") ||
            mime == "application/octet-stream" ||
            mime == "application/pdf" ||
            mime == "application/zip" ||
            mime == "application/gzip"
    }

    private fun decodeBodyText(bytes: ByteArray, contentType: String?): String {
        val charset = extractCharset(contentType) ?: Charsets.UTF_8
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        return decoder.decode(ByteBuffer.wrap(bytes)).toString()
    }

    private fun extractCharset(contentType: String?): Charset? {
        if (contentType.isNullOrBlank()) return null
        val match = Regex("""charset\s*=\s*["']?([A-Za-z0-9._-]+)["']?""", RegexOption.IGNORE_CASE)
            .find(contentType) ?: return null
        val name = match.groupValues[1]
        return runCatching {
            if (Charset.isSupported(name)) Charset.forName(name) else null
        }.getOrNull()
    }

    // ── Redirect helpers ──────────────────────────────────────────────────────

    private data class RedirectTarget(
        val https: Boolean,
        val host: String,
        val port: Int?,
        val path: String,
    )

    private fun resolveRedirectTarget(currentUrl: String, location: String): RedirectTarget {
        val cleanLoc = location.trim { it == ' ' || it == '\t' }
        if (cleanLoc.isEmpty() || cleanLoc.any { it.isWhitespace() || HostValidator.isControlChar(it) }) {
            throw CurlBadTargetException("Invalid redirect Location: contains whitespace or control characters")
        }
        val resolved = runCatching {
            URI(currentUrl).resolve(cleanLoc).toURL()
        }.getOrElse {
            URL(URL(currentUrl), cleanLoc)
        }
        val scheme = resolved.protocol.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            throw CurlBadTargetException("Unsupported redirect scheme: $scheme")
        }
        val https = scheme == "https"
        val rawHost = HostValidator.validateTargetHost(
            resolved.host.removePrefix("[").removeSuffix("]")
        ).getOrElse { err ->
            throw CurlBadTargetException(err.message ?: "Invalid redirect target host")
        }
        val port = resolved.port.takeIf { it in 1..65535 }
        if (resolved.port != -1 && port == null) {
            throw CurlBadTargetException("Invalid redirect port: ${resolved.port}")
        }
        val file = resolved.file.ifEmpty { "/" }.let { if (it.startsWith("/")) it else "/$it" }
        if (!isValidRequestTarget(file)) {
            throw CurlBadTargetException("Invalid redirect target path: contains whitespace or control characters")
        }
        return RedirectTarget(https = https, host = rawHost, port = port, path = file)
    }

    private fun defaultPort(https: Boolean): Int = if (https) 443 else 80

    private fun buildUrlString(https: Boolean, host: String, port: Int, path: String): String {
        val scheme = if (https) "https" else "http"
        val hostPart = DnsResolutionHelper.buildHostHeader(host, port, scheme)
        val normPath = if (path.startsWith("/")) path else "/$path"
        return "$scheme://$hostPart$normPath"
    }

    // ── Timing & Error mapping ────────────────────────────────────────────────

    private fun appendTimingLines(
        outputLines: MutableList<CurlLine>,
        timeNamelookup: Double,
        timeConnect: Double,
        timeAppConnect: Double,
        timeStartTransfer: Double,
        timeTotal: Double,
        httpCode: Int,
        remoteIp: String,
        sizeDownload: Long,
        numRedirects: Int,
        urlEffective: String,
    ) {
        outputLines.add(CurlLine(CurlLineKind.TIMING, String.format(Locale.US, "time_namelookup:    %.6fs", timeNamelookup)))
        outputLines.add(CurlLine(CurlLineKind.TIMING, String.format(Locale.US, "time_connect:       %.6fs", timeConnect)))
        outputLines.add(CurlLine(CurlLineKind.TIMING, String.format(Locale.US, "time_appconnect:    %.6fs", timeAppConnect)))
        outputLines.add(CurlLine(CurlLineKind.TIMING, String.format(Locale.US, "time_starttransfer: %.6fs", timeStartTransfer)))
        outputLines.add(CurlLine(CurlLineKind.TIMING, String.format(Locale.US, "time_total:         %.6fs", timeTotal)))
        outputLines.add(CurlLine(CurlLineKind.TIMING, "http_code:          $httpCode"))
        outputLines.add(CurlLine(CurlLineKind.TIMING, "remote_ip:          $remoteIp"))
        outputLines.add(CurlLine(CurlLineKind.TIMING, "size_download:      $sizeDownload"))
        outputLines.add(CurlLine(CurlLineKind.TIMING, "num_redirects:      $numRedirects"))
        outputLines.add(CurlLine(CurlLineKind.TIMING, "url_effective:      $urlEffective"))
    }

    private fun mapError(
        error: Throwable,
        host: String,
        port: Int,
        elapsedMs: Long,
    ): Pair<Int, String> = when (error) {
        is NoIpv6NetworkException ->
            6 to (error.message ?: "Device has no routable IPv6 address")
        is NoIpv4NetworkException ->
            6 to (error.message ?: "Device has no routable IPv4 address")
        is NoAaaaRecordException ->
            6 to "curl: (6) ${error.message ?: "No AAAA record found for \"$host\""}"
        is NoARecordException ->
            6 to "curl: (6) ${error.message ?: "No A record found for \"$host\""}"
        is CustomDnsResolutionException ->
            6 to "curl: (6) ${error.message ?: "Could not resolve host: $host"}"
        is UnknownHostException -> {
            val detail = error.message?.takeIf { it.isNotBlank() && !it.equals(host, ignoreCase = true) }
            val msg = if (detail != null) {
                "curl: (6) Could not resolve host: $host ($detail)"
            } else {
                "curl: (6) Could not resolve host: $host"
            }
            6 to msg
        }
        is CurlTimeoutException, is SocketTimeoutException ->
            28 to "curl: (28) Operation timed out after $elapsedMs ms"
        is CurlCertVerificationException ->
            60 to "curl: (60) SSL certificate problem: ${error.message}"
        is SSLHandshakeException, is SSLException ->
            35 to "curl: (35) SSL connect error: ${error.localizedMessage ?: error.message ?: "TLS handshake failed"}"
        is CurlTooManyRedirectsException ->
            47 to "curl: (47) Maximum (10) redirects followed"
        is CurlProxyException ->
            5 to "Proxy error: ${error.message}"
        is ConnectException ->
            7 to "curl: (7) Failed to connect to $host port $port"
        is CurlBadTargetException, is HostValidationException ->
            3 to "curl: (3) ${error.message}"
        else ->
            56 to "curl: (56) ${error.localizedMessage ?: error.message ?: "Transfer failed"}"
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Streaming body framing helpers
// ─────────────────────────────────────────────────────────────────────────────

private class BoundedLengthInputStream(
    private val delegate: InputStream,
    private var remaining: Long,
) : InputStream() {
    override fun read(): Int {
        if (remaining <= 0L) return -1
        val b = delegate.read()
        if (b != -1) remaining--
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (remaining <= 0L) return -1
        val toRead = minOf(len.toLong(), remaining).toInt()
        val n = delegate.read(b, off, toRead)
        if (n > 0) remaining -= n
        return n
    }
}

private class CappedInputStream(
    private val delegate: InputStream,
    private val maxBytes: Int,
) : InputStream() {
    var bytesRead: Int = 0
        private set
    var hitCap: Boolean = false
        private set

    override fun read(): Int {
        if (bytesRead >= maxBytes) {
            val extra = delegate.read()
            if (extra != -1) hitCap = true
            return -1
        }
        val b = delegate.read()
        if (b != -1) bytesRead++
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (bytesRead >= maxBytes) {
            val probe = ByteArray(1)
            if (delegate.read(probe) > 0) hitCap = true
            return -1
        }
        val allowed = minOf(len, maxBytes - bytesRead)
        val n = delegate.read(b, off, allowed)
        if (n > 0) bytesRead += n
        return n
    }
}

private class ChunkedBodyInputStream(
    private val delegate: InputStream,
) : InputStream() {
    private var chunkRemaining: Int = 0
    private var eof: Boolean = false
    private var needFirstChunk: Boolean = true

    override fun read(): Int {
        val single = ByteArray(1)
        val n = read(single, 0, 1)
        return if (n == -1) -1 else (single[0].toInt() and 0xFF)
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (eof) return -1
        if (len == 0) return 0

        if (chunkRemaining == 0) {
            if (!needFirstChunk) {
                // Consume CRLF terminating the previous chunk
                TlsSupport.readCrLfLine(delegate) ?: run {
                    eof = true
                    return -1
                }
            }
            needFirstChunk = false
            val sizeLine = TlsSupport.readCrLfLine(delegate)
                ?: throw EOFException("Unexpected EOF reading chunk size")
            val hex = sizeLine.substringBefore(';').trim()
            val size = hex.toIntOrNull(16)
                ?: throw IOException("Invalid chunk size: $sizeLine")
            if (size == 0) {
                // Consume optional trailer lines until empty line
                while (true) {
                    val trailer = TlsSupport.readCrLfLine(delegate) ?: break
                    if (trailer.isEmpty()) break
                }
                eof = true
                return -1
            }
            chunkRemaining = size
        }

        val toRead = minOf(len, chunkRemaining)
        val n = delegate.read(b, off, toRead)
        if (n == -1) throw EOFException("Unexpected EOF inside HTTP chunk")
        chunkRemaining -= n
        return n
    }
}
