package io.github.mobilutils.ntp_dig_ping_more.history

import androidx.annotation.StringRes
import io.github.mobilutils.ntp_dig_ping_more.BulkRunHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.CertHistoryStatus
import io.github.mobilutils.ntp_dig_ping_more.CurlHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.DigHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.DigStatus
import io.github.mobilutils.ntp_dig_ping_more.GoogleTimeSyncHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.LanScannerHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.NtpHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.PingHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.PingStatus
import io.github.mobilutils.ntp_dig_ping_more.PortScannerHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.SensitiveHeaderHelper
import io.github.mobilutils.ntp_dig_ping_more.TracerouteHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.TracerouteStatus
import io.github.mobilutils.ntp_dig_ping_more.di.ToolHistoryStores
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Task-based categories grouping the 10 interactive diagnostic tools. */
enum class ToolCategory {
    REACHABILITY_DNS,
    WEB_TLS,
    TIME,
    LOCAL_DEVICE,
}

/**
 * Canonical identifiers for the 10 interactive diagnostic tools plus [BULK_ACTIONS].
 *
 * Route strings intentionally match `AppScreen.*.route` without importing Compose UI classes.
 */
enum class ToolId(
    val route: String,
    @param:StringRes val titleResId: Int,
    @param:StringRes val descriptionResId: Int,
    val category: ToolCategory?,
    val acceptsHostTarget: Boolean,
) {
    NTP(
        route = "ntp_check",
        titleResId = R.string.nav_ntp_check,
        descriptionResId = R.string.tool_desc_ntp,
        category = ToolCategory.TIME,
        acceptsHostTarget = true,
    ),
    GOOGLE_TIME_SYNC(
        route = "google_time_sync",
        titleResId = R.string.nav_google_time_sync,
        descriptionResId = R.string.tool_desc_google_time_sync,
        category = ToolCategory.TIME,
        acceptsHostTarget = false,
    ),
    DIG(
        route = "dig_test",
        titleResId = R.string.nav_dig_test,
        descriptionResId = R.string.tool_desc_dig,
        category = ToolCategory.REACHABILITY_DNS,
        acceptsHostTarget = true,
    ),
    PING(
        route = "ping",
        titleResId = R.string.nav_ping,
        descriptionResId = R.string.tool_desc_ping,
        category = ToolCategory.REACHABILITY_DNS,
        acceptsHostTarget = true,
    ),
    TRACEROUTE(
        route = "traceroute",
        titleResId = R.string.nav_traceroute,
        descriptionResId = R.string.tool_desc_traceroute,
        category = ToolCategory.REACHABILITY_DNS,
        acceptsHostTarget = true,
    ),
    PORT_SCAN(
        route = "port_scanner",
        titleResId = R.string.nav_port_scanner,
        descriptionResId = R.string.tool_desc_port_scanner,
        category = ToolCategory.REACHABILITY_DNS,
        acceptsHostTarget = true,
    ),
    CURL(
        route = "curl",
        titleResId = R.string.nav_curl,
        descriptionResId = R.string.tool_desc_curl,
        category = ToolCategory.WEB_TLS,
        acceptsHostTarget = true,
    ),
    HTTPS_CERT(
        route = "https_cert",
        titleResId = R.string.nav_https_cert,
        descriptionResId = R.string.tool_desc_https_cert,
        category = ToolCategory.WEB_TLS,
        acceptsHostTarget = true,
    ),
    LAN_SCAN(
        route = "lan_scanner",
        titleResId = R.string.nav_lan_scanner,
        descriptionResId = R.string.tool_desc_lan_scanner,
        category = ToolCategory.LOCAL_DEVICE,
        acceptsHostTarget = false,
    ),
    DEVICE_INFO(
        route = "device_info",
        titleResId = R.string.nav_device_info,
        descriptionResId = R.string.tool_desc_device_info,
        category = ToolCategory.LOCAL_DEVICE,
        acceptsHostTarget = false,
    ),
    BULK_ACTIONS(
        route = "bulk_actions",
        titleResId = R.string.nav_bulk_actions,
        descriptionResId = R.string.tool_desc_bulk_actions,
        category = null,
        acceptsHostTarget = false,
    );

    companion object {
        fun fromNameOrNull(raw: String): ToolId? =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
    }
}

/** Normalized outcome badge for unified Activity Timeline entries. */
enum class RunOutcome {
    SUCCESS,
    WARNING,
    FAILURE,
}

/** Quick filter presets for the unified Activity Timeline. */
enum class ActivityFilter {
    ALL,
    FAILURES_ONLY,
}

/** Read-only unified activity record mapped from any tool history store or Bulk run. */
data class RunRecord(
    val id: String,
    val tool: ToolId,
    val timestampRaw: String,
    val epochMillis: Long,
    val target: String,
    val summary: String,
    val outcome: RunOutcome,
    val isIpv6: Boolean = false,
    val isForcedIpv4: Boolean = false,
    val isProxyfied: Boolean = false,
    val rerunTargetArg: String? = null,
)

private val HISTORY_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss", Locale.US)

/**
 * Parses `"yyyy/MM/dd HH:mm:ss"` into epoch millis in [zoneId], returning `0L` on blank or
 * malformed values so sorting remains total and crash-free.
 */
internal fun parseHistoryTimestampMillis(
    raw: String,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Long {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0L
    return runCatching {
        LocalDateTime.parse(trimmed, HISTORY_TIMESTAMP_FORMATTER)
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
    }.getOrDefault(0L)
}

fun NtpHistoryEntry.toRunRecord(
    index: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RunRecord {
    val endpoint = if (port != 123) "$server:$port" else server
    return RunRecord(
        id = "NTP|$timestamp|$endpoint|$index",
        tool = ToolId.NTP,
        timestampRaw = timestamp,
        epochMillis = parseHistoryTimestampMillis(timestamp, zoneId),
        target = endpoint,
        summary = if (success) "Reachable (UDP/$port)" else "Unreachable (UDP/$port)",
        outcome = if (success) RunOutcome.SUCCESS else RunOutcome.FAILURE,
        isIpv6 = isIpv6,
        isForcedIpv4 = forceIpv4,
        rerunTargetArg = server.ifBlank { null },
    )
}

fun DigHistoryEntry.toRunRecord(
    index: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RunRecord {
    val typesSummary = recordTypes.joinToString(",") { it.displayName }
    val viaSuffix = if (dnsServer.isNotBlank()) " @$dnsServer" else ""
    return RunRecord(
        id = "DIG|$timestamp|$fqdn|$dnsServer|$index",
        tool = ToolId.DIG,
        timestampRaw = timestamp,
        epochMillis = parseHistoryTimestampMillis(timestamp, zoneId),
        target = fqdn,
        summary = "${if (status == DigStatus.SUCCESS) "Resolved" else "Failed"} ($typesSummary)$viaSuffix",
        outcome = if (status == DigStatus.SUCCESS) RunOutcome.SUCCESS else RunOutcome.FAILURE,
        rerunTargetArg = fqdn.ifBlank { null },
    )
}

fun PingHistoryEntry.toRunRecord(
    index: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RunRecord {
    val (outcome, label) = when (status) {
        PingStatus.ALL_SUCCESS -> RunOutcome.SUCCESS to "All packets received"
        PingStatus.PARTIAL -> RunOutcome.WARNING to "Partial packet loss"
        PingStatus.ALL_FAILED -> RunOutcome.FAILURE to "No reply received"
    }
    return RunRecord(
        id = "PING|$timestamp|$host|$index",
        tool = ToolId.PING,
        timestampRaw = timestamp,
        epochMillis = parseHistoryTimestampMillis(timestamp, zoneId),
        target = host,
        summary = label,
        outcome = outcome,
        isIpv6 = isIpv6,
        isForcedIpv4 = forceIpv4,
        rerunTargetArg = host.ifBlank { null },
    )
}

fun TracerouteHistoryEntry.toRunRecord(
    index: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RunRecord {
    val (outcome, label) = when (status) {
        TracerouteStatus.ALL_SUCCESS -> RunOutcome.SUCCESS to "Destination reached (max $maxHops hops)"
        TracerouteStatus.PARTIAL -> RunOutcome.WARNING to "Some hops replied (max $maxHops hops)"
        TracerouteStatus.ALL_FAILED -> RunOutcome.FAILURE to "No hop replied (max $maxHops hops)"
    }
    return RunRecord(
        id = "TRACEROUTE|$timestamp|$host|$index",
        tool = ToolId.TRACEROUTE,
        timestampRaw = timestamp,
        epochMillis = parseHistoryTimestampMillis(timestamp, zoneId),
        target = host,
        summary = label,
        outcome = outcome,
        isIpv6 = isIpv6,
        isForcedIpv4 = forceIpv4,
        rerunTargetArg = host.ifBlank { null },
    )
}

fun PortScannerHistoryEntry.toRunRecord(
    index: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RunRecord {
    val outcome = if (openPortsCount > 0) RunOutcome.SUCCESS else RunOutcome.WARNING
    val summary = "${protocol.name} $portsSpec · $openPortsCount open"
    return RunRecord(
        id = "PORT_SCAN|$timestamp|$host|$portsSpec|${protocol.name}|$index",
        tool = ToolId.PORT_SCAN,
        timestampRaw = timestamp,
        epochMillis = parseHistoryTimestampMillis(timestamp, zoneId),
        target = host,
        summary = summary,
        outcome = outcome,
        isIpv6 = isIpv6,
        isForcedIpv4 = forceIpv4,
        rerunTargetArg = host.ifBlank { null },
    )
}

fun LanScannerHistoryEntry.toRunRecord(
    index: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RunRecord {
    val outcome = if (activeHostsCount > 0) RunOutcome.SUCCESS else RunOutcome.WARNING
    return RunRecord(
        id = "LAN_SCAN|$timestamp|$subnet|$index",
        tool = ToolId.LAN_SCAN,
        timestampRaw = timestamp,
        epochMillis = parseHistoryTimestampMillis(timestamp, zoneId),
        target = subnet,
        summary = "$type · $activeHostsCount host(s)",
        outcome = outcome,
        rerunTargetArg = null,
    )
}

fun GoogleTimeSyncHistoryEntry.toRunRecord(
    index: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RunRecord {
    val summary = if (success) {
        "Offset ${offsetMs}ms · RTT ${rttMs}ms"
    } else {
        "Sync failed"
    }
    return RunRecord(
        id = "GOOGLE_TIME_SYNC|$timestamp|$url|$index",
        tool = ToolId.GOOGLE_TIME_SYNC,
        timestampRaw = timestamp,
        epochMillis = parseHistoryTimestampMillis(timestamp, zoneId),
        target = url,
        summary = summary,
        outcome = if (success) RunOutcome.SUCCESS else RunOutcome.FAILURE,
        isIpv6 = isIpv6,
        isForcedIpv4 = forceIpv4,
        isProxyfied = isProxyfied,
        rerunTargetArg = null,
    )
}

fun HttpsCertHistoryEntry.toRunRecord(
    index: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RunRecord {
    val outcome = when (status) {
        CertHistoryStatus.VALID -> RunOutcome.SUCCESS
        CertHistoryStatus.EXPIRING_SOON -> RunOutcome.WARNING
        CertHistoryStatus.EXPIRED,
        CertHistoryStatus.UNTRUSTED,
        CertHistoryStatus.ERROR -> RunOutcome.FAILURE
    }
    val endpoint = if (port != 443) "$host:$port" else host
    val label = summary.ifBlank { status.name.lowercase(Locale.US).replace('_', ' ') }
    return RunRecord(
        id = "HTTPS_CERT|$timestamp|$endpoint|$index",
        tool = ToolId.HTTPS_CERT,
        timestampRaw = timestamp,
        epochMillis = parseHistoryTimestampMillis(timestamp, zoneId),
        target = endpoint,
        summary = label,
        outcome = outcome,
        isIpv6 = isIpv6,
        isForcedIpv4 = forceIpv4,
        isProxyfied = isProxyfied,
        rerunTargetArg = host.ifBlank { null },
    )
}

fun CurlHistoryEntry.toRunRecord(
    index: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RunRecord {
    val trimmedStatus = statusLabel.trim()
    val httpCode = trimmedStatus.removePrefix("HTTP ").toIntOrNull()
    val lower = trimmedStatus.lowercase(Locale.US)
    val outcome = when {
        trimmedStatus.startsWith("curl (") ||
            lower == "error" ||
            lower.contains("timeout") ||
            lower.contains("fail") -> RunOutcome.FAILURE
        httpCode != null && httpCode >= 400 -> RunOutcome.WARNING
        insecure || lower.contains("warn") -> RunOutcome.WARNING
        else -> RunOutcome.SUCCESS
    }
    val method = if (head) "HEAD" else "GET"
    val scheme = if (https) "HTTPS" else "HTTP"
    val summary = buildString {
        append(trimmedStatus.ifBlank { scheme })
        if (trimmedStatus.isNotBlank()) append(" · $method $scheme")
        if (insecure) append(" · insecure")
    }
    return RunRecord(
        id = "CURL|$timestamp|$target|$index",
        tool = ToolId.CURL,
        timestampRaw = timestamp,
        epochMillis = parseHistoryTimestampMillis(timestamp, zoneId),
        target = target,
        summary = summary,
        outcome = outcome,
        isIpv6 = isIpv6,
        isForcedIpv4 = forceIpv4,
        isProxyfied = proxyUsed,
        rerunTargetArg = target.ifBlank { null },
    )
}

fun BulkRunHistoryEntry.toRunRecord(
    index: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
): RunRecord {
    val outcome = when {
        failedCount > 0 -> RunOutcome.FAILURE
        warningCount > 0 || cancelledCount > 0 -> RunOutcome.WARNING
        else -> RunOutcome.SUCCESS
    }
    val summaryParts = buildList {
        add("$passedCount ok")
        if (warningCount > 0) add("$warningCount warn")
        if (failedCount > 0) add("$failedCount fail")
        if (cancelledCount > 0) add("$cancelledCount cancelled")
    }
    val safeLabel = SensitiveHeaderHelper.maskCurlCommand(sourceLabel).ifBlank { "Bulk run" }
    return RunRecord(
        id = "BULK_ACTIONS|$timestamp|$configHash|$index",
        tool = ToolId.BULK_ACTIONS,
        timestampRaw = timestamp,
        epochMillis = parseHistoryTimestampMillis(timestamp, zoneId),
        target = safeLabel,
        summary = summaryParts.joinToString(" · "),
        outcome = outcome,
        rerunTargetArg = null,
    )
}

/**
 * Read-only unified activity repository combining all 9 diagnostic tool history stores plus
 * [io.github.mobilutils.ntp_dig_ping_more.BulkRunHistoryStore] into a chronologically sorted
 * stream of [RunRecord]s.
 *
 * [ToolId.DEVICE_INFO] refreshes are deliberately excluded.
 */
class ActivityRepository(
    private val historyStores: ToolHistoryStores,
) {
    val runsFlow: Flow<List<RunRecord>> = combine(
        combine(
            historyStores.ntp.historyFlow,
            historyStores.dig.historyFlow,
            historyStores.ping.historyFlow,
            historyStores.traceroute.historyFlow,
            historyStores.portScanner.historyFlow,
        ) { ntp, dig, ping, traceroute, portScan ->
            buildList {
                ntp.forEachIndexed { idx, e -> add(e.toRunRecord(idx)) }
                dig.forEachIndexed { idx, e -> add(e.toRunRecord(idx)) }
                ping.forEachIndexed { idx, e -> add(e.toRunRecord(idx)) }
                traceroute.forEachIndexed { idx, e -> add(e.toRunRecord(idx)) }
                portScan.forEachIndexed { idx, e -> add(e.toRunRecord(idx)) }
            }
        },
        combine(
            historyStores.lanScanner.historyFlow,
            historyStores.googleTimeSync.historyFlow,
            historyStores.httpsCert.historyFlow,
            historyStores.curl.historyFlow,
            historyStores.bulkRuns.historyFlow,
        ) { lanScan, googleTimeSync, httpsCert, curl, bulkRuns ->
            buildList {
                lanScan.forEachIndexed { idx, e -> add(e.toRunRecord(idx)) }
                googleTimeSync.forEachIndexed { idx, e -> add(e.toRunRecord(idx)) }
                httpsCert.forEachIndexed { idx, e -> add(e.toRunRecord(idx)) }
                curl.forEachIndexed { idx, e -> add(e.toRunRecord(idx)) }
                bulkRuns.forEachIndexed { idx, e -> add(e.toRunRecord(idx)) }
            }
        },
    ) { firstGroup, secondGroup ->
        (firstGroup + secondGroup)
            .filterNot { it.tool == ToolId.DEVICE_INFO }
            .sortedWith(
                compareByDescending<RunRecord> { it.epochMillis }
                    .thenByDescending { it.timestampRaw }
                    .thenBy { it.id },
            )
    }

    companion object {
        /** Combines raw entries from all 10 supported stores into a descending [RunRecord] list. */
        fun combineEntries(
            ntp: List<NtpHistoryEntry> = emptyList(),
            dig: List<DigHistoryEntry> = emptyList(),
            ping: List<PingHistoryEntry> = emptyList(),
            traceroute: List<TracerouteHistoryEntry> = emptyList(),
            portScan: List<PortScannerHistoryEntry> = emptyList(),
            lanScan: List<LanScannerHistoryEntry> = emptyList(),
            googleTimeSync: List<GoogleTimeSyncHistoryEntry> = emptyList(),
            httpsCert: List<HttpsCertHistoryEntry> = emptyList(),
            curl: List<CurlHistoryEntry> = emptyList(),
            bulkRuns: List<BulkRunHistoryEntry> = emptyList(),
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): List<RunRecord> = buildList {
            ntp.forEachIndexed { idx, e -> add(e.toRunRecord(idx, zoneId)) }
            dig.forEachIndexed { idx, e -> add(e.toRunRecord(idx, zoneId)) }
            ping.forEachIndexed { idx, e -> add(e.toRunRecord(idx, zoneId)) }
            traceroute.forEachIndexed { idx, e -> add(e.toRunRecord(idx, zoneId)) }
            portScan.forEachIndexed { idx, e -> add(e.toRunRecord(idx, zoneId)) }
            lanScan.forEachIndexed { idx, e -> add(e.toRunRecord(idx, zoneId)) }
            googleTimeSync.forEachIndexed { idx, e -> add(e.toRunRecord(idx, zoneId)) }
            httpsCert.forEachIndexed { idx, e -> add(e.toRunRecord(idx, zoneId)) }
            curl.forEachIndexed { idx, e -> add(e.toRunRecord(idx, zoneId)) }
            bulkRuns.forEachIndexed { idx, e -> add(e.toRunRecord(idx, zoneId)) }
        }.filterNot { it.tool == ToolId.DEVICE_INFO }
            .sortedWith(
                compareByDescending<RunRecord> { it.epochMillis }
                    .thenByDescending { it.timestampRaw }
                    .thenBy { it.id },
            )

        /** Filters [records] by quick [filter] and optional [tool], always excluding [ToolId.DEVICE_INFO]. */
        fun filterRuns(
            records: List<RunRecord>,
            filter: ActivityFilter = ActivityFilter.ALL,
            tool: ToolId? = null,
        ): List<RunRecord> {
            if (tool == ToolId.DEVICE_INFO) return emptyList()
            return records.filter { record ->
                if (record.tool == ToolId.DEVICE_INFO) return@filter false
                if (tool != null && record.tool != tool) return@filter false
                when (filter) {
                    ActivityFilter.ALL -> true
                    ActivityFilter.FAILURES_ONLY -> record.outcome == RunOutcome.FAILURE
                }
            }
        }
    }
}
