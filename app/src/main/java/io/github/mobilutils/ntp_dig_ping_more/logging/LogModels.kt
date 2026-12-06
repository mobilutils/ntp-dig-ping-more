package io.github.mobilutils.ntp_dig_ping_more.logging

import androidx.annotation.StringRes
import io.github.mobilutils.ntp_dig_ping_more.R

/**
 * Severity levels for application diagnostic logs.
 */
enum class LogLevel(val priority: Int, val label: String) {
    DEBUG(0, "DEBUG"),
    INFO(1, "INFO"),
    WARN(2, "WARN"),
    ERROR(3, "ERROR");

    companion object {
        fun fromLabel(label: String): LogLevel? =
            entries.firstOrNull { it.label.equals(label, ignoreCase = true) }
    }
}

/**
 * Minimum level filter options in the log viewer UI.
 */
enum class LogLevelFilter {
    ALL,
    INFO_PLUS,
    WARN_PLUS,
    ERROR_ONLY,
}

/**
 * Functional area / tool tag for a [LogEntry].
 */
enum class LogCategory(
    val tag: String,
    @param:StringRes val labelResId: Int,
) {
    APP("APP", R.string.log_cat_app),
    NTP("NTP", R.string.log_cat_ntp),
    DNS("DNS", R.string.log_cat_dns),
    PING("PING", R.string.log_cat_ping),
    TRACEROUTE("TRACE", R.string.log_cat_traceroute),
    PORT_SCAN("PORTS", R.string.log_cat_port_scan),
    LAN_SCAN("LAN", R.string.log_cat_lan_scan),
    TIME_SYNC("TIME", R.string.log_cat_time_sync),
    HTTPS_CERT("CERT", R.string.log_cat_https_cert),
    CURL("CURL", R.string.log_cat_curl),
    PROXY("PROXY", R.string.log_cat_proxy),
    BULK("BULK", R.string.log_cat_bulk),
    MDM("MDM", R.string.log_cat_mdm);

    companion object {
        fun fromTag(tag: String): LogCategory? =
            entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) || it.name.equals(tag, ignoreCase = true) }
    }
}

/**
 * Controls visibility of the Quick-Peek log icon in the TopAppBar.
 */
enum class QuickLogPeekMode(val storageValue: String) {
    /** Hidden during clean normal runs; auto-surfaces on unread ERRORs or when verbose logging is active. */
    SMART("smart"),

    /** Always visible on tool screens. */
    ALWAYS("always"),

    /** Never shown in the TopAppBar (logs remain accessible via More -> App Logs and Settings). */
    OFF("off");

    companion object {
        val Default = SMART

        fun fromStorageValue(raw: String?): QuickLogPeekMode =
            entries.firstOrNull { it.storageValue.equals(raw, ignoreCase = true) } ?: Default
    }
}

/**
 * Persisted logging & export preferences.
 */
data class LoggingConfig(
    val enabled: Boolean = true,
    val verboseEnabled: Boolean = false,
    val quickPeekMode: QuickLogPeekMode = QuickLogPeekMode.Default,
    val includeLogcatOnExport: Boolean = true,
)

/**
 * Immutable diagnostic log entry stored in memory, persisted to disk, and rendered in the UI.
 */
data class LogEntry(
    val id: Long,
    val timestampMs: Long,
    val formattedTime: String,
    val level: LogLevel,
    val category: LogCategory,
    val message: String,
    val details: String? = null,
) {
    /**
     * Single-line header representation (also used as the primary line on disk and in exports).
     */
    fun toHeaderLine(): String = "[$formattedTime] [${level.label}] [${category.tag}] $message"

    /**
     * Full formatted representation including indented [details] when present.
     */
    fun toFormattedBlock(): String {
        val header = toHeaderLine()
        val extra = details?.takeIf { it.isNotBlank() } ?: return header
        val indented = extra.lineSequence().joinToString("\n") { "    $it" }
        return "$header\n$indented"
    }
}
