package io.github.mobilutils.ntp_dig_ping_more

import java.util.Locale

sealed class BulkCurlParseResult {
    data class Success(
        val request: CurlRequest,
        val hasExplicitMaxTime: Boolean,
        val secureConflictWarning: String? = null,
    ) : BulkCurlParseResult()

    data class Error(val message: String) : BulkCurlParseResult()
}

/**
 * Quote-aware tokenizer and flag parser for the Bulk Actions `curl` pseudo-command.
 */
object BulkCurlCommandParser {

    const val BULK_BODY_CAP_BYTES = 2048

    private val SHORT_BOOLEAN_FLAGS = setOf('v', 'I', 'i', 'L', 'k', 'w')

    /**
     * Tokenizes [input] respecting `'...'` and `"..."` quotes as well as `\"` / `\\` escapes.
     * Throws [IllegalArgumentException] on unclosed quotes or trailing escape.
     */
    fun tokenize(input: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inToken = false
        var i = 0
        while (i < input.length) {
            val c = input[i]
            when {
                c.isWhitespace() -> {
                    if (inToken) {
                        tokens.add(current.toString())
                        current.clear()
                        inToken = false
                    }
                    i++
                }
                c == '\'' -> {
                    inToken = true
                    i++
                    var closed = false
                    while (i < input.length) {
                        if (input[i] == '\'') {
                            closed = true
                            i++
                            break
                        }
                        current.append(input[i])
                        i++
                    }
                    if (!closed) throw IllegalArgumentException("Unclosed single quote in curl command")
                }
                c == '"' -> {
                    inToken = true
                    i++
                    var closed = false
                    while (i < input.length) {
                        val q = input[i]
                        if (q == '"') {
                            closed = true
                            i++
                            break
                        }
                        if (q == '\\' && i + 1 < input.length) {
                            val next = input[i + 1]
                            if (next == '"' || next == '\\') {
                                current.append(next)
                                i += 2
                                continue
                            }
                        }
                        current.append(q)
                        i++
                    }
                    if (!closed) throw IllegalArgumentException("Unclosed double quote in curl command")
                }
                else -> {
                    inToken = true
                    current.append(c)
                    i++
                }
            }
        }
        if (inToken) {
            tokens.add(current.toString())
        }
        return tokens
    }

    /**
     * Extracts `-m` / `--max-time` in milliseconds from a `curl` command string, or `null` if absent.
     */
    fun extractMaxTimeMs(cmd: String): Long? {
        val tokens = runCatching { tokenize(cmd.trim()) }.getOrNull() ?: return null
        if (tokens.firstOrNull()?.lowercase(Locale.US) != "curl") return null
        var i = 1
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok == "-m" || tok == "--max-time" -> {
                    val sec = tokens.getOrNull(i + 1)?.toLongOrNull()?.takeIf { it > 0L }
                    if (sec != null) return sec * 1000L
                    i += 2
                }
                tok.startsWith("--max-time=") -> {
                    val sec = tok.substringAfter('=').toLongOrNull()?.takeIf { it > 0L }
                    if (sec != null) return sec * 1000L
                    i++
                }
                tok == "-X" || tok == "--request" || tok == "-H" || tok == "--header" ||
                    tok == "-A" || tok == "--user-agent" || tok == "--resolve" || tok == "--dns-server" -> {
                    i += 2
                }
                else -> i++
            }
        }
        return null
    }

    /**
     * Parses a Bulk Actions `curl` command string into a [CurlRequest] with fail-fast validation.
     */
    fun parse(cmd: String, defaultMaxTimeSec: Int = 30): BulkCurlParseResult {
        val tokens = try {
            tokenize(cmd.trim())
        } catch (e: IllegalArgumentException) {
            return BulkCurlParseResult.Error(e.message ?: "Invalid quoting in curl command")
        }

        if (tokens.isEmpty() || !tokens[0].equals("curl", ignoreCase = true)) {
            return BulkCurlParseResult.Error("Not a curl command")
        }

        var hasSecure = false
        var verbose = false
        var head = false
        var include = false
        var followRedirects = false
        var insecure = false
        var timing = false
        var compressed = false
        var forceIpv6 = false
        var forceIpv4 = false
        var explicitMaxTimeSec: Int? = null
        var method: String? = null
        var userAgent: String? = null
        val headers = mutableListOf<Pair<String, String>>()
        val resolveRules = mutableListOf<CurlResolveRule>()
        var dnsServer: String? = null
        var rawTarget: String? = null

        var i = 1
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok == "--secure" -> hasSecure = true
                tok == "--verbose" -> verbose = true
                tok == "--head" -> head = true
                tok == "--include" -> include = true
                tok == "--location" -> followRedirects = true
                tok == "--insecure" -> insecure = true
                tok == "--compressed" -> compressed = true
                tok == "--ipv6" -> forceIpv6 = true
                tok == "--ipv4" -> forceIpv4 = true

                tok == "-m" || tok == "--max-time" -> {
                    val value = tokens.getOrNull(++i)
                        ?: return BulkCurlParseResult.Error("Missing argument for $tok")
                    val sec = value.toIntOrNull()?.takeIf { it > 0 }
                        ?: return BulkCurlParseResult.Error("Invalid max-time value: $value")
                    explicitMaxTimeSec = sec
                }
                tok.startsWith("--max-time=") -> {
                    val value = tok.substringAfter('=')
                    val sec = value.toIntOrNull()?.takeIf { it > 0 }
                        ?: return BulkCurlParseResult.Error("Invalid max-time value: $value")
                    explicitMaxTimeSec = sec
                }

                tok == "-X" || tok == "--request" -> {
                    val rawValue = tokens.getOrNull(++i)
                        ?: return BulkCurlParseResult.Error("Missing argument for $tok")
                    if (rawValue.any { HostValidator.isControlChar(it) }) {
                        return BulkCurlParseResult.Error("Invalid HTTP method: ${HostValidator.sanitizeForDisplay(rawValue)}")
                    }
                    val value = rawValue.trim()
                    if (value.isEmpty()) {
                        return BulkCurlParseResult.Error("Missing argument for $tok")
                    }
                    val candidate = value.uppercase(Locale.US)
                    if (!CurlRepository.isValidHttpToken(candidate)) {
                        return BulkCurlParseResult.Error("Invalid HTTP method: ${HostValidator.sanitizeForDisplay(value)}")
                    }
                    method = candidate
                }
                tok.startsWith("--request=") -> {
                    val rawValue = tok.substringAfter('=')
                    if (rawValue.any { HostValidator.isControlChar(it) }) {
                        return BulkCurlParseResult.Error("Invalid HTTP method: ${HostValidator.sanitizeForDisplay(rawValue)}")
                    }
                    val value = rawValue.trim()
                    if (value.isEmpty()) {
                        return BulkCurlParseResult.Error("Empty method for --request")
                    }
                    val candidate = value.uppercase(Locale.US)
                    if (!CurlRepository.isValidHttpToken(candidate)) {
                        return BulkCurlParseResult.Error("Invalid HTTP method: ${HostValidator.sanitizeForDisplay(value)}")
                    }
                    method = candidate
                }

                tok == "-H" || tok == "--header" -> {
                    val rawHeader = tokens.getOrNull(++i)
                        ?: return BulkCurlParseResult.Error("Missing argument for $tok")
                    val colon = rawHeader.indexOf(':')
                    if (colon <= 0) {
                        return BulkCurlParseResult.Error("Invalid header format (expected Name: value): $rawHeader")
                    }
                    val rawName = rawHeader.substring(0, colon)
                    val cleanName = rawName.trim { it == ' ' || it == '\t' }
                    if (rawName.any { HostValidator.isControlChar(it) } || !CurlRepository.isValidHttpToken(cleanName)) {
                        return BulkCurlParseResult.Error("Invalid HTTP header name: ${HostValidator.sanitizeForDisplay(rawName)}")
                    }
                    headers.add(cleanName to CurlRepository.sanitizeHeaderToken(rawHeader.substring(colon + 1)))
                }
                tok.startsWith("--header=") -> {
                    val rawHeader = tok.substringAfter('=')
                    val colon = rawHeader.indexOf(':')
                    if (colon <= 0) {
                        return BulkCurlParseResult.Error("Invalid header format (expected Name: value): $rawHeader")
                    }
                    val rawName = rawHeader.substring(0, colon)
                    val cleanName = rawName.trim { it == ' ' || it == '\t' }
                    if (rawName.any { HostValidator.isControlChar(it) } || !CurlRepository.isValidHttpToken(cleanName)) {
                        return BulkCurlParseResult.Error("Invalid HTTP header name: ${HostValidator.sanitizeForDisplay(rawName)}")
                    }
                    headers.add(cleanName to CurlRepository.sanitizeHeaderToken(rawHeader.substring(colon + 1)))
                }

                tok == "-A" || tok == "--user-agent" -> {
                    val value = tokens.getOrNull(++i)
                        ?: return BulkCurlParseResult.Error("Missing argument for $tok")
                    userAgent = value
                }
                tok.startsWith("--user-agent=") -> {
                    userAgent = tok.substringAfter('=')
                }

                tok == "--resolve" -> {
                    val spec = tokens.getOrNull(++i)
                        ?: return BulkCurlParseResult.Error("Missing argument for --resolve")
                    val rule = try {
                        CurlResolveRule.parse(spec)
                    } catch (e: Exception) {
                        return BulkCurlParseResult.Error(e.message ?: "Invalid --resolve rule: $spec")
                    }
                    resolveRules.add(rule)
                }
                tok.startsWith("--resolve=") -> {
                    val spec = tok.substringAfter('=')
                    val rule = try {
                        CurlResolveRule.parse(spec)
                    } catch (e: Exception) {
                        return BulkCurlParseResult.Error(e.message ?: "Invalid --resolve rule: $spec")
                    }
                    resolveRules.add(rule)
                }

                tok == "--dns-server" -> {
                    if (dnsServer != null) {
                        return BulkCurlParseResult.Error("Multiple --dns-server flags are not allowed")
                    }
                    val spec = tokens.getOrNull(++i)?.trim()
                    if (spec.isNullOrEmpty()) {
                        return BulkCurlParseResult.Error("Missing argument for --dns-server")
                    }
                    if (DnsServerSpec.parse(spec, DnsServerSource.COMMAND_FLAG) == null) {
                        return BulkCurlParseResult.Error(
                            "Invalid --dns-server value: \"$spec\" (expected IPv4 or IPv6 literal with optional :port)"
                        )
                    }
                    dnsServer = spec
                }
                tok.startsWith("--dns-server=") -> {
                    if (dnsServer != null) {
                        return BulkCurlParseResult.Error("Multiple --dns-server flags are not allowed")
                    }
                    val spec = tok.substringAfter('=').trim()
                    if (spec.isEmpty()) {
                        return BulkCurlParseResult.Error("Missing argument for --dns-server=")
                    }
                    if (DnsServerSpec.parse(spec, DnsServerSource.COMMAND_FLAG) == null) {
                        return BulkCurlParseResult.Error(
                            "Invalid --dns-server value: \"$spec\" (expected IPv4 or IPv6 literal with optional :port)"
                        )
                    }
                    dnsServer = spec
                }

                tok.startsWith("--") -> {
                    return BulkCurlParseResult.Error("Unsupported curl flag: $tok")
                }

                tok.startsWith("-") -> {
                    if (tok.length == 1) {
                        return BulkCurlParseResult.Error("Invalid curl flag: -")
                    }
                    val chars = tok.substring(1)
                    for (ch in chars) {
                        if (ch !in SHORT_BOOLEAN_FLAGS) {
                            return BulkCurlParseResult.Error("Unsupported curl flag: -$ch")
                        }
                        when (ch) {
                            'v' -> verbose = true
                            'I' -> head = true
                            'i' -> include = true
                            'L' -> followRedirects = true
                            'k' -> insecure = true
                            'w' -> timing = true
                        }
                    }
                }

                else -> {
                    if (rawTarget == null) {
                        rawTarget = tok
                    } else {
                        return BulkCurlParseResult.Error("Unexpected extra argument: $tok")
                    }
                }
            }
            i++
        }

        val targetStr = rawTarget
            ?: return BulkCurlParseResult.Error("Usage: curl [options] <url-or-host>")

        if (forceIpv4 && forceIpv6) {
            return BulkCurlParseResult.Error("Cannot combine --ipv4 and --ipv6 flags on the same command")
        }

        val parsedTarget = try {
            CurlRepository.parseTarget(targetStr)
        } catch (e: Exception) {
            return BulkCurlParseResult.Error(e.message ?: "Invalid curl target: $targetStr")
        }

        val (useHttps, secureConflictWarning) = when (parsedTarget.httpsFromScheme) {
            true -> true to null
            false -> {
                val warn = if (hasSecure) {
                    "Warning: --secure ignored because explicit http:// scheme was given"
                } else {
                    null
                }
                false to warn
            }
            null -> hasSecure to null
        }

        val request = CurlRequest(
            host = parsedTarget.host,
            port = parsedTarget.port,
            path = parsedTarget.path,
            https = useHttps,
            verbose = verbose,
            head = head,
            include = include,
            followRedirects = followRedirects,
            insecure = insecure,
            timing = timing,
            compressed = compressed,
            forceIpv6 = forceIpv6,
            strictIpv6Flag = forceIpv6,
            forceIpv4 = forceIpv4,
            strictIpv4Flag = forceIpv4,
            method = method,
            headers = headers,
            userAgent = userAgent,
            maxTimeSec = explicitMaxTimeSec ?: defaultMaxTimeSec.coerceAtLeast(1),
            resolveRules = resolveRules,
            dnsServer = dnsServer,
        )
        return BulkCurlParseResult.Success(
            request = request,
            hasExplicitMaxTime = explicitMaxTimeSec != null,
            secureConflictWarning = secureConflictWarning,
        )
    }

    /**
     * Formats [result] lines for a Bulk report, truncating [CurlLineKind.BODY] content at [BULK_BODY_CAP_BYTES].
     */
    fun formatLinesForBulk(result: CurlResult): List<String> {
        val out = mutableListOf<String>()
        var bodyBytesUsed = 0
        var bodyTruncated = false

        for (line in result.lines) {
            if (line.kind != CurlLineKind.BODY) {
                out.add(line.text)
                continue
            }
            if (bodyTruncated) continue

            val textBytes = line.text.toByteArray(Charsets.UTF_8)
            val remaining = BULK_BODY_CAP_BYTES - bodyBytesUsed
            if (textBytes.size <= remaining) {
                out.add(line.text)
                bodyBytesUsed += textBytes.size + 1 // +1 for newline separator
            } else {
                val prefixLen = remaining.coerceAtLeast(0)
                val truncatedLine = if (prefixLen > 0) {
                    String(textBytes, 0, prefixLen, Charsets.UTF_8)
                } else {
                    ""
                }
                if (truncatedLine.isNotEmpty()) {
                    out.add(truncatedLine)
                }
                out.add("... [body truncated at 2 KB]")
                bodyTruncated = true
            }
        }
        return out
    }
}
