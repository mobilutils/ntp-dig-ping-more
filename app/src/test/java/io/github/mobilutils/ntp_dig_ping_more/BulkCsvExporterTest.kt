package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/**
 * Unit tests for [BulkCsvExporter] verifying the canonical 16-column `;`-delimited
 * RFC-4180 CSV schema, single-line invariant, ASCII `[REDACTED]` masking, spreadsheet
 * formula-injection guard, verdict/error_states taxonomy, custom DNS (`#195`) placement,
 * and legacy `telemetry == null` fallback extraction.
 */
class BulkCsvExporterTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    private val fixedTs = 1766217600000L // 2025-12-20 08:00:00 UTC

    @Test
    fun `export emits exact 16-column semicolon header`() {
        val csv = BulkCsvExporter.export(emptyList(), fallbackClockMs = fixedTs, timeZone = utc)
        assertEquals(
            "time;step_name;tool;hostname;resolved_ip;port;protocol;network_type;" +
                "result;error_states;time_to_run_ms;returned_string;tool_parameters;" +
                "tool_command_invocation;tool_full_output;global_params",
            csv,
        )
        assertEquals(16, csv.split(';').size)
        assertFalse(csv.startsWith("\uFEFF")) // no UTF-8 BOM
    }

    @Test
    fun `export enforces one physical line per command and RFC-4180 quoting`() {
        val results = listOf(
            BulkCommandSuccess(
                commandName = "step;with\"quotes",
                command = "dig @1.1.1.1 example.com",
                outputLines = listOf(
                    "[2025-12-20 08:00:00] dig @1.1.1.1 example.com\r\nline2",
                    ";; SERVER: 1.1.1.1",
                    ";; example.com. 300 IN TXT \"v=spf1; include:mail.example.com\"",
                ),
                durationMs = 42L,
                executedAtMs = fixedTs,
                telemetry = BulkCommandTelemetry(
                    tool = "dig",
                    hostname = "example.com",
                    resolvedIp = "1.1.1.1",
                    port = "53",
                    protocol = BulkProtocol.DNS_UDP,
                    networkType = "Wi-Fi",
                    returnedSummary = "1 record; \"SPF\"",
                    toolParameters = "@1.1.1.1",
                    invokedCommand = "dig @1.1.1.1 example.com",
                ),
            ),
            BulkCommandSuccess(
                commandName = "dev",
                command = "device-info",
                outputLines = listOf("Device Name: Pixel 8", "App DNS Override: 1.0.0.1 (App Settings)"),
                durationMs = 10L,
                executedAtMs = fixedTs,
            ),
        )

        val csv = BulkCsvExporter.export(results, fallbackClockMs = fixedTs, timeZone = utc)
        assertFalse("CSV must not contain raw CR", csv.contains('\r'))

        val lines = csv.lines()
        assertEquals("Expected header + 2 rows", 3, lines.size)

        val row1 = parseRfc4180SemicolonRow(lines[1])
        assertEquals(16, row1.size)
        assertEquals("2025-12-20 08:00:00", row1[0])
        assertEquals("step;with\"quotes", row1[1])
        assertEquals("dig", row1[2])
        assertEquals("example.com", row1[3])
        assertEquals("1.1.1.1", row1[4])
        assertEquals("53", row1[5])
        assertEquals("DNS/UDP", row1[6])
        assertEquals("Wi-Fi", row1[7])
        assertEquals("OK", row1[8])
        assertEquals("", row1[9])
        assertEquals("42", row1[10])
        assertEquals("1 record; \"SPF\"", row1[11])
        assertEquals("@1.1.1.1", row1[12])
        assertEquals("dig @1.1.1.1 example.com", row1[13])
        assertTrue(row1[14].contains("\\nline2\\n;; SERVER: 1.1.1.1\\n"))
        assertTrue(row1[14].contains("\"v=spf1; include:mail.example.com\""))
    }

    @Test
    fun `export masks secrets with ASCII REDACTED across all columns and replaces bullets`() {
        val preMasked = SensitiveHeaderHelper.maskCurlCommand(
            """curl -H "Authorization: Bearer secret123" https://api.corp/health"""
        )
        val results = listOf(
            BulkCommandWarning(
                commandName = "auth_check",
                command = preMasked,
                outputLines = listOf(
                    "Running curl -H \"X-Api-Key: leaked-key\" -H \"X-Probe: ok\" https://api.corp/health",
                    "> Authorization: Bearer leaked-header",
                    "< Set-Cookie: session=leaked-cookie",
                    "> X-Probe: ok",
                    "Cookie: leaked-raw",
                    "HTTP 401",
                ),
                durationMs = 88L,
                executedAtMs = fixedTs,
                telemetry = BulkCommandTelemetry(
                    tool = "curl",
                    hostname = "api.corp",
                    resolvedIp = "203.0.113.10",
                    port = "443",
                    protocol = BulkProtocol.HTTPS,
                    networkType = "Cellular+VPN",
                    errorStates = listOf(BulkErrorState.TLS_BYPASSED_INSECURE.name, BulkErrorState.httpCode(401)),
                    returnedSummary = "Authorization: Bearer leaked-summary",
                    toolParameters = """-H "Authorization: Bearer leaked-param" -H "X-Probe: ok" -k""",
                    invokedCommand = """curl -H "Authorization: Bearer leaked-invoked" -H "X-Probe: ok" -k https://api.corp/health""",
                    appliedGlobalParams = listOf("proxy=10.0.0.1:8080", "timeout=15s"),
                ),
            ),
        )

        val csv = BulkCsvExporter.export(results, fallbackClockMs = fixedTs, timeZone = utc)
        assertFalse("Must never contain UTF-8 bullet mask", csv.contains(SensitiveHeaderHelper.MASK))
        assertFalse("Must never contain secret123", csv.contains("secret123"))
        assertFalse("Must never contain leaked-key", csv.contains("leaked-key"))
        assertFalse("Must never contain leaked-header", csv.contains("leaked-header"))
        assertFalse("Must never contain leaked-cookie", csv.contains("leaked-cookie"))
        assertFalse("Must never contain leaked-raw", csv.contains("leaked-raw"))
        assertFalse("Must never contain leaked-summary", csv.contains("leaked-summary"))
        assertFalse("Must never contain leaked-param", csv.contains("leaked-param"))
        assertFalse("Must never contain leaked-invoked", csv.contains("leaked-invoked"))

        val row = parseRfc4180SemicolonRow(csv.lines()[1])
        assertEquals(16, row.size)
        assertEquals("WARNING", row[8])
        assertEquals("TLS_BYPASSED_INSECURE|HTTP_401", row[9])
        assertEquals("Authorization: [REDACTED]", row[11])
        assertTrue(row[12].contains("Authorization: [REDACTED]"))
        assertTrue(row[12].contains("X-Probe: ok"))
        assertTrue(row[12].contains("-k"))
        assertTrue(row[13].contains("Authorization: [REDACTED]"))
        assertTrue(row[14].contains("X-Api-Key: [REDACTED]"))
        assertTrue(row[14].contains("> Authorization: [REDACTED]"))
        assertTrue(row[14].contains("< Set-Cookie: [REDACTED]"))
        assertTrue(row[14].contains("> X-Probe: ok"))
        assertTrue(row[14].contains("Cookie: [REDACTED]"))
        assertEquals("proxy=10.0.0.1:8080,timeout=15s", row[15])
    }

    @Test
    fun `formula trigger guard prefixes untrusted triggers without touching negative numbers or CLI flags`() {
        assertEquals("'=CMD|' /C calc'!A0", BulkCsvExporter.neutralizeFormulaTrigger("=CMD|' /C calc'!A0"))
        assertEquals("'+1+1", BulkCsvExporter.neutralizeFormulaTrigger("+1+1"))
        assertEquals("'@SUM(A1:A2)", BulkCsvExporter.neutralizeFormulaTrigger("@SUM(A1:A2)"))
        assertEquals("'\tformula", BulkCsvExporter.neutralizeFormulaTrigger("\tformula"))
        assertEquals("'\rformula", BulkCsvExporter.neutralizeFormulaTrigger("\rformula"))

        assertEquals("-5", BulkCsvExporter.neutralizeFormulaTrigger("-5"))
        assertEquals("-12.4 ms", BulkCsvExporter.neutralizeFormulaTrigger("-12.4 ms"))
        assertEquals("-c 4", BulkCsvExporter.neutralizeFormulaTrigger("-c 4"))

        val results = listOf(
            BulkCommandSuccess(
                commandName = "evil",
                command = "dig @8.8.8.8 example.com",
                outputLines = listOf("=HYPERLINK(\"https://evil.example\")"),
                durationMs = 12L,
                executedAtMs = fixedTs,
                telemetry = BulkCommandTelemetry(
                    tool = "dig",
                    hostname = "=evil.host",
                    resolvedIp = "8.8.8.8",
                    port = "53",
                    protocol = BulkProtocol.DNS_UDP,
                    returnedSummary = "+malicious()",
                    toolParameters = "@8.8.8.8",
                    invokedCommand = "dig @8.8.8.8 example.com",
                ),
            ),
            BulkCommandSuccess(
                commandName = "ntp_neg",
                command = "ntp -p 123 pool.ntp.org",
                outputLines = listOf("-12.4 ms"),
                durationMs = 30L,
                executedAtMs = fixedTs,
                telemetry = BulkCommandTelemetry(
                    tool = "ntp",
                    hostname = "pool.ntp.org",
                    port = "123",
                    protocol = BulkProtocol.UDP,
                    returnedSummary = "-12.4 ms",
                    toolParameters = "-p 123",
                    invokedCommand = "ntp -p 123 pool.ntp.org",
                ),
            ),
        )

        val lines = BulkCsvExporter.export(results, fallbackClockMs = fixedTs, timeZone = utc).lines()
        val evilRow = parseRfc4180SemicolonRow(lines[1])
        assertEquals("'=evil.host", evilRow[3])
        assertEquals("'+malicious()", evilRow[11])
        assertEquals("@8.8.8.8", evilRow[12])
        assertEquals("'=HYPERLINK(\"https://evil.example\")", evilRow[14])

        val ntpRow = parseRfc4180SemicolonRow(lines[2])
        assertEquals("-12.4 ms", ntpRow[11])
        assertEquals("-p 123", ntpRow[12])
        assertEquals("-12.4 ms", ntpRow[14])
    }

    @Test
    fun `all 6 canonical verdicts and co-occurring error states export cleanly`() {
        val results = listOf(
            BulkCommandSuccess("s1", "ntp pool.ntp.org", listOf("ok"), 11L, executedAtMs = fixedTs),
            BulkCommandWarning(
                "w1",
                "checkcert expired.example.com",
                listOf("Status: UNTRUSTED - self-signed", "Expired: 2025-01-01"),
                22L,
                executedAtMs = fixedTs,
            ),
            BulkCommandClosed("c1", "port-scan -p 80,443 closed.example.com", listOf("No open ports found."), 33L, executedAtMs = fixedTs),
            BulkCommandError(
                "e1",
                "bogus foo",
                "Unknown command 'bogus'.",
                executedAtMs = fixedTs,
                durationMs = 0L,
            ),
            BulkCommandTimeout("t1", "ping -c 4 slow.example.com", executedAtMs = fixedTs, durationMs = 5000L),
            BulkCommandCancelled("x1", "sleep 60", executedAtMs = fixedTs, durationMs = 1200L),
            BulkCommandComment("n1", "comment 'audit note'", "audit note", executedAtMs = fixedTs),
        )

        val lines = BulkCsvExporter.export(results, fallbackClockMs = fixedTs, timeZone = utc).lines()
        assertEquals(8, lines.size)

        val rows = lines.drop(1).map { parseRfc4180SemicolonRow(it) }
        assertEquals("OK", rows[0][8])
        assertEquals("", rows[0][9])

        assertEquals("WARNING", rows[1][8])
        assertEquals("CERT_UNTRUSTED|CERT_EXPIRED", rows[1][9])

        assertEquals("CLOSED", rows[2][8])
        assertEquals("ALL_PORTS_CLOSED", rows[2][9])
        assertEquals("80,443", rows[2][5])

        assertEquals("ERROR", rows[3][8])
        assertEquals("UNKNOWN_COMMAND", rows[3][9])

        assertEquals("ERROR", rows[4][8])
        assertEquals("COMMAND_TIMEOUT", rows[4][9])
        assertEquals("5000", rows[4][10])

        assertEquals("CANCELLED", rows[5][8])
        assertEquals("CANCELLED", rows[5][9])
        assertEquals("1200", rows[5][10])

        assertEquals("INFO", rows[6][8])
        assertEquals("", rows[6][9])
        assertEquals("audit note", rows[6][11])
    }

    @Test
    fun `custom dns-server appears in tool_parameters when per-command and global_params when inherited`() {
        val perCmd = BulkCommandSuccess(
            commandName = "flag_dns",
            command = "ping --dns-server 8.8.8.8:5353 example.com",
            outputLines = listOf("Resolved example.com -> 93.184.215.14 via 8.8.8.8:5353 (--dns-server)"),
            durationMs = 20L,
            executedAtMs = fixedTs,
            telemetry = BulkCommandTelemetry(
                tool = "ping",
                hostname = "example.com",
                resolvedIp = "93.184.215.14",
                protocol = BulkProtocol.ICMP,
                networkType = "Wi-Fi",
                returnedSummary = "0% packet loss",
                toolParameters = "--dns-server 8.8.8.8:5353",
                invokedCommand = "ping --dns-server 8.8.8.8:5353 example.com",
                appliedGlobalParams = listOf("timeout=10s"),
            ),
        )
        val inherited = BulkCommandSuccess(
            commandName = "batch_dns",
            command = "ntp pool.ntp.org",
            outputLines = listOf("Resolved IP: 162.159.200.1"),
            durationMs = 35L,
            executedAtMs = fixedTs,
            telemetry = BulkCommandTelemetry(
                tool = "ntp",
                hostname = "pool.ntp.org",
                resolvedIp = "162.159.200.1",
                port = "123",
                protocol = BulkProtocol.UDP,
                networkType = "Wi-Fi",
                returnedSummary = "offset=2ms rtt=18ms",
                toolParameters = "",
                invokedCommand = "ntp pool.ntp.org",
                appliedGlobalParams = listOf("dns-server=1.0.0.1", "timeout=10s"),
            ),
        )

        val rows = BulkCsvExporter.export(listOf(perCmd, inherited), fallbackClockMs = fixedTs, timeZone = utc)
            .lines().drop(1).map { parseRfc4180SemicolonRow(it) }

        assertEquals("--dns-server 8.8.8.8:5353", rows[0][12])
        assertEquals("timeout=10s", rows[0][15])

        assertEquals("", rows[1][12])
        assertEquals("dns-server=1.0.0.1,timeout=10s", rows[1][15])
    }

    @Test
    fun `legacy fixtures without telemetry infer tool, hostname, port, protocol, and resolved IP`() {
        val results = listOf(
            BulkCommandSuccess(
                "p6",
                "ping6 -c 2 example.com",
                listOf("PING example.com (2606:2800:21f:cb07:6820:80da:af6b:8b2c): 56 data bytes", "0% packet loss"),
                40L,
                isIpv6 = true,
            ),
            BulkCommandSuccess(
                "d1",
                "dig @1.0.0.1:5353 example.com --type AAAA",
                listOf(";; SERVER: 1.0.0.1:5353"),
                25L,
            ),
            BulkCommandSuccess(
                "c1",
                "curl -I https://example.com/status",
                listOf("HTTP 200"),
                50L,
                isProxyfied = true,
            ),
        )

        val rows = BulkCsvExporter.export(results, fallbackClockMs = fixedTs, timeZone = utc)
            .lines().drop(1).map { parseRfc4180SemicolonRow(it) }

        assertEquals("ping", rows[0][2])
        assertEquals("example.com", rows[0][3])
        assertEquals("2606:2800:21f:cb07:6820:80da:af6b:8b2c", rows[0][4])
        assertEquals("ICMPv6", rows[0][6])
        assertEquals("ipv6", rows[0][15])

        assertEquals("dig", rows[1][2])
        assertEquals("example.com", rows[1][3])
        assertEquals("1.0.0.1", rows[1][4])
        assertEquals("5353", rows[1][5])
        assertEquals("DNS/UDP", rows[1][6])

        assertEquals("curl", rows[2][2])
        assertEquals("example.com", rows[2][3])
        assertEquals("via-proxy", rows[2][4])
        assertEquals("443", rows[2][5])
        assertEquals("HTTPS", rows[2][6])
        assertTrue(rows[2][12].contains("path=/status"))
        assertEquals("proxy", rows[2][15])
    }

    /** Minimal strict RFC-4180 parser for `;`-delimited single-line rows. */
    private fun parseRfc4180SemicolonRow(line: String): List<String> {
        val out = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        field.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    ';' -> {
                        out.add(field.toString())
                        field.clear()
                    }
                    '"' -> inQuotes = true
                    else -> field.append(c)
                }
            }
            i++
        }
        out.add(field.toString())
        assertFalse("Unclosed quote in CSV row: $line", inQuotes)
        return out
    }
}
