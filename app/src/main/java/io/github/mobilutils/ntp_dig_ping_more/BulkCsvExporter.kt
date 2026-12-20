package io.github.mobilutils.ntp_dig_ping_more

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin 16-column RFC-4180 semicolon-delimited CSV exporter for Bulk Actions results.
 *
 * Design invariants:
 *  - Delimiter: `;` with strict RFC-4180 quoting (`"..."`, embedded `"` doubled to `""`).
 *  - Line layout: UTF-8 (no BOM), `\n` line endings, **1 physical line = 1 command**
 *    (internal newlines in `tool_full_output` are encoded as literal two-character `\n`).
 *  - Redaction: every column is sanitized via [SensitiveHeaderHelper] using 100% ASCII
 *    `[REDACTED]` (`SensitiveHeaderHelper.JSON_MASK`), eliminating UTF-8 bullet mojibake.
 *  - Spreadsheet safety: untrusted external values (`returned_string`, `tool_full_output`,
 *    and external `hostname` values) starting with spreadsheet formula triggers
 *    (`=`, `+`, `@`, `\t`, `\r`) are prefixed with `'`, while signed numeric offsets (`-5`)
 *    and CLI flags remain untouched.
 */
object BulkCsvExporter {

    const val DELIMITER = ';'

    const val HEADER =
        "time;step_name;tool;hostname;resolved_ip;port;protocol;network_type;" +
            "result;error_states;time_to_run_ms;returned_string;tool_parameters;" +
            "tool_command_invocation;tool_full_output;global_params"

    private const val TIME_PATTERN = "yyyy-MM-dd HH:mm:ss"

    private val RESOLVED_TRACE_REGEX = Regex("""Resolved\s+\S+\s*->\s*(\S+)""")
    private val RESOLVED_IP_LINE_REGEX = Regex("""Resolved IP:\s*(\S+)""")
    private val DIG_SERVER_LINE_REGEX = Regex(""";;\s*SERVER:\s*(\S+)""")
    private val HTTP_CODE_REGEX = Regex("""\bHTTP\s+(\d{3})\b""")

    /**
     * Exports [results] to the canonical 16-column `;`-delimited CSV string.
     *
     * @param results         Ordered list of executed [BulkCommandResult]s.
     * @param fallbackClockMs Timestamp used when a legacy fixture has `executedAtMs == 0L`.
     * @param timeZone        Timezone for formatting `time` (defaults to JVM local timezone).
     */
    fun export(
        results: List<BulkCommandResult>,
        fallbackClockMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val dateFmt = SimpleDateFormat(TIME_PATTERN, Locale.US).apply {
            this.timeZone = timeZone
        }
        val rows = ArrayList<String>(results.size + 1)
        rows.add(HEADER)
        for (result in results) {
            rows.add(formatRow(result, dateFmt, fallbackClockMs))
        }
        return rows.joinToString("\n")
    }

    private fun formatRow(
        result: BulkCommandResult,
        dateFmt: SimpleDateFormat,
        fallbackClockMs: Long,
    ): String {
        val t = result.telemetry
        val tsMs = if (result.executedAtMs > 0L) result.executedAtMs else fallbackClockMs
        val time = dateFmt.format(Date(tsMs))
        val stepName = sanitizeSingleLine(result.commandName)

        val fallback = if (t == null) inferFallbackTelemetry(result) else null

        val tool = sanitizeSingleLine(t?.tool ?: fallback!!.tool)
        val rawHostname = sanitizeSingleLine(t?.hostname ?: fallback!!.hostname)
        val hostname = neutralizeFormulaTrigger(rawHostname)
        val resolvedIp = sanitizeSingleLine(t?.resolvedIp ?: fallback!!.resolvedIp)
        val port = sanitizeSingleLine(t?.port ?: fallback!!.port)
        val protocol = sanitizeSingleLine((t?.protocol ?: fallback!!.protocol)?.csvLabel.orEmpty())
        val networkType = sanitizeSingleLine(t?.networkType ?: fallback!!.networkType)
        val verdict = verdictOf(result)

        val errorStateList = when (result) {
            is BulkCommandSuccess, is BulkCommandComment -> emptyList()
            else -> (t?.errorStates?.takeIf { it.isNotEmpty() } ?: fallback?.errorStates ?: inferErrorStates(result))
                .distinct()
        }
        val errorStates = sanitizeSingleLine(errorStateList.joinToString("|"))

        val durationMs = result.durationMs.coerceAtLeast(0L).toString()

        val rawReturned = sanitizeSingleLine(
            t?.returnedSummary?.takeIf { it.isNotBlank() }
                ?: fallback?.returnedSummary
                ?: inferReturnedSummary(result)
        )
        val returnedString = neutralizeFormulaTrigger(rawReturned)

        val toolParameters = sanitizeSingleLine(
            t?.toolParameters ?: fallback!!.toolParameters
        )
        val invokedCmd = sanitizeSingleLine(
            t?.invokedCommand?.takeIf { it.isNotBlank() } ?: result.command
        )
        val rawFullOutput = buildFullOutputSingleLine(result)
        val fullOutput = neutralizeFormulaTrigger(rawFullOutput)

        val globalParamsList = (t?.appliedGlobalParams ?: fallback!!.appliedGlobalParams)
            .filter { it.isNotBlank() }
            .distinct()
        val globalParams = sanitizeSingleLine(globalParamsList.joinToString(","))

        val fields = listOf(
            time,
            stepName,
            tool,
            hostname,
            resolvedIp,
            port,
            protocol,
            networkType,
            verdict,
            errorStates,
            durationMs,
            returnedString,
            toolParameters,
            invokedCmd,
            fullOutput,
            globalParams,
        )
        return fields.joinToString(DELIMITER.toString()) { quoteField(it) }
    }

    internal fun verdictOf(result: BulkCommandResult): String = when (result) {
        is BulkCommandSuccess -> "OK"
        is BulkCommandWarning -> "WARNING"
        is BulkCommandClosed -> "CLOSED"
        is BulkCommandError -> "ERROR"
        is BulkCommandTimeout -> "ERROR"
        is BulkCommandCancelled -> "CANCELLED"
        is BulkCommandComment -> "INFO"
    }

    /**
     * Quotes [field] per RFC-4180 using `;` as delimiter: wraps in `"..."` and doubles
     * internal `"` to `""` when the value contains `;`, `"`, `\n`, `\r`, or leading/trailing whitespace.
     */
    internal fun quoteField(field: String): String {
        val needsQuoting = field.any { it == DELIMITER || it == '"' || it == '\n' || it == '\r' } ||
            (field.isNotEmpty() && (field.first().isWhitespace() || field.last().isWhitespace()))
        if (!needsQuoting) return field
        return "\"${field.replace("\"", "\"\"")}\""
    }

    /**
     * Prefixes untrusted spreadsheet formula trigger characters (`=`, `+`, `@`, `\t`, `\r`)
     * with `'` while preserving signed numeric offsets (`-5`) and CLI flags (`-c 4`).
     */
    internal fun neutralizeFormulaTrigger(value: String): String {
        if (value.isEmpty()) return value
        return when (value[0]) {
            '=', '+', '@', '\t', '\r' -> "'$value"
            else -> value
        }
    }

    private val RAW_HEADER_LINE_REGEX = Regex("""^\s*[A-Za-z0-9_-]+\s*:""")
    private val CURL_VERBOSE_HEADER_LINE_REGEX = Regex("""^(\s*[<>]\s+)([A-Za-z0-9_-]+\s*:.*)$""")
    private val CURL_HEADER_FLAG_REGEX = Regex("""(^|\s)(-H|--header)(?=\s|=|["']|[A-Za-z0-9_-]+:)""")

    /**
     * Redacts sensitive headers and curl `-H` secrets using 100% ASCII `[REDACTED]`,
     * replacing any pre-existing UTF-8 bullet masks (`••••••`).
     */
    internal fun redactTextAscii(raw: String): String {
        if (raw.isEmpty()) return raw
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        return normalized.split('\n').joinToString("\n") { line ->
            val asciiBullets = line.replace(SensitiveHeaderHelper.MASK, SensitiveHeaderHelper.JSON_MASK)
            val curlMasked = SensitiveHeaderHelper.maskCurlCommandInText(
                asciiBullets,
                mask = SensitiveHeaderHelper.JSON_MASK,
            )
            val flagMasked = if (
                curlMasked == asciiBullets &&
                CURL_HEADER_FLAG_REGEX.containsMatchIn(curlMasked)
            ) {
                SensitiveHeaderHelper.maskCurlCommand(
                    "curl $curlMasked",
                    mask = SensitiveHeaderHelper.JSON_MASK,
                ).removePrefix("curl ")
            } else {
                curlMasked
            }
            // Apply raw Name: value header masking to plain header lines and curl -v `> ` / `< ` header lines
            // (preserving curl command / flag lines where non-secret flags follow `-H`)
            val verboseMatch = CURL_VERBOSE_HEADER_LINE_REGEX.matchEntire(flagMasked)
            when {
                verboseMatch != null -> verboseMatch.groupValues[1] + SensitiveHeaderHelper.maskRawHeaders(
                    verboseMatch.groupValues[2],
                    mask = SensitiveHeaderHelper.JSON_MASK,
                )
                RAW_HEADER_LINE_REGEX.containsMatchIn(flagMasked) -> SensitiveHeaderHelper.maskRawHeaders(
                    flagMasked,
                    mask = SensitiveHeaderHelper.JSON_MASK,
                )
                else -> flagMasked
            }
        }
    }

    private fun sanitizeSingleLine(raw: String): String {
        if (raw.isEmpty()) return ""
        return redactTextAscii(raw)
            .replace("\n", " ")
            .trim()
    }

    private fun buildFullOutputSingleLine(result: BulkCommandResult): String {
        val rawLines: List<String> = when (result) {
            is BulkCommandSuccess -> result.outputLines
            is BulkCommandWarning -> result.outputLines
            is BulkCommandClosed -> result.outputLines
            is BulkCommandError -> result.errorMessage.replace("\r\n", "\n").replace('\r', '\n').split('\n')
            is BulkCommandTimeout -> listOf("TIMEOUT")
            is BulkCommandCancelled -> listOf("CANCELLED")
            is BulkCommandComment -> listOf(result.comment)
        }
        if (rawLines.isEmpty()) return ""
        return rawLines
            .flatMap { line ->
                redactTextAscii(line).split('\n')
            }
            .joinToString("\\n")
    }

    // ── Legacy / fallback telemetry extraction (when telemetry == null) ──────

    private fun inferFallbackTelemetry(result: BulkCommandResult): BulkCommandTelemetry {
        if (result is BulkCommandComment) {
            return BulkCommandTelemetry(
                tool = "comment",
                protocol = BulkProtocol.LOCAL,
                errorStates = emptyList(),
                returnedSummary = result.comment,
                invokedCommand = result.command,
            )
        }

        val cmd = result.command.trim()
        val tool = BulkActionsRepository.detectCanonicalTool(cmd)
        val outputLines = when (result) {
            is BulkCommandSuccess -> result.outputLines
            is BulkCommandWarning -> result.outputLines
            is BulkCommandClosed -> result.outputLines
            is BulkCommandError -> listOf(result.errorMessage)
            is BulkCommandTimeout, is BulkCommandCancelled, is BulkCommandComment -> emptyList()
        }

        var hostname = ""
        var port = ""
        var protocol: BulkProtocol? = null
        var toolParams = ""
        var resolvedIp = extractResolvedIpFromOutput(outputLines)

        when (tool) {
            "ping" -> {
                val parts = cmd.split(Regex("\\s+")).filter { it.isNotEmpty() }
                val rawHost = extractPingHost(parts)
                hostname = rawHost.orEmpty()
                protocol = if (result.isIpv6 || cmd.startsWith("ping6", ignoreCase = true)) {
                    BulkProtocol.ICMPV6
                } else {
                    BulkProtocol.ICMP
                }
                toolParams = BulkActionsRepository.extractToolParametersForPing(parts, rawHost)
                if (resolvedIp.isEmpty()) {
                    resolvedIp = BulkActionsRepository.parsePingOutputMetrics(outputLines).resolvedIp.orEmpty()
                }
            }
            "dig" -> {
                val parsed = BulkActionsRepository.parseDigCommandFull(cmd)
                if (parsed is BulkActionsRepository.Companion.DigCommandParseResult.Success) {
                    hostname = parsed.fqdn
                    val (srvHost, srvPort) = BulkActionsRepository.parseDnsServerHostPort(parsed.server)
                    if (resolvedIp.isEmpty()) resolvedIp = srvHost
                    port = srvPort
                    toolParams = BulkActionsRepository.extractToolParametersForDig(cmd, parsed.fqdn)
                } else {
                    port = "53"
                }
                protocol = BulkProtocol.DNS_UDP
            }
            "ntp" -> {
                val parsed = BulkActionsRepository.parseNtpCommand(cmd)
                if (parsed is BulkActionsRepository.Companion.NtpCommandParseResult.Success) {
                    hostname = parsed.server
                    port = parsed.port.toString()
                    toolParams = BulkActionsRepository.extractToolParametersExcludingHost(cmd, parsed.server)
                } else {
                    port = "123"
                }
                protocol = BulkProtocol.UDP
            }
            "port-scan" -> {
                val parsed = BulkActionsRepository.parsePortScanCommand(cmd)
                if (parsed is BulkActionsRepository.Companion.PortScanCommandParseResult.Success) {
                    hostname = parsed.host
                    port = parsed.canonicalPortsSpec
                    protocol = if (parsed.protocol == PortScannerProtocol.UDP) BulkProtocol.UDP else BulkProtocol.TCP
                    toolParams = BulkActionsRepository.extractToolParametersExcludingHost(cmd, parsed.host)
                } else {
                    protocol = BulkProtocol.TCP
                }
            }
            "checkcert" -> {
                val parts = cmd.split(Regex("\\s+")).filter { it.isNotEmpty() }
                val portIdx = parts.indexOf("-p")
                port = (if (portIdx >= 0) parts.getOrNull(portIdx + 1)?.toIntOrNull() else null)?.toString() ?: "443"
                val host = extractSimpleHost(parts, setOf("-p", "-t", "--dns-server"))
                hostname = host.orEmpty()
                protocol = BulkProtocol.TLS
                toolParams = if (host != null) BulkActionsRepository.extractToolParametersExcludingHost(cmd, host) else ""
            }
            "curl" -> {
                val parsed = BulkCurlCommandParser.parse(cmd, defaultMaxTimeSec = 30)
                if (parsed is BulkCurlParseResult.Success) {
                    hostname = parsed.request.host
                    port = (parsed.request.port ?: if (parsed.request.https) 443 else 80).toString()
                    protocol = if (parsed.request.https) BulkProtocol.HTTPS else BulkProtocol.HTTP
                    toolParams = BulkActionsRepository.extractToolParametersForCurl(cmd, parsed.request.path)
                } else {
                    protocol = BulkProtocol.HTTPS
                    toolParams = BulkActionsRepository.extractToolParametersForCurl(cmd)
                }
            }
            "tracert" -> {
                val parsed = BulkActionsRepository.parseTracertCommand(cmd)
                if (parsed is BulkActionsRepository.Companion.TracertCommandParseResult.Success) {
                    hostname = parsed.host
                    toolParams = BulkActionsRepository.extractToolParametersExcludingHost(cmd, parsed.host)
                }
                protocol = if (result.isIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP
            }
            "google-timesync" -> {
                val parts = cmd.split(Regex("\\s+")).filter { it.isNotEmpty() }
                val url = parts.drop(1).firstOrNull {
                    it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                } ?: GoogleTimeSyncRepository.DEFAULT_URL
                val ep = BulkActionsRepository.parseUrlEndpoint(url)
                hostname = ep.host
                port = ep.port.toString()
                protocol = ep.protocol
                toolParams = BulkActionsRepository.extractToolParametersExcludingHost(cmd, url)
            }
            "lan-scan" -> {
                protocol = BulkProtocol.ARP_ICMP
                toolParams = BulkActionsRepository.extractRawFlags(cmd.split(Regex("\\s+")).filter { it.isNotEmpty() })
            }
            "device-info", "sleep" -> {
                protocol = BulkProtocol.LOCAL
                toolParams = cmd.split(Regex("\\s+")).drop(1).joinToString(" ")
            }
            else -> {
                protocol = BulkProtocol.LOCAL
                toolParams = cmd.split(Regex("\\s+")).drop(1).joinToString(" ")
            }
        }

        if (resolvedIp.isEmpty() && result.isProxyfied) {
            resolvedIp = "via-proxy"
        }

        val globalParams = BulkActionsRepository.buildGlobalParamsList(
            isIpv6 = result.isIpv6,
            isForcedIpv4 = result.isForcedIpv4,
            isProxyfied = result.isProxyfied,
        )

        return BulkCommandTelemetry(
            tool = tool,
            hostname = hostname,
            resolvedIp = resolvedIp,
            port = port,
            protocol = protocol,
            networkType = "",
            errorStates = inferErrorStates(result),
            returnedSummary = inferReturnedSummary(result),
            toolParameters = toolParams,
            invokedCommand = cmd,
            appliedGlobalParams = globalParams,
        )
    }

    private fun extractPingHost(parts: List<String>): String? {
        val valueFlags = setOf(
            "-c", "-t", "-W", "-i", "-I", "-D", "-S", "-p", "-f",
            "-q", "-C", "-N", "-R", "-r", "-l", "-L", "-M", "-n", "-O", "-s", "-T", "-v", "--dns-server",
        )
        var i = 1
        while (i < parts.size) {
            val tok = parts[i]
            if (tok in valueFlags && i + 1 < parts.size) i += 2
            else if (tok.startsWith("-")) i++
            else return tok
        }
        return null
    }

    private fun extractSimpleHost(parts: List<String>, valueFlags: Set<String>): String? {
        var i = 1
        while (i < parts.size) {
            val tok = parts[i]
            if (tok in valueFlags && i + 1 < parts.size) i += 2
            else if (tok.startsWith("-")) i++
            else return tok
        }
        return null
    }

    private fun extractResolvedIpFromOutput(lines: List<String>): String {
        for (line in lines) {
            RESOLVED_IP_LINE_REGEX.find(line)?.groupValues?.get(1)?.let { return it }
            RESOLVED_TRACE_REGEX.find(line)?.groupValues?.get(1)?.let { return it }
            DIG_SERVER_LINE_REGEX.find(line)?.groupValues?.get(1)?.let { srv ->
                return BulkActionsRepository.parseDnsServerHostPort(srv).first
            }
        }
        return ""
    }

    private fun inferErrorStates(result: BulkCommandResult): List<String> = when (result) {
        is BulkCommandSuccess, is BulkCommandComment -> emptyList()
        is BulkCommandClosed -> listOf(BulkErrorState.ALL_PORTS_CLOSED.name)
        is BulkCommandTimeout -> listOf(BulkErrorState.COMMAND_TIMEOUT.name)
        is BulkCommandCancelled -> listOf(BulkErrorState.CANCELLED.name)
        is BulkCommandWarning -> {
            val joined = result.outputLines.joinToString("\n")
            buildList {
                if (joined.contains("UNTRUSTED", ignoreCase = true)) add(BulkErrorState.CERT_UNTRUSTED.name)
                if (joined.contains("CERT EXPIRED", ignoreCase = true) || joined.contains("Expired:", ignoreCase = true)) {
                    add(BulkErrorState.CERT_EXPIRED.name)
                }
                if (joined.contains("EXPIRING SOON", ignoreCase = true)) add(BulkErrorState.CERT_EXPIRING_SOON.name)
                if (joined.contains("TLS", ignoreCase = true) && joined.contains("-k", ignoreCase = true)) {
                    add(BulkErrorState.TLS_BYPASSED_INSECURE.name)
                }
                if (joined.contains("--secure", ignoreCase = true) && joined.contains("http://", ignoreCase = true)) {
                    add(BulkErrorState.SCHEME_CONFLICT_HTTP.name)
                }
                HTTP_CODE_REGEX.find(joined)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it >= 400 }?.let {
                    add(BulkErrorState.httpCode(it))
                }
                if (joined.contains("NO RECORDS FOUND", ignoreCase = true) || joined.contains("NODATA", ignoreCase = true)) {
                    add(BulkErrorState.NODATA.name)
                }
                if (joined.contains("PARTIAL PACKET LOSS", ignoreCase = true)) add(BulkErrorState.PACKET_LOSS_PARTIAL.name)
                if (joined.contains("Destination reached: false", ignoreCase = true) ||
                    joined.contains("MAX HOPS", ignoreCase = true)
                ) {
                    add(BulkErrorState.MAX_HOPS_UNREACHED.name)
                }
            }
        }
        is BulkCommandError -> {
            val msg = result.errorMessage
            val code = when {
                msg.contains("Unknown command", ignoreCase = true) -> BulkErrorState.UNKNOWN_COMMAND
                msg.contains("preset", ignoreCase = true) && msg.contains("not found", ignoreCase = true) ->
                    BulkErrorState.PRESET_NOT_FOUND
                msg.contains("No active WiFi", ignoreCase = true) -> BulkErrorState.NO_WIFI
                msg.contains("NO NETWORK", ignoreCase = true) -> BulkErrorState.NO_NETWORK
                msg.contains("Usage:", ignoreCase = true) ||
                    msg.contains("Invalid ", ignoreCase = true) ||
                    msg.contains("Missing ", ignoreCase = true) ||
                    msg.contains("Unsupported ", ignoreCase = true) ||
                    msg.contains("Cannot combine", ignoreCase = true) -> BulkErrorState.INVALID_ARGS
                else -> BulkActionsRepository.classifyGenericNetworkError(msg)
            }
            listOf(code.name)
        }
    }

    private fun inferReturnedSummary(result: BulkCommandResult): String = when (result) {
        is BulkCommandComment -> result.comment
        is BulkCommandTimeout -> "Command timed out"
        is BulkCommandCancelled -> "Cancelled by user"
        is BulkCommandError -> result.errorMessage.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        is BulkCommandSuccess, is BulkCommandWarning, is BulkCommandClosed -> {
            val lines = when (result) {
                is BulkCommandSuccess -> result.outputLines
                is BulkCommandWarning -> result.outputLines
                is BulkCommandClosed -> result.outputLines
                else -> emptyList()
            }
            lines.firstOrNull { line ->
                val trimmed = line.trim()
                trimmed.isNotEmpty() &&
                    !trimmed.startsWith("[") &&
                    !trimmed.startsWith(";; SERVER:") &&
                    !trimmed.startsWith(";; QUESTION:")
            }?.trim()
                ?: lines.firstOrNull { it.contains("Status:", ignoreCase = true) }?.substringAfter("Status:")?.trim()
                ?: lines.lastOrNull()?.trim().orEmpty()
        }
    }
}
