package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BulkComparisonBuilderTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        PendingBulkLaunchStore.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `buildTables_extractsMetricsAcrossAllSevenTools_onlyWhenTwoOrMorePerTool`() {
        val results = listOf(
            BulkCommandComment("note", "comment \"start\"", "start"),
            // NTP x2
            BulkCommandSuccess(
                commandName = "ntp1",
                command = "ntp pool.ntp.org",
                outputLines = listOf(
                    "[2026-01-01 00:00:00] ntp pool.ntp.org",
                    "[2026-01-01 00:00:00] Status: SUCCESS (42ms)",
                    "  Clock Offset: -12 ms",
                    "  Round-Trip:   35 ms",
                ),
                durationMs = 42L,
            ),
            BulkCommandSuccess(
                commandName = "ntp2",
                command = "ntp -p 1123 time.cloudflare.com",
                outputLines = listOf(
                    "[2026-01-01 00:00:00] ntp -p 1123 time.cloudflare.com",
                    "[2026-01-01 00:00:00] Status: SUCCESS (18ms)",
                    "  Clock Offset: 3 ms",
                    "  Round-Trip:   14 ms",
                ),
                durationMs = 18L,
            ),
            // Ping x2
            BulkCommandSuccess(
                commandName = "ping1",
                command = "ping -c 3 1.1.1.1",
                outputLines = listOf(
                    "3 packets transmitted, 3 received, 0% packet loss, time 200ms",
                    "rtt min/avg/max/mdev = 4.1/5.2/6.3/0.5 ms",
                ),
                durationMs = 205L,
            ),
            BulkCommandError(
                commandName = "ping2",
                command = "ping -c 3 192.0.2.1",
                errorMessage = "3 packets transmitted, 0 received, 100% packet loss",
            ),
            // HTTPS Cert x2 (1 valid, 1 expired warning)
            BulkCommandSuccess(
                commandName = "cert1",
                command = "checkcert -p 443 example.com",
                outputLines = listOf(
                    "  Subject: CN=example.com",
                    "  Days until expiry: 85",
                ),
                durationMs = 120L,
            ),
            BulkCommandWarning(
                commandName = "cert2",
                command = "checkcert -p 8443 expired.example.com",
                outputLines = listOf(
                    "  Subject: CN=expired.example.com",
                    "  Expired: 2025-01-01",
                    "  Days until expiry: -14",
                ),
                durationMs = 95L,
            ),
            // Curl x2
            BulkCommandSuccess(
                commandName = "curl1",
                command = "curl -I https://example.com",
                outputLines = listOf("[t] Status: SUCCESS - HTTP 200 (60ms)"),
                durationMs = 60L,
            ),
            BulkCommandWarning(
                commandName = "curl2",
                command = "curl -I https://example.com/missing",
                outputLines = listOf("[t] Status: WARNING - HTTP 404 (45ms)"),
                durationMs = 45L,
            ),
            // DIG x2 (1 success, 1 warning no matching records)
            BulkCommandSuccess(
                commandName = "dig1",
                command = "dig @1.1.1.1 example.com",
                outputLines = listOf(
                    ";; SERVER: 1.1.1.1",
                    ";; QUESTION: example.com. IN A",
                    ";; example.com. 300 IN A 93.184.216.34",
                    ";; example.com. 300 IN A 93.184.216.35",
                ),
                durationMs = 22L,
            ),
            BulkCommandWarning(
                commandName = "dig2",
                command = "dig example.com",
                outputLines = listOf(";; SERVER: 8.8.8.8"),
                durationMs = 19L,
            ),
            // Port scan x2 (1 open, 1 closed)
            BulkCommandSuccess(
                commandName = "scan1",
                command = "port-scan -p 80,443 example.com",
                outputLines = listOf("  Open ports: 80, 443"),
                durationMs = 110L,
            ),
            BulkCommandClosed(
                commandName = "scan2",
                command = "port-scan -p 22 example.com",
                outputLines = listOf("  No open ports found."),
                durationMs = 2000L,
            ),
            // Traceroute x1 (should NOT appear because count < 2)
            BulkCommandSuccess(
                commandName = "trace1",
                command = "tracert example.com",
                outputLines = listOf("  Reachable hops: 8, Destination reached: true"),
                durationMs = 500L,
            ),
        )

        val tables = BulkComparisonBuilder.buildTables(results)
        assertEquals(
            listOf(
                PresetFeature.NTP,
                PresetFeature.DIG,
                PresetFeature.PING,
                PresetFeature.PORT_SCANNER,
                PresetFeature.HTTPS_CERT,
                PresetFeature.CURL,
            ),
            tables.map { it.feature },
        )

        val ntp = tables.first { it.feature == PresetFeature.NTP }
        assertEquals(listOf("ntp1", "pool.ntp.org", "OK", "-12", "35"), ntp.rows[0].cells)
        assertEquals(listOf("ntp2", "time.cloudflare.com:1123", "OK", "3", "14"), ntp.rows[1].cells)

        val ping = tables.first { it.feature == PresetFeature.PING }
        assertEquals(listOf("ping1", "1.1.1.1", "OK", "0%", "4.1/5.2/6.3"), ping.rows[0].cells)
        assertEquals(listOf("ping2", "192.0.2.1", "ERROR", "100%", "-"), ping.rows[1].cells)

        val cert = tables.first { it.feature == PresetFeature.HTTPS_CERT }
        assertEquals(listOf("cert1", "example.com", "OK", "85", "example.com"), cert.rows[0].cells)
        assertEquals(listOf("cert2", "expired.example.com:8443", "WARN", "-14", "expired.example.com"), cert.rows[1].cells)

        val curl = tables.first { it.feature == PresetFeature.CURL }
        assertEquals(listOf("curl1", "https://example.com", "OK", "200", "60"), curl.rows[0].cells)
        assertEquals(listOf("curl2", "https://example.com/missing", "WARN", "404", "45"), curl.rows[1].cells)

        val dig = tables.first { it.feature == PresetFeature.DIG }
        assertEquals(listOf("dig1", "example.com @1.1.1.1", "OK", "2", "22"), dig.rows[0].cells)
        assertEquals(listOf("dig2", "example.com", "WARN", "0", "19"), dig.rows[1].cells)

        val scan = tables.first { it.feature == PresetFeature.PORT_SCANNER }
        assertEquals(listOf("scan1", "example.com", "OK", "80, 443", "110"), scan.rows[0].cells)
        assertEquals(listOf("scan2", "example.com", "CLOSED", "0", "2000"), scan.rows[1].cells)
    }

    @Test
    fun `generateOutputContent_includesComparisonAboveSummary_andCsvRemainsUnchanged`() {
        val mockContext = mockk<Context>(relaxed = true)
        every { mockContext.contentResolver.openInputStream(any()) } returns null
        val vm = BulkActionsViewModel(mockContext, mockk(relaxed = true))

        val results = listOf(
            BulkCommandSuccess(
                commandName = "ntp1",
                command = "ntp pool.ntp.org",
                outputLines = listOf("  Clock Offset: -5 ms", "  Round-Trip:   20 ms"),
                durationMs = 25L,
            ),
            BulkCommandSuccess(
                commandName = "ntp2",
                command = "ntp time.google.com",
                outputLines = listOf("  Clock Offset: 2 ms", "  Round-Trip:   15 ms"),
                durationMs = 20L,
            ),
        )

        val txtReport = vm.generateOutputContent(results)
        val cmpIndex = txtReport.indexOf("── COMPARISON (NTP)")
        val summaryIndex = txtReport.indexOf("── SUMMARY")
        assertTrue(cmpIndex >= 0)
        assertTrue(summaryIndex > cmpIndex)
        assertTrue(txtReport.contains("Offset (ms)"))
        assertTrue(txtReport.contains("-5"))

        val csv = vm.generateCsvContent(results)
        val csvLines = csv.lines()
        assertEquals(BulkCsvExporter.HEADER, csvLines[0])
        assertEquals(3, csvLines.size)
        assertTrue(csvLines[1].contains(";ntp1;ntp;pool.ntp.org;"))
    }

    @Test
    fun `extractTarget skips --dns-server across features and displays @spec in DIG Query column`() {
        val results = listOf(
            BulkCommandSuccess("ping_cf", "ping --dns-server 1.0.0.1 example.com", listOf("0% packet loss", "rtt min/avg/max/mdev = 10/12/15/1 ms"), 100L),
            BulkCommandSuccess("ping_gg", "ping --dns-server 8.8.8.8 example.org", listOf("0% packet loss", "rtt min/avg/max/mdev = 11/13/16/1 ms"), 100L),
            BulkCommandSuccess("dig_cf", "dig --dns-server 1.0.0.1 example.com", listOf(";; SERVER: 1.0.0.1", ";; example.com. 60 IN A 93.184.216.34"), 20L),
            BulkCommandSuccess("dig_gg", "dig --dns-server=8.8.8.8:5353 example.com", listOf(";; SERVER: 8.8.8.8:5353", ";; example.com. 60 IN A 93.184.216.34"), 25L),
            BulkCommandSuccess("ntp_cf", "ntp --dns-server 1.0.0.1 pool.ntp.org", listOf("  Clock Offset: 1 ms", "  Round-Trip: 12 ms"), 30L),
            BulkCommandSuccess("ntp_gg", "ntp --dns-server=8.8.8.8 time.google.com", listOf("  Clock Offset: 2 ms", "  Round-Trip: 14 ms"), 35L),
            BulkCommandSuccess("curl_cf", "curl --dns-server 1.0.0.1 https://example.com", listOf("HTTP 200"), 40L),
            BulkCommandSuccess("curl_gg", "curl --dns-server 8.8.8.8 https://example.org", listOf("HTTP 200"), 45L),
        )

        val tables = BulkComparisonBuilder.buildTables(results).associateBy { it.feature }
        assertEquals("example.com", tables[PresetFeature.PING]!!.rows[0].cells[1])
        assertEquals("example.org", tables[PresetFeature.PING]!!.rows[1].cells[1])
        assertEquals("example.com @1.0.0.1", tables[PresetFeature.DIG]!!.rows[0].cells[1])
        assertEquals("example.com @8.8.8.8:5353", tables[PresetFeature.DIG]!!.rows[1].cells[1])
        assertEquals("pool.ntp.org", tables[PresetFeature.NTP]!!.rows[0].cells[1])
        assertEquals("time.google.com", tables[PresetFeature.NTP]!!.rows[1].cells[1])
        assertEquals("https://example.com", tables[PresetFeature.CURL]!!.rows[0].cells[1])
        assertEquals("https://example.org", tables[PresetFeature.CURL]!!.rows[1].cells[1])
    }

    @Test
    fun `buildTables maps BulkCommandCancelled to CANCELLED comparison status`() {
        val results = listOf(
            BulkCommandSuccess("p1", "ping 1.1.1.1", listOf("0% packet loss", "rtt min/avg/max/mdev = 1/2/3/0 ms"), 50L),
            BulkCommandCancelled("p2", "ping 8.8.8.8", durationMs = 12L),
        )
        val table = BulkComparisonBuilder.buildTables(results).single()
        assertEquals(BulkComparisonStatus.CANCELLED, table.rows[1].status)
        assertEquals("CANCELLED", table.rows[1].cells[2])
    }
}
