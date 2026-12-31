package io.github.mobilutils.ntp_dig_ping_more.history

import io.github.mobilutils.ntp_dig_ping_more.BulkRunHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.BulkStepOutcome
import io.github.mobilutils.ntp_dig_ping_more.BulkStepSnapshot
import io.github.mobilutils.ntp_dig_ping_more.CertHistoryStatus
import io.github.mobilutils.ntp_dig_ping_more.CurlHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.DigHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.DigRecordType
import io.github.mobilutils.ntp_dig_ping_more.DigStatus
import io.github.mobilutils.ntp_dig_ping_more.GoogleTimeSyncHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.LanScannerHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.NtpHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.PingHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.PingStatus
import io.github.mobilutils.ntp_dig_ping_more.PortScannerHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.TracerouteHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.TracerouteStatus
import io.github.mobilutils.ntp_dig_ping_more.di.ToolHistoryStores
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class ActivityRepositoryTest {

    private val utc = ZoneOffset.UTC

    @Test
    fun `maps all 9 tool history entries plus bulk run to RunRecord`() {
        val ntp = NtpHistoryEntry("2026/12/31 10:00:01", "pool.ntp.org", 123, success = true, isIpv6 = true)
            .toRunRecord(zoneId = utc)
        assertEquals(ToolId.NTP, ntp.tool)
        assertEquals("pool.ntp.org", ntp.target)
        assertEquals(RunOutcome.SUCCESS, ntp.outcome)
        assertTrue(ntp.isIpv6)
        assertEquals("pool.ntp.org", ntp.rerunTargetArg)

        val dig = DigHistoryEntry(
            timestamp = "2026/12/31 10:00:02",
            dnsServer = "1.1.1.1",
            fqdn = "example.com",
            status = DigStatus.FAILED,
            recordTypes = listOf(DigRecordType.A, DigRecordType.AAAA),
        ).toRunRecord(zoneId = utc)
        assertEquals(ToolId.DIG, dig.tool)
        assertEquals(RunOutcome.FAILURE, dig.outcome)
        assertEquals("example.com", dig.rerunTargetArg)

        val ping = PingHistoryEntry("2026/12/31 10:00:03", "8.8.8.8", PingStatus.PARTIAL, forceIpv4 = true)
            .toRunRecord(zoneId = utc)
        assertEquals(ToolId.PING, ping.tool)
        assertEquals(RunOutcome.WARNING, ping.outcome)
        assertTrue(ping.isForcedIpv4)

        val trace = TracerouteHistoryEntry("2026/12/31 10:00:04", "1.1.1.1", TracerouteStatus.ALL_FAILED, maxHops = 20)
            .toRunRecord(zoneId = utc)
        assertEquals(ToolId.TRACEROUTE, trace.tool)
        assertEquals(RunOutcome.FAILURE, trace.outcome)
        assertTrue(trace.summary.contains("20"))

        val portScan = PortScannerHistoryEntry("2026/12/31 10:00:05", "scan.local", "80,443", PortScannerProtocol.TCP, openPortsCount = 2)
            .toRunRecord(zoneId = utc)
        assertEquals(ToolId.PORT_SCAN, portScan.tool)
        assertEquals(RunOutcome.SUCCESS, portScan.outcome)
        assertTrue(portScan.summary.contains("2 open"))

        val portScanZero = PortScannerHistoryEntry("2026/12/31 10:00:05", "scan.local", "22", PortScannerProtocol.TCP, openPortsCount = 0)
            .toRunRecord(zoneId = utc)
        assertEquals(RunOutcome.WARNING, portScanZero.outcome)

        val lanScan = LanScannerHistoryEntry("2026/12/31 10:00:06", "Quick Scan", "192.168.1.0/24", activeHostsCount = 5)
            .toRunRecord(zoneId = utc)
        assertEquals(ToolId.LAN_SCAN, lanScan.tool)
        assertEquals("192.168.1.0/24", lanScan.target)
        assertEquals(RunOutcome.SUCCESS, lanScan.outcome)
        assertNull(lanScan.rerunTargetArg)

        val gts = GoogleTimeSyncHistoryEntry("2026/12/31 10:00:07", "http://clients2.google.com/time/1/current", offsetMs = -12, rttMs = 40, success = true, isProxyfied = true)
            .toRunRecord(zoneId = utc)
        assertEquals(ToolId.GOOGLE_TIME_SYNC, gts.tool)
        assertEquals(RunOutcome.SUCCESS, gts.outcome)
        assertTrue(gts.isProxyfied)
        assertNull(gts.rerunTargetArg)

        val cert = HttpsCertHistoryEntry("2026/12/31 10:00:08", "example.com", 8443, CertHistoryStatus.EXPIRING_SOON, "valid · 7d", isProxyfied = true)
            .toRunRecord(zoneId = utc)
        assertEquals(ToolId.HTTPS_CERT, cert.tool)
        assertEquals("example.com:8443", cert.target)
        assertEquals(RunOutcome.WARNING, cert.outcome)
        assertTrue(cert.isProxyfied)
        assertEquals("example.com", cert.rerunTargetArg)

        val curlOk = CurlHistoryEntry(
            timestamp = "2026/12/31 10:00:09",
            target = "api.example.com/health",
            https = true,
            verbose = false,
            head = true,
            include = false,
            followRedirects = true,
            insecure = false,
            timing = false,
            compressed = false,
            headersRaw = "Authorization: ••••••",
            userAgent = "ua",
            statusLabel = "HTTP 200",
            proxyUsed = true,
        ).toRunRecord(zoneId = utc)
        assertEquals(ToolId.CURL, curlOk.tool)
        assertEquals(RunOutcome.SUCCESS, curlOk.outcome)
        assertTrue(curlOk.isProxyfied)

        val curlWarn = curlOk.copy(target = "api.example.com/404")
        val curl404 = CurlHistoryEntry(
            timestamp = "2026/12/31 10:00:09",
            target = curlWarn.target,
            https = true,
            verbose = false,
            head = false,
            include = false,
            followRedirects = false,
            insecure = false,
            timing = false,
            compressed = false,
            headersRaw = "",
            userAgent = "",
            statusLabel = "HTTP 404",
        ).toRunRecord(zoneId = utc)
        assertEquals(RunOutcome.WARNING, curl404.outcome)

        val curlErr = CurlHistoryEntry(
            timestamp = "2026/12/31 10:00:09",
            target = "api.example.com/down",
            https = true,
            verbose = false,
            head = false,
            include = false,
            followRedirects = false,
            insecure = false,
            timing = false,
            compressed = false,
            headersRaw = "",
            userAgent = "",
            statusLabel = "curl (6)",
        ).toRunRecord(zoneId = utc)
        assertEquals(RunOutcome.FAILURE, curlErr.outcome)

        val bulk = BulkRunHistoryEntry(
            timestamp = "2026/12/31 10:00:10",
            configHash = "abc123",
            sourceLabel = "Morning Check",
            passedCount = 3,
            warningCount = 1,
            failedCount = 0,
            cancelledCount = 0,
            totalDurationMs = 1200,
            steps = listOf(
                BulkStepSnapshot("01_ping", "ping", "ping example.com", BulkStepOutcome.SUCCESS, 100, "ok"),
            ),
        ).toRunRecord(zoneId = utc)
        assertEquals(ToolId.BULK_ACTIONS, bulk.tool)
        assertEquals(RunOutcome.WARNING, bulk.outcome)
        assertEquals("Morning Check", bulk.target)
        assertNull(bulk.rerunTargetArg)
    }

    @Test
    fun `combines chronologically descending and filters by ALL, FAILURES_ONLY, and ToolId`() {
        val records = ActivityRepository.combineEntries(
            ntp = listOf(NtpHistoryEntry("2026/12/30 08:00:00", "ntp1.example", 123, success = true)),
            dig = listOf(DigHistoryEntry("2026/12/31 12:30:00", "8.8.8.8", "fail.example", DigStatus.FAILED)),
            ping = listOf(PingHistoryEntry("2026/12/31 09:15:00", "warn.example", PingStatus.PARTIAL)),
            bulkRuns = listOf(
                BulkRunHistoryEntry(
                    timestamp = "2026/12/31 14:00:00",
                    configHash = "hash",
                    sourceLabel = "CI Check",
                    passedCount = 1,
                    warningCount = 0,
                    failedCount = 1,
                    cancelledCount = 0,
                    totalDurationMs = 500,
                    steps = emptyList(),
                ),
            ),
            zoneId = utc,
        )

        assertEquals(
            listOf(ToolId.BULK_ACTIONS, ToolId.DIG, ToolId.PING, ToolId.NTP),
            records.map { it.tool },
        )
        assertFalse(records.any { it.tool == ToolId.DEVICE_INFO })

        val failures = ActivityRepository.filterRuns(records, filter = ActivityFilter.FAILURES_ONLY)
        assertEquals(listOf(ToolId.BULK_ACTIONS, ToolId.DIG), failures.map { it.tool })

        val onlyPing = ActivityRepository.filterRuns(records, filter = ActivityFilter.ALL, tool = ToolId.PING)
        assertEquals(listOf(ToolId.PING), onlyPing.map { it.tool })

        val deviceInfoFilter = ActivityRepository.filterRuns(records, filter = ActivityFilter.ALL, tool = ToolId.DEVICE_INFO)
        assertTrue(deviceInfoFilter.isEmpty())
    }

    @Test
    fun `runsFlow combines all 10 history stores and excludes DEVICE_INFO`() = runTest {
        val stores = mockk<ToolHistoryStores> {
            every { ntp.historyFlow } returns flowOf(listOf(NtpHistoryEntry("2026/12/31 10:00:00", "ntp.a", 123, true)))
            every { dig.historyFlow } returns flowOf(emptyList())
            every { ping.historyFlow } returns flowOf(listOf(PingHistoryEntry("2026/12/31 11:00:00", "host.b", PingStatus.ALL_FAILED)))
            every { traceroute.historyFlow } returns flowOf(emptyList())
            every { portScanner.historyFlow } returns flowOf(emptyList())
            every { lanScanner.historyFlow } returns flowOf(emptyList())
            every { googleTimeSync.historyFlow } returns flowOf(emptyList())
            every { httpsCert.historyFlow } returns flowOf(emptyList())
            every { curl.historyFlow } returns flowOf(emptyList())
            every { bulkRuns.historyFlow } returns flowOf(emptyList())
        }

        val repo = ActivityRepository(stores)
        val result = repo.runsFlow.first()
        assertEquals(listOf(ToolId.PING, ToolId.NTP), result.map { it.tool })
        assertFalse(result.any { it.tool == ToolId.DEVICE_INFO })
    }
}
