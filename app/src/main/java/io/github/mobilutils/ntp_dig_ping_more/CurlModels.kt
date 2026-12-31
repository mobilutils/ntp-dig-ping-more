package io.github.mobilutils.ntp_dig_ping_more

import java.util.Locale

/**
 * Structured TLS handshake and leaf peer certificate metadata captured directly from
 * `SSLSocket.session` and peer `X509Certificate`s during a [CurlRepository] execution.
 */
data class CurlTlsInfo(
    val protocol: String,                  // e.g. "TLSv1.3"
    val cipherSuite: String,               // e.g. "TLS_AES_128_GCM_SHA256"
    val alpnProtocol: String? = null,      // e.g. "http/1.1"
    val subjectDn: String? = null,
    val issuerDn: String? = null,
    val subjectAltNames: List<String> = emptyList(),
    val notBeforeIso: String? = null,
    val notAfterIso: String? = null,
    val daysUntilExpiry: Long? = null,
    val verificationSkipped: Boolean = false,
    val verified: Boolean = false,
)

/**
 * Non-negative millisecond phase deltas for a Curl execution, summing cleanly to [totalMs].
 */
data class CurlTimingBreakdown(
    val nameLookupMs: Long,
    val connectDeltaMs: Long,              // connect - namelookup (>= 0)
    val tlsDeltaMs: Long,                  // appconnect - connect (>= 0, 0 for HTTP)
    val waitDeltaMs: Long,                 // starttransfer - max(appconnect, connect) (>= 0)
    val transferDeltaMs: Long,             // total - starttransfer (>= 0)
    val totalMs: Long,
)

/**
 * Structured per-hop record for a Curl request (including every redirect hop and the final hop).
 */
data class CurlHop(
    val hopNumber: Int,                    // 1-based
    val method: String,                    // "GET" or "HEAD"
    val url: String,
    val scheme: String,                    // "http" or "https"
    val host: String,
    val port: Int,
    val path: String,
    val statusCode: Int,
    val reasonPhrase: String,
    val durationMs: Long,
    val remoteIp: String? = null,
    val pinnedByResolve: Boolean = false,
    val locationHeader: String? = null,
    val strippedSensitiveHeaders: List<String> = emptyList(),
    val requestHeaders: List<Pair<String, String>> = emptyList(), // raw in memory; UI masks via SensitiveHeaderHelper unless reveal=true
    val responseHeaders: List<Pair<String, String>> = emptyList(),
    val tlsInfo: CurlTlsInfo? = null,
)

/**
 * Separated form representation used by the redesigned Curl screen: scheme selector,
 * URL without scheme (`host[:port][/path]`), and optional comma-separated pinned IPs (`--resolve`).
 */
data class CurlFormTarget(
    val scheme: String,
    val urlWithoutScheme: String,
    val pinnedIpsCsv: String = "",
)

/**
 * Legacy single-field Curl form representation (`target`, `https` toggle, `resolveOption` toggle).
 */
data class CurlLegacyTarget(
    val legacyTarget: String,
    val https: Boolean,
    val resolveOption: Boolean,
)

/**
 * Result of automatic paste splitting into [CurlFormTarget].
 */
data class CurlPasteSplitResult(
    val formTarget: CurlFormTarget,
    val extractedScheme: Boolean = false,
    val extractedPinnedIps: Boolean = false,
)

/**
 * Pure bidirectional codec between the separated Curl form fields (`scheme`, `urlWithoutScheme`,
 * `pinnedIpsCsv`), the legacy `(legacyTarget, https, resolveOption)` model, and the `curl`
 * pseudo-command parsed by [BulkCurlCommandParser].
 */
object CurlFormTargetCodec {

    private const val DEFAULT_USER_AGENT = "ntp_dig_ping_more/1.0"

    /**
     * Parses raw text pasted or typed into the Curl URL field.
     *
     * - Pasting `https://example.org/docs` extracts `scheme = "https"` and `"example.org/docs"`.
     * - Pasting legacy `--resolve` syntax such as `example.org/docs:80:93.184.215.14` or
     *   `[2001:db8::1]/health:8443:2001:db8::2` extracts `urlWithoutScheme`, `scheme` (`"http"`
     *   for `:80`, `"https"` for `:443`, explicit pasted scheme if given, or preserves
     *   [currentScheme] with `:port` in URL for non-default ports), and `pinnedIpsCsv`.
     */
    fun parsePaste(
        rawInput: String,
        currentScheme: String = "https",
        currentPinnedIpsCsv: String = "",
    ): CurlPasteSplitResult {
        val normalizedScheme = normalizeScheme(currentScheme)
        val trimmed = rawInput.trim()

        if (trimmed.isNotEmpty()) {
            val resolveParsed = CurlRepository.parseResolveTarget(trimmed)
            if (resolveParsed is ResolveTargetParseResult.Success) {
                val effectiveScheme = when {
                    resolveParsed.httpsFromScheme != null ->
                        if (resolveParsed.httpsFromScheme) "https" else "http"
                    resolveParsed.port == 443 -> "https"
                    resolveParsed.port == 80 -> "http"
                    else -> normalizedScheme
                }
                val effectiveHttps = effectiveScheme == "https"
                val urlWithoutScheme = resolveParsed.toTargetUrlString(
                    defaultHttps = effectiveHttps,
                    includeScheme = false,
                )
                return CurlPasteSplitResult(
                    formTarget = CurlFormTarget(
                        scheme = effectiveScheme,
                        urlWithoutScheme = urlWithoutScheme,
                        pinnedIpsCsv = resolveParsed.addresses.joinToString(","),
                    ),
                    extractedScheme = resolveParsed.httpsFromScheme != null || effectiveScheme != normalizedScheme,
                    extractedPinnedIps = true,
                )
            }
        }

        val trimmedLeading = rawInput.trimStart()
        return when {
            trimmedLeading.startsWith("https://", ignoreCase = true) -> CurlPasteSplitResult(
                formTarget = CurlFormTarget(
                    scheme = "https",
                    urlWithoutScheme = trimmedLeading.substring(8),
                    pinnedIpsCsv = currentPinnedIpsCsv,
                ),
                extractedScheme = true,
                extractedPinnedIps = false,
            )
            trimmedLeading.startsWith("http://", ignoreCase = true) -> CurlPasteSplitResult(
                formTarget = CurlFormTarget(
                    scheme = "http",
                    urlWithoutScheme = trimmedLeading.substring(7),
                    pinnedIpsCsv = currentPinnedIpsCsv,
                ),
                extractedScheme = true,
                extractedPinnedIps = false,
            )
            else -> CurlPasteSplitResult(
                formTarget = CurlFormTarget(
                    scheme = normalizedScheme,
                    urlWithoutScheme = rawInput,
                    pinnedIpsCsv = currentPinnedIpsCsv,
                ),
                extractedScheme = false,
                extractedPinnedIps = false,
            )
        }
    }

    /**
     * Converts `(scheme, urlWithoutScheme, pinnedIpsCsv)` to `(legacyTarget, https, resolveOption)`.
     */
    fun toLegacyTarget(
        scheme: String,
        urlWithoutScheme: String,
        pinnedIpsCsv: String = "",
    ): CurlLegacyTarget = toLegacyTarget(CurlFormTarget(scheme, urlWithoutScheme, pinnedIpsCsv))

    /**
     * Converts [formTarget] to the legacy `(legacyTarget, https, resolveOption)` representation.
     */
    fun toLegacyTarget(formTarget: CurlFormTarget): CurlLegacyTarget {
        val baseHttps = normalizeScheme(formTarget.scheme) == "https"
        val trimmedUrl = formTarget.urlWithoutScheme.trim()
        val pinnedIps = parsePinnedIps(formTarget.pinnedIpsCsv)

        if (pinnedIps.isEmpty()) {
            val (effectiveHttps, cleanUrl) = stripLeadingScheme(trimmedUrl, baseHttps)
            return CurlLegacyTarget(
                legacyTarget = cleanUrl,
                https = effectiveHttps,
                resolveOption = false,
            )
        }

        val parsed = runCatching { CurlRepository.parseTarget(trimmedUrl) }.getOrNull()
        if (parsed == null) {
            val (effectiveHttps, cleanUrl) = stripLeadingScheme(trimmedUrl, baseHttps)
            return CurlLegacyTarget(
                legacyTarget = cleanUrl,
                https = effectiveHttps,
                resolveOption = true,
            )
        }

        val effectiveHttps = parsed.httpsFromScheme ?: baseHttps
        val effectivePort = parsed.port ?: if (effectiveHttps) 443 else 80
        val formattedHost = formatHostForUrl(parsed.host)
        val cleanPath = if (parsed.path == "/") "" else parsed.path
        val legacyTarget = "$formattedHost$cleanPath:$effectivePort:${pinnedIps.joinToString(",")}"
        return CurlLegacyTarget(
            legacyTarget = legacyTarget,
            https = effectiveHttps,
            resolveOption = true,
        )
    }

    /**
     * Converts legacy `(legacyTarget, https, resolveOption)` to [CurlFormTarget].
     */
    fun fromLegacyTarget(
        legacyTarget: String,
        https: Boolean,
        resolveOption: Boolean,
    ): CurlFormTarget {
        val trimmed = legacyTarget.trim()
        if (resolveOption && trimmed.isNotEmpty()) {
            val parsed = CurlRepository.parseResolveTarget(trimmed)
            if (parsed is ResolveTargetParseResult.Success) {
                val effectiveHttps = parsed.httpsFromScheme ?: https
                val scheme = if (effectiveHttps) "https" else "http"
                return CurlFormTarget(
                    scheme = scheme,
                    urlWithoutScheme = parsed.toTargetUrlString(
                        defaultHttps = effectiveHttps,
                        includeScheme = false,
                    ),
                    pinnedIpsCsv = parsed.addresses.joinToString(","),
                )
            }
        }
        val (effectiveHttps, cleanUrl) = stripLeadingScheme(trimmed, https)
        return CurlFormTarget(
            scheme = if (effectiveHttps) "https" else "http",
            urlWithoutScheme = cleanUrl,
            pinnedIpsCsv = "",
        )
    }

    /**
     * Converts [legacy] to [CurlFormTarget].
     */
    fun fromLegacyTarget(legacy: CurlLegacyTarget): CurlFormTarget =
        fromLegacyTarget(
            legacyTarget = legacy.legacyTarget,
            https = legacy.https,
            resolveOption = legacy.resolveOption,
        )

    /**
     * Builds the `curl` pseudo-command preview from separated form fields.
     *
     * Produces the exact CLI syntax consumed by [BulkCurlCommandParser.parse].
     */
    fun buildPseudoCommand(
        scheme: String,
        urlWithoutScheme: String,
        pinnedIpsCsv: String = "",
        verbose: Boolean = false,
        head: Boolean = false,
        include: Boolean = false,
        followRedirects: Boolean = false,
        insecure: Boolean = false,
        timing: Boolean = false,
        compressed: Boolean = false,
        headers: List<Pair<String, String>> = emptyList(),
        userAgent: String? = null,
        defaultUserAgent: String = DEFAULT_USER_AGENT,
    ): String = buildPseudoCommand(
        formTarget = CurlFormTarget(scheme, urlWithoutScheme, pinnedIpsCsv),
        verbose = verbose,
        head = head,
        include = include,
        followRedirects = followRedirects,
        insecure = insecure,
        timing = timing,
        compressed = compressed,
        headers = headers,
        userAgent = userAgent,
        defaultUserAgent = defaultUserAgent,
    )

    /**
     * Builds the `curl` pseudo-command preview from [formTarget] and options.
     */
    fun buildPseudoCommand(
        formTarget: CurlFormTarget,
        verbose: Boolean = false,
        head: Boolean = false,
        include: Boolean = false,
        followRedirects: Boolean = false,
        insecure: Boolean = false,
        timing: Boolean = false,
        compressed: Boolean = false,
        headers: List<Pair<String, String>> = emptyList(),
        userAgent: String? = null,
        defaultUserAgent: String = DEFAULT_USER_AGENT,
    ): String {
        val parts = mutableListOf("curl")

        val shortFlags = buildString {
            if (verbose) append('v')
            if (head) append('I')
            if (include) append('i')
            if (followRedirects) append('L')
            if (insecure) append('k')
            if (timing) append('w')
        }
        if (shortFlags.isNotEmpty()) {
            parts.add("-$shortFlags")
        }
        if (compressed) {
            parts.add("--compressed")
        }

        val rawUrl = formTarget.urlWithoutScheme.trim()
        val baseHttps = normalizeScheme(formTarget.scheme) == "https"
        val parsed = if (rawUrl.isNotEmpty()) {
            runCatching { CurlRepository.parseTarget(rawUrl) }.getOrNull()
        } else {
            null
        }
        val effectiveHttps = parsed?.httpsFromScheme ?: baseHttps
        val pinnedIps = parsePinnedIps(formTarget.pinnedIpsCsv)

        if (parsed != null && pinnedIps.isNotEmpty()) {
            val effectivePort = parsed.port ?: if (effectiveHttps) 443 else 80
            val resolveHost = formatHostForUrl(parsed.host)
            parts.add("--resolve")
            parts.add("$resolveHost:$effectivePort:${pinnedIps.joinToString(",")}")
        }

        headers.forEach { (name, value) ->
            val trimmedName = name.trim()
            if (trimmedName.isNotEmpty()) {
                parts.add("-H")
                parts.add(quoteShellArg("$trimmedName: ${value.trim()}"))
            }
        }

        val ua = userAgent?.trim().orEmpty()
        if (ua.isNotEmpty() && ua != defaultUserAgent) {
            parts.add("-A")
            parts.add(quoteShellArg(ua))
        }

        if (rawUrl.isNotEmpty()) {
            val schemePrefix = if (effectiveHttps) "https://" else "http://"
            val targetUrl = if (parsed != null) {
                val defaultPort = if (effectiveHttps) 443 else 80
                val hostPart = formatHostForUrl(parsed.host)
                val hostPort = if (parsed.port != null && parsed.port != defaultPort) {
                    "$hostPart:${parsed.port}"
                } else {
                    hostPart
                }
                val cleanPath = if (parsed.path == "/") "" else parsed.path
                "$schemePrefix$hostPort$cleanPath"
            } else {
                val (_, stripped) = stripLeadingScheme(rawUrl, effectiveHttps)
                "$schemePrefix$stripped"
            }
            parts.add(quoteShellArg(targetUrl))
        }

        return parts.joinToString(" ")
    }

    private fun normalizeScheme(scheme: String): String =
        if (scheme.trim().lowercase(Locale.US) == "http") "http" else "https"

    private fun stripLeadingScheme(raw: String, fallbackHttps: Boolean): Pair<Boolean, String> = when {
        raw.startsWith("https://", ignoreCase = true) -> true to raw.substring(8)
        raw.startsWith("http://", ignoreCase = true) -> false to raw.substring(7)
        else -> fallbackHttps to raw
    }

    private fun parsePinnedIps(csv: String): List<String> =
        csv.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun formatHostForUrl(host: String): String {
        val bare = host.removePrefix("[").removeSuffix("]")
        return if (bare.contains(':')) "[$bare]" else bare
    }

    private fun quoteShellArg(arg: String): String {
        if (arg.isEmpty()) return "\"\""
        val safe = arg.all { ch ->
            ch.isLetterOrDigit() || ch in "-._~:/?#[]@!$&'()*+,;="
        }
        if (safe && !arg.contains('\'')) return arg
        val escaped = arg.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }
}
