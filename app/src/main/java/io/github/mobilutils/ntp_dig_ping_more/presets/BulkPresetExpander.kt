package io.github.mobilutils.ntp_dig_ping_more.presets

import io.github.mobilutils.ntp_dig_ping_more.BulkCurlCommandParser
import io.github.mobilutils.ntp_dig_ping_more.CurlRepository
import io.github.mobilutils.ntp_dig_ping_more.DigRecordType
import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.ResolveTargetParseResult
import java.util.Locale

sealed interface BulkPresetExpansionResult {
    data class Unchanged(val command: String) : BulkPresetExpansionResult
    data class Expanded(
        val originalCommand: String,
        val expandedCommand: String,
        val resolvedPreset: Preset,
    ) : BulkPresetExpansionResult

    data class Error(
        val originalCommand: String,
        val errorMessage: String,
    ) : BulkPresetExpansionResult
}

/**
 * Expands `--preset <id>` / `--preset=<id>` references inside Bulk Actions pseudo-commands
 * against a single [PresetCatalog] snapshot using deterministic source precedence:
 * `MDM` -> `LOCAL` -> `IMPORTED`.
 *
 * Explicit flags and positional arguments in the Bulk command override preset defaults.
 */
object BulkPresetExpander {

    private val SUPPORTED_COMMANDS: Map<String, PresetFeature> = mapOf(
        "ping" to PresetFeature.PING,
        "ntp" to PresetFeature.NTP,
        "dig" to PresetFeature.DIG,
        "port-scan" to PresetFeature.PORT_SCANNER,
        "checkcert" to PresetFeature.HTTPS_CERT,
        "tracert" to PresetFeature.TRACEROUTE,
        "curl" to PresetFeature.CURL,
    )

    private val PING_VALUE_FLAGS = setOf(
        "-c", "-t", "-W", "-i", "-I", "-D", "-S", "-p", "-f",
        "-q", "-C", "-N", "-R", "-r", "-l", "-L", "-M", "-n", "-O", "-s", "-T", "-v",
    )

    private val CHECKCERT_VALUE_FLAGS = setOf("-p", "-t")

    private val SOURCE_ORDER = listOf(PresetSource.MDM, PresetSource.LOCAL, PresetSource.IMPORTED)

    fun expand(rawCommand: String, catalog: PresetCatalog): BulkPresetExpansionResult {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return BulkPresetExpansionResult.Unchanged(rawCommand)

        val quickFirst = trimmed.split(Regex("\\s+"), limit = 2).firstOrNull()?.lowercase(Locale.US).orEmpty()
        if (quickFirst == "comment") {
            return BulkPresetExpansionResult.Unchanged(rawCommand)
        }

        // Fast path when no --preset token appears anywhere.
        if (!trimmed.contains("--preset")) {
            return BulkPresetExpansionResult.Unchanged(rawCommand)
        }

        val tokens = try {
            BulkCurlCommandParser.tokenize(trimmed)
        } catch (e: IllegalArgumentException) {
            return BulkPresetExpansionResult.Error(
                originalCommand = trimmed,
                errorMessage = e.message ?: "Invalid quoting in command",
            )
        }
        if (tokens.isEmpty()) return BulkPresetExpansionResult.Unchanged(rawCommand)

        val cmdName = tokens[0].lowercase(Locale.US)
        var presetId: String? = null
        var sawPresetFlag = false
        val remainingTokens = mutableListOf<String>()

        var i = 1
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok == "--preset" -> {
                    if (sawPresetFlag) {
                        return BulkPresetExpansionResult.Error(
                            originalCommand = trimmed,
                            errorMessage = "Multiple --preset flags are not allowed",
                        )
                    }
                    sawPresetFlag = true
                    val next = tokens.getOrNull(++i)?.trim()
                    if (next.isNullOrEmpty() || next.startsWith("-")) {
                        return BulkPresetExpansionResult.Error(
                            originalCommand = trimmed,
                            errorMessage = "Missing preset ID after --preset",
                        )
                    }
                    presetId = next
                }
                tok.startsWith("--preset=") -> {
                    if (sawPresetFlag) {
                        return BulkPresetExpansionResult.Error(
                            originalCommand = trimmed,
                            errorMessage = "Multiple --preset flags are not allowed",
                        )
                    }
                    sawPresetFlag = true
                    val value = tok.substringAfter('=').trim()
                    if (value.isEmpty()) {
                        return BulkPresetExpansionResult.Error(
                            originalCommand = trimmed,
                            errorMessage = "Missing preset ID after --preset=",
                        )
                    }
                    presetId = value
                }
                else -> remainingTokens.add(tok)
            }
            i++
        }

        if (!sawPresetFlag) {
            // `--preset` appeared only as a substring inside another literal argument (e.g. URL query).
            return BulkPresetExpansionResult.Unchanged(rawCommand)
        }

        val feature = SUPPORTED_COMMANDS[cmdName]
            ?: return BulkPresetExpansionResult.Error(
                originalCommand = trimmed,
                errorMessage = "Presets are not supported for '$cmdName'",
            )

        val targetId = presetId!!
        val preset = resolvePreset(catalog, feature, targetId)
            ?: return BulkPresetExpansionResult.Error(
                originalCommand = trimmed,
                errorMessage = "Preset '$targetId' not found for ${feature.canonicalKey}",
            )

        val expanded = expandResolvedPreset(
            preset = preset,
            remainingTokens = remainingTokens,
            originalLabel = trimmed,
        ).getOrElse { err ->
            return BulkPresetExpansionResult.Error(
                originalCommand = trimmed,
                errorMessage = err.message ?: "Failed to expand ${feature.canonicalKey} preset",
            )
        }

        return BulkPresetExpansionResult.Expanded(
            originalCommand = trimmed,
            expandedCommand = expanded,
            resolvedPreset = preset,
        )
    }

    /**
     * Expands a specific [Preset] instance directly (bypassing ID shadowing) with optional [extraArgs].
     */
    fun expandPreset(preset: Preset, extraArgs: String? = null): Result<String> {
        val cleanArgs = extraArgs?.trim()?.ifEmpty { null }
        val remainingTokens = if (cleanArgs == null) {
            emptyList()
        } else {
            try {
                BulkCurlCommandParser.tokenize(cleanArgs)
            } catch (e: IllegalArgumentException) {
                return Result.failure(e)
            }
        }
        if (remainingTokens.any { it == "--preset" || it.startsWith("--preset=") }) {
            return Result.failure(IllegalArgumentException("Extra arguments must not contain --preset"))
        }
        return expandResolvedPreset(
            preset = preset,
            remainingTokens = remainingTokens,
            originalLabel = "${preset.feature.canonicalKey} --preset ${preset.id}",
        )
    }

    private fun expandResolvedPreset(
        preset: Preset,
        remainingTokens: List<String>,
        originalLabel: String,
    ): Result<String> {
        val validatedPreset = PresetValidator.validate(preset).getOrElse { err ->
            return Result.failure(err)
        }
        if (validatedPreset.feature != PresetFeature.DIG &&
            remainingTokens.contains("--ipv4") &&
            remainingTokens.contains("--ipv6")
        ) {
            return Result.failure(
                IllegalArgumentException("Cannot combine --ipv4 and --ipv6 flags on the same command")
            )
        }

        return when (val cfg = validatedPreset.configuration) {
            is PingPresetConfig -> Result.success(expandPing(validatedPreset, cfg, remainingTokens))
            is NtpPresetConfig -> Result.success(expandNtp(validatedPreset, cfg, remainingTokens))
            is DigPresetConfig -> Result.success(expandDig(cfg, remainingTokens))
            is PortScanPresetConfig -> Result.success(expandPortScan(validatedPreset, cfg, remainingTokens))
            is HttpsCertPresetConfig -> Result.success(expandCheckcert(validatedPreset, cfg, remainingTokens))
            is TraceroutePresetConfig -> Result.success(expandTracert(validatedPreset, cfg, remainingTokens))
            is CurlPresetConfig -> expandCurl(validatedPreset, cfg, remainingTokens, originalLabel)
        }
    }

    private fun resolvePreset(catalog: PresetCatalog, feature: PresetFeature, id: String): Preset? {
        for (source in SOURCE_ORDER) {
            val match = catalog.presets.firstOrNull {
                it.feature == feature && it.source == source && it.id == id
            }
            if (match != null) return match
        }
        return null
    }

    private fun extractEffectiveAddressFamily(
        preset: Preset,
        tokens: List<String>,
    ): Pair<DnsAddressFamily, List<String>> {
        var sawIpv6 = false
        var sawIpv4 = false
        val filtered = ArrayList<String>(tokens.size)
        for (tok in tokens) {
            when (tok) {
                "--ipv6" -> sawIpv6 = true
                "--ipv4" -> sawIpv4 = true
                else -> filtered.add(tok)
            }
        }
        val effectiveFamily = when {
            sawIpv4 -> DnsAddressFamily.IPV4_ONLY
            sawIpv6 -> DnsAddressFamily.IPV6_ONLY
            preset.ipv6 == true -> DnsAddressFamily.IPV6_ONLY
            preset.ipv6 == false -> DnsAddressFamily.IPV4_ONLY
            else -> DnsAddressFamily.SYSTEM
        }
        return effectiveFamily to filtered
    }

    private fun MutableList<String>.addAddressFamilyFlag(family: DnsAddressFamily) {
        when (family) {
            DnsAddressFamily.IPV6_ONLY -> add("--ipv6")
            DnsAddressFamily.IPV4_ONLY -> add("--ipv4")
            DnsAddressFamily.SYSTEM -> Unit
        }
    }

    private fun expandPing(preset: Preset, cfg: PingPresetConfig, remaining: List<String>): String {
        val (addressFamily, tokens) = extractEffectiveAddressFamily(preset, remaining)
        val flagTokens = mutableListOf<String>()
        var explicitHost: String? = null
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                (tok in PING_VALUE_FLAGS || tok == "--dns-server") && i + 1 < tokens.size -> {
                    flagTokens.add(tok)
                    flagTokens.add(tokens[++i])
                }
                tok.startsWith("-") -> flagTokens.add(tok)
                explicitHost == null -> explicitHost = tok
                else -> flagTokens.add(tok)
            }
            i++
        }
        val host = explicitHost ?: cfg.host
        return buildList {
            add("ping")
            addAddressFamilyFlag(addressFamily)
            flagTokens.forEach { add(quoteIfNeeded(it)) }
            add(quoteIfNeeded(host))
        }.joinToString(" ")
    }

    private fun expandNtp(preset: Preset, cfg: NtpPresetConfig, remaining: List<String>): String {
        val (addressFamily, tokens) = extractEffectiveAddressFamily(preset, remaining)
        val outFlags = mutableListOf<String>()
        var hasExplicitPort = false
        var explicitServer: String? = null

        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                (tok == "-p" || tok == "--port") && i + 1 < tokens.size -> {
                    hasExplicitPort = true
                    outFlags.add(tok)
                    outFlags.add(tokens[++i])
                }
                tok.startsWith("--port=") -> {
                    hasExplicitPort = true
                    outFlags.add(tok)
                }
                (tok == "-t" || tok == "--dns-server") && i + 1 < tokens.size -> {
                    outFlags.add(tok)
                    outFlags.add(tokens[++i])
                }
                tok.startsWith("-") -> outFlags.add(tok)
                explicitServer == null -> explicitServer = tok
                else -> outFlags.add(tok)
            }
            i++
        }

        val server = explicitServer ?: cfg.server
        return buildList {
            add("ntp")
            addAddressFamilyFlag(addressFamily)
            if (!hasExplicitPort && cfg.port != 123) {
                add("-p")
                add(cfg.port.toString())
            }
            outFlags.forEach { add(quoteIfNeeded(it)) }
            add(quoteIfNeeded(server))
        }.joinToString(" ")
    }

    private fun expandDig(cfg: DigPresetConfig, tokens: List<String>): String {
        val outFlags = mutableListOf<String>()
        var explicitServer: String? = null
        var hasDnsServerFlag = false
        var explicitFqdn: String? = null
        var hasExplicitRecordTypes = false

        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok == "-t" && i + 1 < tokens.size -> {
                    outFlags.add(tok)
                    outFlags.add(tokens[++i])
                }
                tok == "--dns-server" && i + 1 < tokens.size -> {
                    hasDnsServerFlag = true
                    outFlags.add(tok)
                    outFlags.add(tokens[++i])
                }
                tok == "--dns-server" -> {
                    hasDnsServerFlag = true
                    outFlags.add(tok)
                }
                tok.startsWith("--dns-server=") -> {
                    hasDnsServerFlag = true
                    outFlags.add(tok)
                }
                (tok == "--type" || tok == "--types") && i + 1 < tokens.size -> {
                    hasExplicitRecordTypes = true
                    outFlags.add("--type")
                    outFlags.add(tokens[++i])
                }
                tok.startsWith("--type=", ignoreCase = true) || tok.startsWith("--types=", ignoreCase = true) -> {
                    hasExplicitRecordTypes = true
                    outFlags.add(tok)
                }
                tok == "--ipv6" || tok == "--ipv4" -> Unit // DIG presets do not override IPv6.
                tok.startsWith("-") -> outFlags.add(tok)
                tok.startsWith("@") && tok.length > 1 -> explicitServer = tok.substring(1)
                explicitFqdn == null -> explicitFqdn = tok
                else -> outFlags.add(tok)
            }
            i++
        }

        if (!hasExplicitRecordTypes) {
            val canonicalTypes = DigRecordType.canonicalOrder(cfg.recordTypes)
            if (canonicalTypes != DigRecordType.DEFAULT_SELECTION) {
                outFlags.add("--type")
                outFlags.add(canonicalTypes.joinToString(",") { it.displayName })
            }
        }

        // Explicit --dns-server overrides the preset's saved server; explicit @server is preserved.
        val server = explicitServer ?: if (hasDnsServerFlag) "" else cfg.server.trim()
        val fqdn = explicitFqdn ?: cfg.fqdn
        return buildList {
            add("dig")
            outFlags.forEach { add(quoteIfNeeded(it)) }
            if (server.isNotEmpty()) add("@$server")
            add(quoteIfNeeded(fqdn))
        }.joinToString(" ")
    }

    private fun expandPortScan(preset: Preset, cfg: PortScanPresetConfig, remaining: List<String>): String {
        val (addressFamily, tokens) = extractEffectiveAddressFamily(preset, remaining)
        var explicitPorts: String? = null
        var explicitProtocol: PortScannerProtocol? = null
        val otherFlags = mutableListOf<String>()
        val positional = mutableListOf<String>()

        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                (tok == "-p" || tok == "--ports") && i + 1 < tokens.size -> {
                    explicitPorts = tokens[++i]
                }
                tok.startsWith("--ports=") -> {
                    explicitPorts = tok.substringAfter('=')
                }
                tok == "-u" || tok == "--udp" -> explicitProtocol = PortScannerProtocol.UDP
                tok == "--tcp" -> explicitProtocol = PortScannerProtocol.TCP
                (tok == "-t" || tok == "--dns-server") && i + 1 < tokens.size -> {
                    otherFlags.add(tok)
                    otherFlags.add(tokens[++i])
                }
                tok.startsWith("-") -> otherFlags.add(tok)
                else -> positional.add(tok)
            }
            i++
        }

        val effectivePorts = when {
            explicitPorts != null -> explicitPorts
            positional.size >= 2 -> positional[0]
            else -> cfg.ports
        }
        val effectiveHost = when {
            positional.size >= 2 -> positional[1]
            positional.size == 1 -> positional[0]
            else -> cfg.host
        }
        val effectiveProtocol = explicitProtocol ?: cfg.protocol

        return buildList {
            add("port-scan")
            addAddressFamilyFlag(addressFamily)
            if (effectiveProtocol == PortScannerProtocol.UDP) add("-u")
            add("-p")
            add(effectivePorts)
            otherFlags.forEach { add(quoteIfNeeded(it)) }
            add(quoteIfNeeded(effectiveHost))
        }.joinToString(" ")
    }

    private fun expandCheckcert(preset: Preset, cfg: HttpsCertPresetConfig, remaining: List<String>): String {
        val (addressFamily, tokens) = extractEffectiveAddressFamily(preset, remaining)
        var explicitPort: String? = null
        val otherFlags = mutableListOf<String>()
        var explicitHost: String? = null

        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok == "-p" && i + 1 < tokens.size -> {
                    explicitPort = tokens[++i]
                }
                (tok in CHECKCERT_VALUE_FLAGS || tok == "--dns-server") && i + 1 < tokens.size -> {
                    otherFlags.add(tok)
                    otherFlags.add(tokens[++i])
                }
                tok.startsWith("-") -> otherFlags.add(tok)
                explicitHost == null -> explicitHost = tok
                else -> otherFlags.add(tok)
            }
            i++
        }

        val port = explicitPort ?: cfg.port.toString()
        val host = explicitHost ?: cfg.host
        return buildList {
            add("checkcert")
            addAddressFamilyFlag(addressFamily)
            add("-p")
            add(port)
            otherFlags.forEach { add(quoteIfNeeded(it)) }
            add(quoteIfNeeded(host))
        }.joinToString(" ")
    }

    private fun expandTracert(preset: Preset, cfg: TraceroutePresetConfig, remaining: List<String>): String {
        val (addressFamily, tokens) = extractEffectiveAddressFamily(preset, remaining)
        val outFlags = mutableListOf<String>()
        var explicitTarget: String? = null
        var sawExplicitMaxHops = false

        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                (tok == "-m" || tok == "--max-hops") && i + 1 < tokens.size -> {
                    sawExplicitMaxHops = true
                    outFlags.add(tok)
                    outFlags.add(tokens[++i])
                }
                tok == "-m" || tok == "--max-hops" -> {
                    sawExplicitMaxHops = true
                    outFlags.add(tok)
                }
                tok.startsWith("--max-hops=") -> {
                    sawExplicitMaxHops = true
                    outFlags.add(tok)
                }
                (tok == "-t" || tok == "--dns-server") && i + 1 < tokens.size -> {
                    outFlags.add(tok)
                    outFlags.add(tokens[++i])
                }
                tok.startsWith("-") -> outFlags.add(tok)
                explicitTarget == null -> explicitTarget = tok
                else -> outFlags.add(tok)
            }
            i++
        }

        val presetMaxHops = cfg.normalizedMaxHops()
        val target = explicitTarget ?: cfg.target
        return buildList {
            add("tracert")
            addAddressFamilyFlag(addressFamily)
            if (!sawExplicitMaxHops && presetMaxHops != null) {
                add("-m")
                add(presetMaxHops.toString())
            }
            outFlags.forEach { add(quoteIfNeeded(it)) }
            add(quoteIfNeeded(target))
        }.joinToString(" ")
    }

    private fun expandCurl(
        preset: Preset,
        cfg: CurlPresetConfig,
        remaining: List<String>,
        originalTrimmed: String,
    ): Result<String> {
        val (addressFamily, tokens) = extractEffectiveAddressFamily(preset, remaining)
        var verbose = CurlOption.VERBOSE in cfg.options
        var head = CurlOption.HEAD in cfg.options
        var include = CurlOption.INCLUDE_HEADERS in cfg.options
        var followRedirects = CurlOption.FOLLOW_REDIRECTS in cfg.options
        var insecure = CurlOption.INSECURE in cfg.options
        var timing = CurlOption.TIMING in cfg.options
        var compressed = CurlOption.COMPRESSED in cfg.options
        var sawSecure = false

        var cliUserAgent: String? = null
        val cliHeaders = mutableListOf<Pair<String, String>>()
        val cliResolveSpecs = mutableListOf<String>()
        val passthroughFlags = mutableListOf<String>()
        var explicitTarget: String? = null

        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok == "--secure" -> {
                    sawSecure = true
                    insecure = false
                }
                tok == "--verbose" -> verbose = true
                tok == "--head" -> head = true
                tok == "--include" -> include = true
                tok == "--location" -> followRedirects = true
                tok == "--insecure" -> insecure = true
                tok == "--compressed" -> compressed = true

                tok == "-m" || tok == "--max-time" || tok == "-X" || tok == "--request" || tok == "--dns-server" -> {
                    val value = tokens.getOrNull(++i)
                        ?: return Result.failure(IllegalArgumentException("Missing argument for $tok"))
                    passthroughFlags.add(tok)
                    passthroughFlags.add(quoteIfNeeded(value))
                }
                tok.startsWith("--max-time=") || tok.startsWith("--request=") || tok.startsWith("--dns-server=") -> {
                    passthroughFlags.add(quoteIfNeeded(tok))
                }

                tok == "-H" || tok == "--header" -> {
                    val rawHeader = tokens.getOrNull(++i)
                        ?: return Result.failure(IllegalArgumentException("Missing argument for $tok"))
                    val colon = rawHeader.indexOf(':')
                    if (colon <= 0) {
                        return Result.failure(
                            IllegalArgumentException("Invalid header format (expected Name: value): $rawHeader")
                        )
                    }
                    cliHeaders.add(
                        rawHeader.substring(0, colon).trim() to rawHeader.substring(colon + 1).trim()
                    )
                }
                tok.startsWith("--header=") -> {
                    val rawHeader = tok.substringAfter('=')
                    val colon = rawHeader.indexOf(':')
                    if (colon <= 0) {
                        return Result.failure(
                            IllegalArgumentException("Invalid header format (expected Name: value): $rawHeader")
                        )
                    }
                    cliHeaders.add(
                        rawHeader.substring(0, colon).trim() to rawHeader.substring(colon + 1).trim()
                    )
                }

                tok == "-A" || tok == "--user-agent" -> {
                    val ua = tokens.getOrNull(++i)
                        ?: return Result.failure(IllegalArgumentException("Missing argument for $tok"))
                    cliUserAgent = ua
                }
                tok.startsWith("--user-agent=") -> {
                    cliUserAgent = tok.substringAfter('=')
                }

                tok == "--resolve" -> {
                    val spec = tokens.getOrNull(++i)
                        ?: return Result.failure(IllegalArgumentException("Missing argument for --resolve"))
                    cliResolveSpecs.add(spec)
                }
                tok.startsWith("--resolve=") -> {
                    cliResolveSpecs.add(tok.substringAfter('='))
                }

                tok.startsWith("--") -> {
                    passthroughFlags.add(quoteIfNeeded(tok))
                }
                tok.startsWith("-") && tok.length > 1 -> {
                    val shortBundle = tok.substring(1)
                    val remainingShort = StringBuilder()
                    for (ch in shortBundle) {
                        when (ch) {
                            'v' -> verbose = true
                            'I' -> head = true
                            'i' -> include = true
                            'L' -> followRedirects = true
                            'k' -> insecure = true
                            'w' -> timing = true
                            else -> remainingShort.append(ch)
                        }
                    }
                    if (remainingShort.isNotEmpty()) {
                        passthroughFlags.add("-$remainingShort")
                    }
                }
                tok == "-" -> passthroughFlags.add(tok)
                else -> {
                    if (explicitTarget == null) {
                        explicitTarget = tok
                    } else {
                        return Result.failure(
                            IllegalArgumentException("Unexpected extra argument in '$originalTrimmed': $tok")
                        )
                    }
                }
            }
            i++
        }

        // Merge headers: preset headers first, overridden case-insensitively by CLI `-H` headers.
        val mergedHeaders = LinkedHashMap<String, Pair<String, String>>()
        cfg.headers.forEach { (hName, hVal) ->
            mergedHeaders[hName.lowercase(Locale.US)] = hName to hVal
        }
        cliHeaders.forEach { (hName, hVal) ->
            mergedHeaders[hName.lowercase(Locale.US)] = hName to hVal
        }

        val parsedPresetResolveTarget = if (cfg.resolveTargetMode) {
            when (val res = CurlRepository.parseResolveTarget(cfg.target)) {
                is ResolveTargetParseResult.Success -> res
                is ResolveTargetParseResult.Error -> {
                    return Result.failure(
                        IllegalArgumentException("Invalid --resolve target in preset '${preset.id}': ${cfg.target}")
                    )
                }
            }
        } else {
            null
        }

        // Merge --resolve rules preserving preset order + appending CLI specs not already equal.
        // Skip the preset's target-bound resolveTargetMode rule when CLI overrides the target URL.
        val mergedResolve = LinkedHashSet<String>()
        if (parsedPresetResolveTarget != null && explicitTarget == null) {
            mergedResolve.add(parsedPresetResolveTarget.rule.toCliSpec())
        }
        mergedResolve.addAll(cfg.resolveRules)
        mergedResolve.addAll(cliResolveSpecs)

        val effectiveUserAgent = cliUserAgent ?: cfg.userAgent?.takeIf { it.isNotBlank() }

        val presetUrl = if (parsedPresetResolveTarget != null) {
            parsedPresetResolveTarget.toTargetUrlString(defaultHttps = cfg.https, includeScheme = true)
        } else {
            val cleanPresetTarget = cfg.target.trim().replaceFirst(Regex("^(?i)https?://"), "")
            if (cfg.https) "https://$cleanPresetTarget" else "http://$cleanPresetTarget"
        }
        val effectiveUrl = explicitTarget?.let { cliUrl ->
            if (cliUrl.startsWith("http://", ignoreCase = true) || cliUrl.startsWith("https://", ignoreCase = true)) {
                cliUrl
            } else if (sawSecure) {
                cliUrl
            } else if (cfg.https) {
                "https://$cliUrl"
            } else {
                "http://$cliUrl"
            }
        } ?: presetUrl

        val shortFlags = buildString {
            if (verbose) append('v')
            if (head) append('I')
            if (include) append('i')
            if (followRedirects) append('L')
            if (insecure) append('k')
            if (timing) append('w')
        }

        return Result.success(
            buildList {
                add("curl")
                addAddressFamilyFlag(addressFamily)
                if (sawSecure) add("--secure")
                if (shortFlags.isNotEmpty()) add("-$shortFlags")
                if (compressed) add("--compressed")
                passthroughFlags.forEach { add(it) }
                mergedResolve.forEach { spec ->
                    add("--resolve")
                    add(quoteCliString(spec))
                }
                mergedHeaders.values.forEach { (hName, hVal) ->
                    add("-H")
                    add(quoteCliString("$hName: $hVal"))
                }
                effectiveUserAgent?.let { ua ->
                    add("-A")
                    add(quoteCliString(ua))
                }
                add(quoteCliString(effectiveUrl))
            }.joinToString(" ")
        )
    }

    private fun quoteIfNeeded(value: String): String =
        if (value.any { it.isWhitespace() || it == '"' || it == '\'' }) {
            quoteCliString(value)
        } else {
            value
        }

    private fun quoteCliString(value: String): String {
        if (value.none { it.isWhitespace() || it == '"' || it == '\'' || it == '\\' }) {
            return value
        }
        val escaped = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        return "\"$escaped\""
    }
}
