package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.presets.BulkPresetExpander
import io.github.mobilutils.ntp_dig_ping_more.presets.BulkPresetExpansionResult
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetCatalog
import java.util.Locale

/**
 * Resolution precedence source for effective Bulk step overrides.
 */
enum class BulkOverrideSource {
    COMMAND_FLAG,
    BULK_CONFIG,
    APP_SETTINGS,
    SYSTEM,
}

/**
 * Non-blocking pre-run warning codes surfaced on planned Bulk steps.
 */
enum class BulkPlanWarningCode {
    MISSING_PRESET,
    IPV6_WITHOUT_ROUTABLE_NETWORK,
    INSECURE_TLS_K,
}

/**
 * A single non-blocking warning attached to a [BulkPlannedStep].
 */
data class BulkPlanWarning(
    val code: BulkPlanWarningCode,
    val detail: String,
)

/**
 * Pre-run structured representation of a single command in a [BulkConfig].
 */
data class BulkPlannedStep(
    val key: String,
    val toolKeyword: String,
    val target: String,
    val maskedRawCommand: String,
    val expandedCommand: String?,
    val presetId: String?,
    val effectiveTimeoutMs: Long,
    val timeoutSource: BulkOverrideSource,
    val effectiveDnsServer: String?,
    val dnsSource: BulkOverrideSource,
    val addressFamily: DnsAddressFamily,
    val warnings: List<BulkPlanWarning>,
)

/**
 * Pure pre-run planner for Bulk Actions configurations.
 *
 * Parses each command into a [BulkPlannedStep] with secret masking, `--preset`
 * expansion preview, override precedence resolution (`COMMAND_FLAG > BULK_CONFIG >
 * APP_SETTINGS > SYSTEM`), and non-blocking inline warnings.
 */
object BulkPlanBuilder {

    private val NON_NETWORK_TOOLS = setOf("sleep", "comment", "device-info")

    fun buildPlan(
        config: BulkConfig,
        presetCatalog: PresetCatalog? = null,
        appDnsServer: String = "",
        appIpv6: Boolean = false,
        appIpv4: Boolean = false,
        hasRoutableIpv6: Boolean = true,
        appTimeoutMs: Long = 30_000L,
    ): List<BulkPlannedStep> {
        val cleanBulkDns = config.dnsServer?.trim()?.ifEmpty { null }
        val cleanAppDns = appDnsServer.trim().ifEmpty { null }

        return config.commands.entries.map { (key, rawCmd) ->
            val trimmed = rawCmd.trim()
            val maskedRaw = SensitiveHeaderHelper.maskCurlCommand(trimmed)
            val rawTokens = tokenizeSafe(trimmed)
            val firstToken = rawTokens.firstOrNull()?.lowercase(Locale.US).orEmpty()
            val toolKeyword = if (firstToken == "ping6") "ping" else firstToken
            val presetId = extractPresetId(rawTokens)
            val warnings = mutableListOf<BulkPlanWarning>()

            var expandedCommandMasked: String? = null
            var effectiveCmdForInspection = trimmed

            if (presetId != null) {
                if (presetCatalog == null) {
                    warnings.add(
                        BulkPlanWarning(
                            code = BulkPlanWarningCode.MISSING_PRESET,
                            detail = "Preset '$presetId' could not be resolved (no preset catalog available)",
                        )
                    )
                } else {
                    when (val expansion = BulkPresetExpander.expand(trimmed, presetCatalog)) {
                        is BulkPresetExpansionResult.Expanded -> {
                            effectiveCmdForInspection = expansion.expandedCommand
                            expandedCommandMasked =
                                SensitiveHeaderHelper.maskCurlCommand(expansion.expandedCommand)
                        }
                        is BulkPresetExpansionResult.Error -> {
                            warnings.add(
                                BulkPlanWarning(
                                    code = BulkPlanWarningCode.MISSING_PRESET,
                                    detail = expansion.errorMessage,
                                )
                            )
                        }
                        is BulkPresetExpansionResult.Unchanged -> Unit
                    }
                }
            }

            val effectiveTokens = tokenizeSafe(effectiveCmdForInspection)
            val target = extractTarget(firstToken, effectiveTokens)

            // Timeout precedence: COMMAND_FLAG > BULK_CONFIG > APP_SETTINGS
            val cmdTimeoutMs = BulkConfigParser.extractCommandTimeout(effectiveCmdForInspection)
            val (effectiveTimeoutMs, timeoutSource) = when {
                cmdTimeoutMs != null -> cmdTimeoutMs to BulkOverrideSource.COMMAND_FLAG
                config.timeoutMs != null -> config.timeoutMs to BulkOverrideSource.BULK_CONFIG
                else -> appTimeoutMs to BulkOverrideSource.APP_SETTINGS
            }

            // DNS precedence: COMMAND_FLAG > BULK_CONFIG > APP_SETTINGS > SYSTEM
            val cmdDns = extractDnsOverride(firstToken, effectiveTokens)
            val (effectiveDnsServer, dnsSource) = when {
                cmdDns != null -> cmdDns to BulkOverrideSource.COMMAND_FLAG
                cleanBulkDns != null -> cleanBulkDns to BulkOverrideSource.BULK_CONFIG
                cleanAppDns != null -> cleanAppDns to BulkOverrideSource.APP_SETTINGS
                else -> null to BulkOverrideSource.SYSTEM
            }

            // Address family resolution
            val addressFamily = resolveAddressFamily(
                firstToken = firstToken,
                tokens = effectiveTokens,
                appIpv6 = appIpv6,
                appIpv4 = appIpv4,
            )

            if (addressFamily == DnsAddressFamily.IPV6_ONLY &&
                !hasRoutableIpv6 &&
                toolKeyword !in NON_NETWORK_TOOLS
            ) {
                warnings.add(
                    BulkPlanWarning(
                        code = BulkPlanWarningCode.IPV6_WITHOUT_ROUTABLE_NETWORK,
                        detail = "Step targets IPv6, but the device has no routable IPv6 network",
                    )
                )
            }

            if (toolKeyword == "curl" && hasInsecureTlsFlag(effectiveTokens)) {
                warnings.add(
                    BulkPlanWarning(
                        code = BulkPlanWarningCode.INSECURE_TLS_K,
                        detail = "TLS certificate verification is disabled (-k / --insecure)",
                    )
                )
            }

            BulkPlannedStep(
                key = key,
                toolKeyword = toolKeyword,
                target = target,
                maskedRawCommand = maskedRaw,
                expandedCommand = expandedCommandMasked,
                presetId = presetId,
                effectiveTimeoutMs = effectiveTimeoutMs,
                timeoutSource = timeoutSource,
                effectiveDnsServer = effectiveDnsServer,
                dnsSource = dnsSource,
                addressFamily = addressFamily,
                warnings = warnings.toList(),
            )
        }
    }

    private fun tokenizeSafe(cmd: String): List<String> =
        try {
            BulkCurlCommandParser.tokenize(cmd)
        } catch (_: IllegalArgumentException) {
            cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        }

    private fun extractPresetId(tokens: List<String>): String? {
        if (tokens.isEmpty() || tokens[0].equals("comment", ignoreCase = true)) return null
        var i = 1
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok == "--preset" -> {
                    val next = tokens.getOrNull(i + 1)?.trim()
                    if (!next.isNullOrEmpty() && !next.startsWith("-")) return next
                }
                tok.startsWith("--preset=") -> {
                    val value = tok.substringAfter('=').trim()
                    if (value.isNotEmpty()) return value
                }
            }
            i++
        }
        return null
    }

    private fun extractDnsOverride(firstToken: String, tokens: List<String>): String? {
        if (firstToken == "comment") return null
        var i = 1
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok == "--dns-server" && i + 1 < tokens.size -> {
                    return tokens[i + 1].trim().ifEmpty { null }
                }
                tok.startsWith("--dns-server=") -> {
                    return tok.substringAfter('=').trim().ifEmpty { null }
                }
                firstToken == "dig" && tok.startsWith("@") && tok.length > 1 -> {
                    return tok.substring(1).trim().ifEmpty { null }
                }
            }
            i++
        }
        return null
    }

    private fun resolveAddressFamily(
        firstToken: String,
        tokens: List<String>,
        appIpv6: Boolean,
        appIpv4: Boolean,
    ): DnsAddressFamily {
        if (firstToken == "comment") return DnsAddressFamily.SYSTEM
        val hasIpv6Flag = firstToken == "ping6" || tokens.drop(1).any { it == "--ipv6" }
        val hasIpv4Flag = tokens.drop(1).any { it == "--ipv4" }
        return when {
            hasIpv4Flag -> DnsAddressFamily.IPV4_ONLY
            hasIpv6Flag -> DnsAddressFamily.IPV6_ONLY
            appIpv6 -> DnsAddressFamily.IPV6_ONLY
            appIpv4 -> DnsAddressFamily.IPV4_ONLY
            else -> DnsAddressFamily.SYSTEM
        }
    }

    private fun hasInsecureTlsFlag(tokens: List<String>): Boolean {
        var i = 1
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok == "--" -> return false
                tok == "--secure" -> return false
                tok == "-k" || tok == "--insecure" -> return true
                tok == "-H" || tok == "--header" ||
                    tok == "-A" || tok == "--user-agent" ||
                    tok == "-X" || tok == "--request" ||
                    tok == "-m" || tok == "--max-time" ||
                    tok == "--resolve" || tok == "--dns-server" ||
                    tok == "--preset" -> i++
                tok.startsWith("-") && !tok.startsWith("--") && tok.length > 2 -> {
                    if ('k' in tok.substring(1)) return true
                }
            }
            i++
        }
        return false
    }

    private fun extractTarget(firstToken: String, tokens: List<String>): String {
        if (tokens.size <= 1) return ""
        return when (firstToken) {
            "comment" -> tokens.drop(1).joinToString(" ")
            "sleep" -> tokens.getOrNull(1).orEmpty()
            "device-info" -> ""
            "lan-scan" -> extractLastPositional(tokens, valueFlags = setOf("-t", "--dns-server", "--preset", "--range"))
            "google-timesync" -> extractLastPositional(tokens, valueFlags = setOf("-t", "--dns-server", "--preset"))
            "dig" -> extractLastPositional(
                tokens,
                valueFlags = setOf("-t", "--type", "--types", "--dns-server", "--preset"),
                skipAtTokens = true,
            )
            "curl" -> extractLastPositional(
                tokens,
                valueFlags = setOf(
                    "-H", "--header",
                    "-A", "--user-agent",
                    "-X", "--request",
                    "-m", "--max-time",
                    "--resolve", "--dns-server", "--preset",
                ),
            )
            "port-scan" -> extractLastPositional(
                tokens,
                valueFlags = setOf("-p", "--ports", "-t", "--dns-server", "--preset"),
            )
            "checkcert" -> extractLastPositional(
                tokens,
                valueFlags = setOf("-p", "-t", "--dns-server", "--preset"),
            )
            "ntp" -> extractLastPositional(
                tokens,
                valueFlags = setOf("-p", "--port", "-t", "--dns-server", "--preset"),
            )
            "tracert" -> extractLastPositional(
                tokens,
                valueFlags = setOf("-m", "--max-hops", "-t", "--dns-server", "--preset"),
            )
            "ping", "ping6" -> extractLastPositional(
                tokens,
                valueFlags = PING_VALUE_FLAGS + setOf("--dns-server", "--preset"),
            )
            else -> extractLastPositional(tokens, valueFlags = setOf("--dns-server", "--preset"))
        }
    }

    private fun extractLastPositional(
        tokens: List<String>,
        valueFlags: Set<String>,
        skipAtTokens: Boolean = false,
    ): String {
        var lastPositional = ""
        var afterDoubleDash = false
        var i = 1
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                afterDoubleDash -> lastPositional = tok
                tok == "--" -> afterDoubleDash = true
                tok in valueFlags -> i++
                tok.startsWith("--") && '=' in tok -> Unit
                tok.startsWith("-") && tok != "-" -> Unit
                skipAtTokens && tok.startsWith("@") -> Unit
                else -> lastPositional = tok
            }
            i++
        }
        return lastPositional
    }
}
