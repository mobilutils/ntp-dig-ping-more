package io.github.mobilutils.ntp_dig_ping_more.logging

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Process
import androidx.core.content.FileProvider
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Snapshot of non-sensitive diagnostic environment metadata prepended to exported logs.
 */
data class DiagnosticMetadata(
    val appVersion: String,
    val versionCode: Long,
    val androidRelease: String,
    val sdkInt: Int,
    val deviceModel: String,
    val activeTransport: String,
    val ipv6DnsEnabled: Boolean,
    val proxyEnabled: Boolean,
    val isMdmManaged: Boolean,
    val exportedAt: String,
    val ipv4DnsEnabled: Boolean = false,
    val customDnsEnabled: Boolean = false,
)

/**
 * Builds, sanitizes, and exports application diagnostic log bundles (Share `.log` via
 * [FileProvider], Save via SAF [Uri], or Copy to Clipboard), optionally appending
 * deduplicated process `logcat` output.
 */
object LogExporter {

    private const val EXPORT_SUBDIR = "exports"
    private const val LOGCAT_TIMEOUT_MS = 2_000L
    private const val LOGCAT_TAIL_LINES = 500
    private const val FILE_TIMESTAMP_FMT = "yyyyMMdd-HHmmss"
    private const val HEADER_TIMESTAMP_FMT = "yyyy-MM-dd HH:mm:ss z"

    /**
     * Generates a timestamped export filename (e.g. `ntp-dig-ping-more-logs-20261206-183500.log`).
     */
    fun generateExportFileName(nowMs: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat(FILE_TIMESTAMP_FMT, Locale.US).format(Date(nowMs))
        return "ntp-dig-ping-more-logs-$stamp.log"
    }

    /**
     * Collects non-PII diagnostic environment metadata from [context].
     */
    suspend fun collectDiagnosticMetadata(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): DiagnosticMetadata = withContext(Dispatchers.IO) {
        val pkgInfo = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()

        val versionName = pkgInfo?.versionName ?: "unknown"
        val versionCode = if (pkgInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
        } else {
            0L
        }

        val transport = detectActiveTransport(context)
        val container = AppContainer.getInstance(context)
        val settingsRepo = container.settingsRepository
        val ipv6Enabled = runCatching { settingsRepo.ipv6DnsResolutionFlow.first() }.getOrDefault(false)
        val ipv4Enabled = if (ipv6Enabled) false else runCatching { settingsRepo.ipv4DnsResolutionFlow.first() }.getOrDefault(false)
        val customDnsEnabled = runCatching { SettingsRepository.resolveDnsServerSpec(settingsRepo) != null }.getOrDefault(false)
        val proxyEnabled = runCatching { settingsRepo.proxyConfigFlow.first().enabled }.getOrDefault(false)
        val isMdmManaged = runCatching {
            container.managedConfigRepository.hasMdmConfig
        }.getOrDefault(false)

        val exportedAt = SimpleDateFormat(HEADER_TIMESTAMP_FMT, Locale.US).format(Date(nowMs))

        DiagnosticMetadata(
            appVersion = versionName,
            versionCode = versionCode,
            androidRelease = Build.VERSION.RELEASE ?: "unknown",
            sdkInt = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            activeTransport = transport,
            ipv6DnsEnabled = ipv6Enabled,
            proxyEnabled = proxyEnabled,
            isMdmManaged = isMdmManaged,
            exportedAt = exportedAt,
            ipv4DnsEnabled = ipv4Enabled,
            customDnsEnabled = customDnsEnabled,
        )
    }

    /**
     * Pure formatting helper for the full `.log` export payload.
     */
    fun formatExportContent(
        entries: List<LogEntry>,
        metadata: DiagnosticMetadata?,
        filterSummary: String? = null,
        totalEntryCount: Int = entries.size,
        systemLogcatLines: List<String>? = null,
    ): String {
        val sb = StringBuilder()
        sb.appendLine("=== NTP DIG PING MORE — Diagnostic Log Export ===")

        if (metadata != null) {
            sb.appendLine("[Diagnostic Summary]")
            sb.appendLine("App Version      : ${metadata.appVersion} (${metadata.versionCode})")
            sb.appendLine("Android          : ${metadata.androidRelease} (API ${metadata.sdkInt})")
            sb.appendLine("Device           : ${metadata.deviceModel}")
            sb.appendLine("Active Transport : ${metadata.activeTransport}")
            sb.appendLine("IPv6 DNS Forced  : ${metadata.ipv6DnsEnabled}")
            sb.appendLine("IPv4 DNS Forced  : ${metadata.ipv4DnsEnabled}")
            sb.appendLine("Custom DNS Active: ${metadata.customDnsEnabled}")
            sb.appendLine("Proxy Enabled    : ${metadata.proxyEnabled}")
            sb.appendLine("MDM Managed      : ${metadata.isMdmManaged}")
            sb.appendLine("Exported At      : ${metadata.exportedAt}")
            if (!filterSummary.isNullOrBlank()) {
                sb.appendLine("Active Filter    : $filterSummary (${entries.size} of $totalEntryCount entries)")
            } else {
                sb.appendLine("Entries          : ${entries.size}")
            }
            sb.appendLine()
        }

        sb.appendLine("[Application Logs]")
        if (entries.isEmpty()) {
            sb.appendLine("(no matching application log entries)")
        } else {
            entries.forEach { entry ->
                sb.appendLine(entry.toFormattedBlock())
            }
        }

        if (systemLogcatLines != null) {
            sb.appendLine()
            sb.appendLine("[Process System Logcat]")
            if (systemLogcatLines.isEmpty()) {
                sb.appendLine("(no additional process logcat lines)")
            } else {
                systemLogcatLines.forEach { line ->
                    sb.appendLine(AppLogger.sanitizeSensitiveText(line))
                }
            }
        }

        return sb.toString().trimEnd() + "\n"
    }

    /**
     * Collects recent system `logcat` lines for the current process, excluding
     * mirrored `ntp_dig/` lines to avoid duplicating `[Application Logs]`.
     */
    suspend fun collectProcessLogcatLines(
        pid: Int = Process.myPid(),
        tailLines: Int = LOGCAT_TAIL_LINES,
        commandRunner: (List<String>) -> List<String> = ::runLogcatProcess,
    ): List<String> = withContext(Dispatchers.IO) {
        withTimeoutOrNull(LOGCAT_TIMEOUT_MS) {
            runCatching {
                val cmd = listOf(
                    "logcat",
                    "-d",
                    "-v", "threadtime",
                    "--pid=$pid",
                    "-t", tailLines.toString(),
                )
                filterOutMirroredAppLogLines(commandRunner(cmd))
            }.getOrDefault(emptyList())
        } ?: emptyList()
    }

    internal fun filterOutMirroredAppLogLines(rawLines: List<String>): List<String> =
        rawLines.filterNot { line ->
            line.contains(AppLogger.LOGCAT_TAG_PREFIX)
        }

    /**
     * Builds the full export text for [entries], optionally appending process `logcat`.
     */
    suspend fun buildExportPayload(
        context: Context,
        entries: List<LogEntry>,
        totalEntryCount: Int,
        filterSummary: String?,
        includeLogcat: Boolean,
    ): String {
        val metadata = collectDiagnosticMetadata(context)
        val logcatLines = if (includeLogcat) collectProcessLogcatLines() else null
        return formatExportContent(
            entries = entries,
            metadata = metadata,
            filterSummary = filterSummary,
            totalEntryCount = totalEntryCount,
            systemLogcatLines = logcatLines,
        )
    }

    /**
     * Writes [content] to `cacheDir/exports/` and returns a [FileProvider] share [Intent].
     */
    suspend fun createShareIntent(
        context: Context,
        content: String,
        chooserTitle: String,
        fileName: String = generateExportFileName(),
    ): Intent = withContext(Dispatchers.IO) {
        val exportDir = File(context.cacheDir, EXPORT_SUBDIR)
        exportDir.mkdirs()

        // Clean stale log export files only (preserve bulk-actions-* exports sharing this dir)
        exportDir.listFiles()?.forEach { old ->
            if (old.isFile && old.name != fileName && old.name.startsWith("ntp-dig-ping-more-logs-")) {
                runCatching { old.delete() }
            }
        }

        val exportFile = File(exportDir, fileName)
        exportFile.writeText(content, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            exportFile,
        )

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(sendIntent, chooserTitle)
    }

    /**
     * Writes [content] to a user-selected Storage Access Framework [uri].
     */
    suspend fun writeToSafUri(
        context: Context,
        uri: Uri,
        content: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(content.toByteArray(Charsets.UTF_8))
                stream.flush()
            } ?: error("Unable to open output stream for URI: $uri")
            Unit
        }
    }

    internal fun runLogcatProcess(command: List<String>): List<String> {
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()
        val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
        val readerThread = Thread {
            runCatching {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { seq ->
                    seq.forEach { lines.add(it) }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        return try {
            val finished = process.waitFor(LOGCAT_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            readerThread.join(250L)
            synchronized(lines) {
                lines.toList()
            }
        } finally {
            runCatching { process.destroyForcibly() }
        }
    }

    internal fun detectActiveTransport(context: Context): String {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching "Unknown"
            val network = cm.activeNetwork ?: return@runCatching "None"
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching "None"
            buildList {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Cellular")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
            }.takeIf { it.isNotEmpty() }?.joinToString("+") ?: "Other"
        }.getOrDefault("Unknown")
    }
}
