package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import java.util.Locale

enum class BulkComparisonStatus {
    SUCCESS,
    WARNING,
    CLOSED,
    ERROR,
    TIMEOUT,
    CANCELLED,
}

data class BulkComparisonColumn(
    val header: String,
    val alignEnd: Boolean = false,
)

data class BulkComparisonRow(
    val stepName: String,
    val status: BulkComparisonStatus,
    val cells: List<String>,
)

data class BulkComparisonTable(
    val feature: PresetFeature,
    val title: String,
    val columns: List<BulkComparisonColumn>,
    val rows: List<BulkComparisonRow>,
)

/**
 * Extracts structured side-by-side comparison tables from [BulkCommandResult] lists
 * whenever two or more action commands belong to the same [PresetFeature] tool.
 */
object BulkComparisonBuilder {

    private val PING_VALUE_FLAGS = setOf(
        "-c", "-t", "-W", "-i", "-I", "-D", "-S", "-p", "-f",
        "-q", "-C", "-N", "-R", "-r", "-l", "-L", "-M", "-n", "-O", "-s", "-T", "-v",
    )

    private val NTP_OFFSET_REGEX = Regex("""Clock Offset:\s*([+-]?\d+(?:\.\d+)?)\s*ms""")
    private val NTP_RTT_REGEX = Regex("""Round-Trip:\s*([+-]?\d+(?:\.\d+)?)\s*ms""")
    private val PING_LOSS_REGEX = Regex("""(\d+(?:\.\d+)?)%\s+packet loss""")
    private val PING_RTT_SUMMARY_REGEX =
        Regex("""(?:rtt|round-trip)\s+min/avg/max(?:/[a-z]+)?\s*=\s*([\d.]+)/([\d.]+)/([\d.]+)""")
    private val PING_SINGLE_TIME_REGEX = Regex("""time[=<]([\d.]+)\s*ms""")
    private val CERT_DAYS_REGEX = Regex("""Days until expiry:\s*(-?\d+)""")
    private val CERT_SUBJECT_REGEX = Regex("""Subject:\s*CN=([^\r\n]+)""")
    private val CURL_HTTP_REGEX = Regex("""\bHTTP\s+(\d{3})\b""")
    private val TRACERT_SUMMARY_REGEX =
        Regex("""Reachable hops:\s*(\d+),\s*Destination reached:\s*(true|false)""", RegexOption.IGNORE_CASE)

    fun buildTables(results: List<BulkCommandResult>): List<BulkComparisonTable> {
        val grouped = linkedMapOf<PresetFeature, MutableList<BulkCommandResult>>()
        results.forEach { result ->
            if (result is BulkCommandComment) return@forEach
            val feature = detectFeature(result.command) ?: return@forEach
            grouped.getOrPut(feature) { mutableListOf() }.add(result)
        }

        return PresetFeature.entries.mapNotNull { feature ->
            val items = grouped[feature] ?: return@mapNotNull null
            if (items.size < 2) return@mapNotNull null
            buildTableForFeature(feature, items)
        }
    }

    fun formatTextTables(tables: List<BulkComparisonTable>): List<String> {
        if (tables.isEmpty()) return emptyList()
        val lines = mutableListOf<String>()
        tables.forEach { table ->
            lines.add("── COMPARISON (${table.title.uppercase(Locale.US)}) ─────────────────────────")
            lines.add("")
            val widths = IntArray(table.columns.size) { colIdx ->
                val headerLen = table.columns[colIdx].header.length
                val maxCellLen = table.rows.maxOfOrNull { row ->
                    row.cells.getOrElse(colIdx) { "-" }.length
                } ?: 0
                maxOf(headerLen, maxCellLen)
            }

            fun border(left: String, mid: String, right: String): String =
                widths.joinToString(separator = mid, prefix = "    $left", postfix = right) { w ->
                    "─".repeat(w + 2)
                }

            fun formatRow(cells: List<String>, alignEndOverrides: List<Boolean>? = null): String =
                widths.indices.joinToString(separator = "│", prefix = "    │", postfix = "│") { idx ->
                    val cell = cells.getOrElse(idx) { "-" }
                    val alignEnd = alignEndOverrides?.getOrElse(idx) { false } ?: table.columns[idx].alignEnd
                    val padded = if (alignEnd) cell.padStart(widths[idx]) else cell.padEnd(widths[idx])
                    " $padded "
                }

            lines.add(border("┌", "┬", "┐"))
            lines.add(formatRow(table.columns.map { it.header }, List(table.columns.size) { false }))
            lines.add(border("├", "┼", "┤"))
            table.rows.forEach { row ->
                lines.add(formatRow(row.cells))
            }
            lines.add(border("└", "┴", "┘"))
            lines.add("")
        }
        return lines
    }

    private fun detectFeature(command: String): PresetFeature? {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return null
        val firstToken = runCatching { BulkCurlCommandParser.tokenize(trimmed).firstOrNull() }
            .getOrNull()
            ?: trimmed.split(Regex("\\s+"), limit = 2).firstOrNull()
            ?: return null
        if (firstToken.equals("ping6", ignoreCase = true)) return PresetFeature.PING
        return PresetFeature.fromKey(firstToken)
    }

    private fun buildTableForFeature(
        feature: PresetFeature,
        items: List<BulkCommandResult>,
    ): BulkComparisonTable {
        val columns = when (feature) {
            PresetFeature.NTP -> listOf(
                BulkComparisonColumn("Step"),
                BulkComparisonColumn("Target"),
                BulkComparisonColumn("Status"),
                BulkComparisonColumn("Offset (ms)", alignEnd = true),
                BulkComparisonColumn("RTT (ms)", alignEnd = true),
            )
            PresetFeature.PING -> listOf(
                BulkComparisonColumn("Step"),
                BulkComparisonColumn("Target"),
                BulkComparisonColumn("Status"),
                BulkComparisonColumn("Loss", alignEnd = true),
                BulkComparisonColumn("Min/Avg/Max (ms)", alignEnd = true),
            )
            PresetFeature.HTTPS_CERT -> listOf(
                BulkComparisonColumn("Step"),
                BulkComparisonColumn("Target"),
                BulkComparisonColumn("Status"),
                BulkComparisonColumn("Days Left", alignEnd = true),
                BulkComparisonColumn("Subject CN"),
            )
            PresetFeature.CURL -> listOf(
                BulkComparisonColumn("Step"),
                BulkComparisonColumn("Target"),
                BulkComparisonColumn("Status"),
                BulkComparisonColumn("HTTP", alignEnd = true),
                BulkComparisonColumn("Duration (ms)", alignEnd = true),
            )
            PresetFeature.DIG -> listOf(
                BulkComparisonColumn("Step"),
                BulkComparisonColumn("Query"),
                BulkComparisonColumn("Status"),
                BulkComparisonColumn("Records", alignEnd = true),
                BulkComparisonColumn("Duration (ms)", alignEnd = true),
            )
            PresetFeature.PORT_SCANNER -> listOf(
                BulkComparisonColumn("Step"),
                BulkComparisonColumn("Target"),
                BulkComparisonColumn("Status"),
                BulkComparisonColumn("Open Ports"),
                BulkComparisonColumn("Duration (ms)", alignEnd = true),
            )
            PresetFeature.TRACEROUTE -> listOf(
                BulkComparisonColumn("Step"),
                BulkComparisonColumn("Target"),
                BulkComparisonColumn("Status"),
                BulkComparisonColumn("Hops (Reached)"),
                BulkComparisonColumn("Duration (ms)", alignEnd = true),
            )
        }

        val rows = items.map { result ->
            val status = statusOf(result)
            val statusLabel = when (status) {
                BulkComparisonStatus.SUCCESS -> "OK"
                BulkComparisonStatus.WARNING -> "WARN"
                BulkComparisonStatus.CLOSED -> "CLOSED"
                BulkComparisonStatus.ERROR -> "ERROR"
                BulkComparisonStatus.TIMEOUT -> "TIMEOUT"
                BulkComparisonStatus.CANCELLED -> "CANCELLED"
            }
            val target = extractTarget(feature, result.command)
            val outputLines = outputLinesOf(result)
            val durationMs = durationMsOf(result)
            val extraCells = when (feature) {
                PresetFeature.NTP -> extractNtpMetrics(outputLines)
                PresetFeature.PING -> extractPingMetrics(outputLines)
                PresetFeature.HTTPS_CERT -> extractCertMetrics(outputLines)
                PresetFeature.CURL -> extractCurlMetrics(result, outputLines, durationMs)
                PresetFeature.DIG -> extractDigMetrics(result, outputLines, durationMs)
                PresetFeature.PORT_SCANNER -> extractPortScanMetrics(result, outputLines, durationMs)
                PresetFeature.TRACEROUTE -> extractTracertMetrics(outputLines, durationMs)
            }
            BulkComparisonRow(
                stepName = result.commandName,
                status = status,
                cells = listOf(result.commandName, target, statusLabel) + extraCells,
            )
        }

        val title = when (feature) {
            PresetFeature.NTP -> "NTP"
            PresetFeature.DIG -> "DIG"
            PresetFeature.PING -> "Ping"
            PresetFeature.PORT_SCANNER -> "Port Scanner"
            PresetFeature.HTTPS_CERT -> "HTTPS Cert"
            PresetFeature.CURL -> "cURL"
            PresetFeature.TRACEROUTE -> "Traceroute"
        }

        return BulkComparisonTable(
            feature = feature,
            title = title,
            columns = columns,
            rows = rows,
        )
    }

    private fun statusOf(result: BulkCommandResult): BulkComparisonStatus = when (result) {
        is BulkCommandSuccess -> BulkComparisonStatus.SUCCESS
        is BulkCommandWarning -> BulkComparisonStatus.WARNING
        is BulkCommandClosed -> BulkComparisonStatus.CLOSED
        is BulkCommandError -> BulkComparisonStatus.ERROR
        is BulkCommandTimeout -> BulkComparisonStatus.TIMEOUT
        is BulkCommandCancelled -> BulkComparisonStatus.CANCELLED
        is BulkCommandComment -> BulkComparisonStatus.SUCCESS
    }

    private fun outputLinesOf(result: BulkCommandResult): List<String> = when (result) {
        is BulkCommandSuccess -> result.outputLines
        is BulkCommandWarning -> result.outputLines
        is BulkCommandClosed -> result.outputLines
        is BulkCommandError -> listOf(result.errorMessage)
        is BulkCommandTimeout, is BulkCommandCancelled, is BulkCommandComment -> emptyList()
    }

    private fun durationMsOf(result: BulkCommandResult): Long? = when (result) {
        is BulkCommandSuccess -> result.durationMs
        is BulkCommandWarning -> result.durationMs
        is BulkCommandClosed -> result.durationMs
        is BulkCommandError, is BulkCommandTimeout, is BulkCommandCancelled, is BulkCommandComment -> null
    }

    private fun extractNtpMetrics(lines: List<String>): List<String> {
        val offset = lines.firstNotNullOfOrNull { NTP_OFFSET_REGEX.find(it)?.groupValues?.get(1) } ?: "-"
        val rtt = lines.firstNotNullOfOrNull { NTP_RTT_REGEX.find(it)?.groupValues?.get(1) } ?: "-"
        return listOf(offset, rtt)
    }

    private fun extractPingMetrics(lines: List<String>): List<String> {
        val loss = lines.firstNotNullOfOrNull { PING_LOSS_REGEX.find(it)?.groupValues?.get(1) }
            ?.let { "$it%" } ?: "-"
        val rttSummary = lines.firstNotNullOfOrNull { line ->
            PING_RTT_SUMMARY_REGEX.find(line)?.let { m ->
                "${m.groupValues[1]}/${m.groupValues[2]}/${m.groupValues[3]}"
            }
        } ?: lines.firstNotNullOfOrNull { line ->
            PING_SINGLE_TIME_REGEX.find(line)?.groupValues?.get(1)
        } ?: "-"
        return listOf(loss, rttSummary)
    }

    private fun extractCertMetrics(lines: List<String>): List<String> {
        val days = lines.firstNotNullOfOrNull { CERT_DAYS_REGEX.find(it)?.groupValues?.get(1) } ?: "-"
        val subjectCn = lines.firstNotNullOfOrNull { CERT_SUBJECT_REGEX.find(it)?.groupValues?.get(1)?.trim() }
            ?: "-"
        return listOf(days, subjectCn)
    }

    private fun extractCurlMetrics(
        result: BulkCommandResult,
        lines: List<String>,
        durationMs: Long?,
    ): List<String> {
        val httpCode = lines.firstNotNullOfOrNull { CURL_HTTP_REGEX.find(it)?.groupValues?.get(1) }
            ?: if (result is BulkCommandError) "-" else "-"
        val dur = durationMs?.toString() ?: "-"
        return listOf(httpCode, dur)
    }

    private fun extractDigMetrics(
        result: BulkCommandResult,
        lines: List<String>,
        durationMs: Long?,
    ): List<String> {
        val records = when (result) {
            is BulkCommandSuccess -> lines.count { line ->
                line.startsWith(";; ") &&
                    !line.startsWith(";; SERVER:") &&
                    !line.startsWith(";; QUESTION:")
            }.toString()
            is BulkCommandWarning -> "0"
            else -> "-"
        }
        val dur = durationMs?.toString() ?: "-"
        return listOf(records, dur)
    }

    private fun extractPortScanMetrics(
        result: BulkCommandResult,
        lines: List<String>,
        durationMs: Long?,
    ): List<String> {
        val openPorts = when (result) {
            is BulkCommandSuccess -> lines.firstOrNull { it.trim().startsWith("Open ports:") }
                ?.substringAfter("Open ports:")
                ?.trim()
                ?.ifEmpty { "-" }
                ?: "-"
            is BulkCommandClosed -> "0"
            else -> "-"
        }
        val dur = durationMs?.toString() ?: "-"
        return listOf(openPorts, dur)
    }

    private fun extractTracertMetrics(
        lines: List<String>,
        durationMs: Long?,
    ): List<String> {
        val hopSummary = lines.firstNotNullOfOrNull { line ->
            TRACERT_SUMMARY_REGEX.find(line)?.let { m ->
                val hops = m.groupValues[1]
                val reached = if (m.groupValues[2].equals("true", ignoreCase = true)) "yes" else "no"
                "$hops ($reached)"
            }
        } ?: "-"
        val dur = durationMs?.toString() ?: "-"
        return listOf(hopSummary, dur)
    }

    private fun extractTarget(feature: PresetFeature, command: String): String {
        val tokens = runCatching { BulkCurlCommandParser.tokenize(command.trim()) }
            .getOrElse { command.trim().split(Regex("\\s+")) }
        if (tokens.size <= 1) return "-"
        val args = tokens.drop(1)
        return when (feature) {
            PresetFeature.NTP -> {
                var port = 123
                var server: String? = null
                var i = 0
                while (i < args.size) {
                    val tok = args[i]
                    when {
                        (tok == "-p" || tok == "--port") && i + 1 < args.size -> {
                            port = args[i + 1].toIntOrNull() ?: 123
                            i += 2
                        }
                        tok.startsWith("--port=") -> {
                            port = tok.substringAfter('=').toIntOrNull() ?: 123
                            i++
                        }
                        (tok == "-t" || tok == "--dns-server") && i + 1 < args.size -> i += 2
                        tok.startsWith("-") -> i++
                        server == null -> {
                            server = tok
                            i++
                        }
                        else -> i++
                    }
                }
                val host = server ?: "pool.ntp.org"
                if (port == 123) host else "$host:$port"
            }
            PresetFeature.PING -> {
                var i = 0
                while (i < args.size) {
                    val tok = args[i]
                    if ((tok in PING_VALUE_FLAGS || tok == "--dns-server") && i + 1 < args.size) {
                        i += 2
                    } else if (tok.startsWith("-")) {
                        i++
                    } else {
                        return tok
                    }
                }
                "-"
            }
            PresetFeature.HTTPS_CERT -> {
                var port = 443
                var host: String? = null
                var i = 0
                while (i < args.size) {
                    val tok = args[i]
                    when {
                        tok == "-p" && i + 1 < args.size -> {
                            port = args[i + 1].toIntOrNull() ?: 443
                            i += 2
                        }
                        (tok == "-t" || tok == "--dns-server") && i + 1 < args.size -> i += 2
                        tok.startsWith("-") -> i++
                        host == null -> {
                            host = tok
                            i++
                        }
                        else -> i++
                    }
                }
                val cleanHost = host ?: "-"
                if (port == 443 || cleanHost == "-") cleanHost else "$cleanHost:$port"
            }
            PresetFeature.CURL -> {
                var target: String? = null
                var i = 0
                while (i < args.size) {
                    val tok = args[i]
                    when {
                        tok in setOf("-m", "--max-time", "-X", "--request", "-H", "--header", "-A", "--user-agent", "--resolve", "--dns-server") &&
                            i + 1 < args.size -> i += 2
                        tok.startsWith("-") -> i++
                        else -> {
                            target = tok
                            i++
                        }
                    }
                }
                target ?: "-"
            }
            PresetFeature.DIG -> {
                var server: String? = null
                var dnsServerFlag: String? = null
                var fqdn: String? = null
                var i = 0
                while (i < args.size) {
                    val tok = args[i]
                    when {
                        (tok == "-t" || tok == "--type" || tok == "--types") && i + 1 < args.size -> i += 2
                        tok == "--dns-server" && i + 1 < args.size -> {
                            val spec = args[i + 1].trim()
                            if (spec.isNotEmpty()) dnsServerFlag = "@$spec"
                            i += 2
                        }
                        tok.startsWith("--dns-server=") -> {
                            val spec = tok.substringAfter('=').trim()
                            if (spec.isNotEmpty()) dnsServerFlag = "@$spec"
                            i++
                        }
                        tok.startsWith("-") -> i++
                        tok.startsWith("@") && tok.length > 1 -> {
                            server = tok
                            i++
                        }
                        fqdn == null -> {
                            fqdn = tok
                            i++
                        }
                        else -> i++
                    }
                }
                val effectiveServer = server ?: dnsServerFlag
                listOfNotNull(fqdn, effectiveServer).joinToString(" ").ifEmpty { "-" }
            }
            PresetFeature.PORT_SCANNER -> {
                val positionals = mutableListOf<String>()
                var i = 0
                while (i < args.size) {
                    val tok = args[i]
                    when {
                        (tok == "-p" || tok == "--ports" || tok == "-t" || tok == "--dns-server") && i + 1 < args.size -> i += 2
                        tok.startsWith("-") -> i++
                        else -> {
                            positionals.add(tok)
                            i++
                        }
                    }
                }
                positionals.lastOrNull() ?: "-"
            }
            PresetFeature.TRACEROUTE -> {
                var i = 0
                while (i < args.size) {
                    val tok = args[i]
                    if ((tok == "-m" || tok == "--max-hops" || tok == "-t" || tok == "--dns-server") && i + 1 < args.size) {
                        i += 2
                    } else if (tok.startsWith("-")) {
                        i++
                    } else {
                        return tok
                    }
                }
                "-"
            }
        }
    }
}
