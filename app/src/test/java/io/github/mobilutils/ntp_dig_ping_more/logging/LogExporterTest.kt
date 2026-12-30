package io.github.mobilutils.ntp_dig_ping_more.logging

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogExporterTest {

    private val sampleMetadata = DiagnosticMetadata(
        appVersion = "3.68",
        versionCode = 55L,
        androidRelease = "15",
        sdkInt = 35,
        deviceModel = "Google Pixel 8",
        activeTransport = "Wi-Fi",
        ipv6DnsEnabled = true,
        proxyEnabled = false,
        isMdmManaged = true,
        exportedAt = "2026-12-06 18:35:00 UTC",
    )

    private val sampleEntries = listOf(
        LogEntry(
            id = 1L,
            timestampMs = 1000L,
            formattedTime = "2026-12-06 18:34:50.100",
            level = LogLevel.INFO,
            category = LogCategory.DNS,
            message = "Resolved pool.ntp.org -> 1.2.3.4",
        ),
        LogEntry(
            id = 2L,
            timestampMs = 2000L,
            formattedTime = "2026-12-06 18:34:51.200",
            level = LogLevel.ERROR,
            category = LogCategory.HTTPS_CERT,
            message = "Cert check failed",
            details = "javax.net.ssl.SSLHandshakeException: untrusted",
        ),
    )

    @Test
    fun `generateExportFileName uses expected prefix and log extension`() {
        val name = LogExporter.generateExportFileName(1796578500000L)
        assertTrue(name.startsWith("ntp-dig-ping-more-logs-"))
        assertTrue(name.endsWith(".log"))
    }

    @Test
    fun `formatExportContent renders metadata, entries, filter summary, and sanitized logcat`() {
        val text = LogExporter.formatExportContent(
            entries = sampleEntries,
            metadata = sampleMetadata,
            filterSummary = "level=WARN_PLUS",
            totalEntryCount = 10,
            systemLogcatLines = listOf(
                "12-06 18:34:51.000  1234  1234 W OkHttpClient: Authorization: Bearer secret12345",
                "12-06 18:34:52.000  1234  1234 I System: gc complete",
            ),
        )

        assertTrue(text.contains("[Diagnostic Summary]"))
        assertTrue(text.contains("App Version      : 3.68 (55)"))
        assertTrue(text.contains("Active Transport : Wi-Fi"))
        assertTrue(text.contains("MDM Managed      : true"))
        assertTrue(text.contains("Active Filter    : level=WARN_PLUS (2 of 10 entries)"))
        assertTrue(text.contains("[Application Logs]"))
        assertTrue(text.contains("[2026-12-06 18:34:50.100] [INFO] [DNS] Resolved pool.ntp.org -> 1.2.3.4"))
        assertTrue(text.contains("    javax.net.ssl.SSLHandshakeException: untrusted"))
        assertTrue(text.contains("[Process System Logcat]"))
        assertFalse(text.contains("secret12345"))
        assertTrue(text.contains("Bearer [REDACTED]"))
        assertTrue(text.contains("System: gc complete"))
    }

    @Test
    fun `filterOutMirroredAppLogLines excludes ntp_dig tags to avoid duplication`() {
        val raw = listOf(
            "12-06 18:34:50.100  1000  1000 I ntp_dig/DNS: Resolved pool.ntp.org",
            "12-06 18:34:50.200  1000  1000 W Chromium: Sandbox dead",
            "12-06 18:34:50.300  1000  1000 E ntp_dig/CURL: Curl failed",
        )

        val filtered = LogExporter.filterOutMirroredAppLogLines(raw)
        assertEquals(listOf("12-06 18:34:50.200  1000  1000 W Chromium: Sandbox dead"), filtered)
    }

    @Test
    fun `collectProcessLogcatLines returns empty list when command throws`() = runTest {
        val lines = LogExporter.collectProcessLogcatLines(
            pid = 999,
            commandRunner = { throw RuntimeException("logcat unavailable") },
        )
        assertTrue(lines.isEmpty())
    }

    @Test
    fun `formatExportContent includes customDnsEnabled boolean without exposing raw DNS IP`() {
        val meta = sampleMetadata.copy(customDnsEnabled = true)
        val text = LogExporter.formatExportContent(
            entries = emptyList(),
            metadata = meta,
        )
        assertTrue(text.contains("Custom DNS Active: true"))
        assertFalse(text.contains("1.0.0.1"))
        assertFalse(text.contains("8.8.8.8"))

        val disabledText = LogExporter.formatExportContent(
            entries = emptyList(),
            metadata = sampleMetadata.copy(customDnsEnabled = false),
        )
        assertTrue(disabledText.contains("Custom DNS Active: false"))
    }

    @Test
    fun `runLogcatProcess collects multi-line output and handles slow draining streams without data race`() {
        val burstLines = LogExporter.runLogcatProcess(
            listOf("sh", "-c", "i=1; while [ \$i -le 100 ]; do echo \"line_\$i\"; i=\$((i+1)); done"),
        )
        assertEquals(100, burstLines.size)
        assertEquals("line_1", burstLines.first())
        assertEquals("line_100", burstLines.last())

        // Timeout case (exceeds LOGCAT_TIMEOUT_MS = 2000ms) while streaming lines continuously
        val timedOutLines = LogExporter.runLogcatProcess(
            listOf("sh", "-c", "echo first_line; exec sleep 10"),
        )
        assertTrue(timedOutLines.contains("first_line"))
    }
}
