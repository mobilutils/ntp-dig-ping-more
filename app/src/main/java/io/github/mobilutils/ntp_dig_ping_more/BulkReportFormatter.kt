package io.github.mobilutils.ntp_dig_ping_more

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Formats Bulk Actions execution results into plain-text ASCII reports and generates
 * timestamped export filenames.
 */
object BulkReportFormatter {

    const val EXPORT_SUBDIR = "exports"
    const val EXPORT_FILE_PREFIX = "bulk-actions-"
    private const val EXPORT_TIMESTAMP_FMT = "yyyyMMdd-HHmmss"
    const val MIME_CSV = "text/csv"
    const val MIME_TXT = "text/plain"

    /**
     * Generates a timestamped export filename for SAF & Share
     * (e.g. `bulk-actions-20261220-203500.csv` or `.txt`).
     */
    fun generateExportFileName(
        csv: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val stamp = SimpleDateFormat(EXPORT_TIMESTAMP_FMT, Locale.US).format(Date(nowMs))
        val ext = if (csv) "csv" else "txt"
        return "$EXPORT_FILE_PREFIX$stamp.$ext"
    }

    /** Generates the full output file content including a summary table at the end. */
    fun formatTextReport(results: List<BulkCommandResult>): String {
        val actionResults = results.filter { it !is BulkCommandComment }
        val total = actionResults.size
        val successCount = actionResults.count { it is BulkCommandSuccess }
        val errorCount = actionResults.count { it is BulkCommandError }
        val timeoutCount = actionResults.count { it is BulkCommandTimeout }
        val closedCount = actionResults.count { it is BulkCommandClosed }
        val warningCount = actionResults.count { it is BulkCommandWarning }
        val cancelledCount = actionResults.count { it is BulkCommandCancelled }
        val totalDurationMs = actionResults.sumOf { it.durationMs.coerceAtLeast(0L) }

        val lines = mutableListOf<String>()

        // Header
        lines.add("══════════════════════════════════════════════════════")
        lines.add("  BULK ACTIONS — OUTPUT REPORT")
        lines.add("══════════════════════════════════════════════════════")
        lines.add("  Generated: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        lines.add("══════════════════════════════════════════════════════")
        lines.add("")

        // Individual results
        lines.add("── COMMAND RESULTS ──────────────────────────────────")
        lines.add("")
        var actionIndex = 0
        results.forEach { result ->
            when (result) {
                is BulkCommandComment -> {
                    if (result.comment.isNotBlank()) {
                        lines.add("// ${result.commandName}: ${result.comment}")
                    } else {
                        lines.add("// ${result.commandName}")
                    }
                }
                else -> {
                    actionIndex++
                    val displayCmd = SensitiveHeaderHelper.maskCurlCommand(result.command)
                    val displayOrig = result.originalCommand?.let { SensitiveHeaderHelper.maskCurlCommand(it) }
                    val ipFamilySuffix = when {
                        result.isIpv6 -> " ( IPv6 )"
                        result.isForcedIpv4 -> " ( IPv4 )"
                        else -> ""
                    }
                    val proxySuffix = if (result.isProxyfied) " ( PROXYFIED )" else ""
                    if (displayOrig != null && displayOrig != displayCmd) {
                        lines.add("[$actionIndex] ${result.commandName}: $displayOrig$ipFamilySuffix$proxySuffix")
                        lines.add("    Expanded: $displayCmd")
                    } else {
                        lines.add("[$actionIndex] ${result.commandName}: $displayCmd$ipFamilySuffix$proxySuffix")
                    }
                    when (result) {
                        is BulkCommandSuccess -> {
                            lines.add("    Status: SUCCESS (${result.durationMs}ms)")
                            result.outputLines.forEach { line -> lines.add("     $line") }
                        }
                        is BulkCommandError -> {
                            val durSuffix = if (result.durationMs > 0L) " (${result.durationMs}ms)" else ""
                            lines.add("    Status: ERROR$durSuffix")
                            lines.add("     ${result.errorMessage}")
                        }
                        is BulkCommandTimeout -> {
                            val durSuffix = if (result.durationMs > 0L) " (${result.durationMs}ms)" else ""
                            lines.add("    Status: TIMEOUT$durSuffix")
                        }
                        is BulkCommandCancelled -> {
                            lines.add("    Status: CANCELLED (${result.durationMs}ms)")
                        }
                        is BulkCommandClosed -> {
                            lines.add("    Status: CLOSED (${result.durationMs}ms)")
                            result.outputLines.forEach { line -> lines.add("        $line") }
                        }
                        is BulkCommandWarning -> {
                            lines.add("    Status: WARNING (${result.durationMs}ms)")
                            result.outputLines.forEach { line -> lines.add("         $line") }
                        }
                        is BulkCommandComment -> Unit
                    }
                }
            }

            lines.add("")
        }

        val comparisonTables = BulkComparisonBuilder.buildTables(results)
        if (comparisonTables.isNotEmpty()) {
            lines.addAll(BulkComparisonBuilder.formatTextTables(comparisonTables))
        }

        // Summary table
        val successPct = if (total > 0) String.format(Locale.US, "%5.1f%%", successCount.toFloat() / total * 100) else "    0.0%"
        val errorPct = if (total > 0) String.format(Locale.US, "%5.1f%%", errorCount.toFloat() / total * 100) else "    0.0%"
        val timeoutPct = if (total > 0) String.format(Locale.US, "%5.1f%%", timeoutCount.toFloat() / total * 100) else "    0.0%"
        val closedPct = if (total > 0) String.format(Locale.US, "%5.1f%%", closedCount.toFloat() / total * 100) else "     0.0%"
        val warningPct = if (total > 0) String.format(Locale.US, "%5.1f%%", warningCount.toFloat() / total * 100) else "     0.0%"
        val cancelledPct = if (total > 0) String.format(Locale.US, "%5.1f%%", cancelledCount.toFloat() / total * 100) else "     0.0%"
        val successBar = "█".repeat(successCount) + "░".repeat(total - successCount)

        lines.add("── SUMMARY ──────────────────────────────────────────")
        lines.add("")
        lines.add("    ┌───────────────────────┬──────────┬─────────────┐")
        lines.add("    │ Metric                  │ Count      │ Percentage    │")
        lines.add("    ├───────────────────────┼──────────┼─────────────┤")
        lines.add("    │ Total commands          │ ${total.toString().padStart(6)} │ ${"100.0%".padStart(7)} │")
        lines.add("    ├───────────────────────┼──────────┼─────────────┤")
        lines.add("    │ ✓ SUCCESS               │ ${successCount.toString().padStart(6)} │ ${successPct.padStart(7)} │")
        lines.add("    │ ✗ ERROR                 │ ${errorCount.toString().padStart(6)} │ ${errorPct.padStart(7)} │")
        lines.add("    │ ⏱ TIMEOUT               │ ${timeoutCount.toString().padStart(6)} │ ${timeoutPct.padStart(7)} │")
        lines.add("     │ ✗ CLOSED                  │ ${closedCount.toString().padStart(6)} │ ${closedPct.padStart(7)} │")
        lines.add("    │ ⚠️ WARNING                │ ${warningCount.toString().padStart(6)} │ ${warningPct.padStart(7)} │")
        lines.add("    │ ⊘ CANCELLED             │ ${cancelledCount.toString().padStart(6)} │ ${cancelledPct.padStart(7)} │")
        lines.add("    ├───────────────────────┼──────────┼─────────────┤")
        lines.add("    │ Total duration          │ ${String.format(Locale.US, "%8d", totalDurationMs)} ms    │               │")
        lines.add("    └───────────────────────┴──────────┴─────────────┘")
        lines.add("")
        lines.add("  Progress: [$successBar] $successCount/$total")
        lines.add("")
        lines.add("══════════════════════════════════════════════════════")

        return lines.joinToString("\n")
    }
}
