package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for [BulkActionsRepository.parseDigCommand].
 */
class BulkDigCommandParserTest {

    private fun parseDig(cmd: String): Pair<String, String> =
        BulkActionsRepository.parseDigCommand(cmd)

    // ── @server first (original working case) ────────────────────────

    @Test
    fun `digAtServerFirst_parsesCorrectly`() {
        val result = parseDig("dig @8.8.8.8 google.com")
        assertEquals(Pair("8.8.8.8", "google.com"), result)
    }

    @Test
    fun `digAtServerFirstWithTimeout_parsesCorrectly`() {
        val result = parseDig("dig @1.1.1.1 -t 30 example.com")
        assertEquals(Pair("1.1.1.1", "example.com"), result)
    }

    // ── @server last (the bug from #53) ──────────────────────────────

    @Test
    fun `digFqdnAtServerFirst_parsesCorrectly`() {
        val result = parseDig("dig google.com @8.8.8.8")
        assertEquals(Pair("8.8.8.8", "google.com"), result)
    }

    @Test
    fun `digFqdnAtServerWithTimeoutAfter_parsesCorrectly`() {
        val result = parseDig("dig example.com @1.1.1.1 -t 30")
        assertEquals(Pair("1.1.1.1", "example.com"), result)
    }

    @Test
    fun `digFqdnAtServerWithTimeoutBetween_parsesCorrectly`() {
        val result = parseDig("dig google.com @8.8.8.8 -t 10")
        assertEquals(Pair("8.8.8.8", "google.com"), result)
    }

    // ── No server specified ─────────────────────────────────────────

    @Test
    fun `digNoServer_parsesWithDefault`() {
        val result = parseDig("dig google.com")
        assertEquals(Pair("8.8.8.8", "google.com"), result)
    }

    @Test
    fun `digNoServerWithTimeoutAfter_parsesFqdnNotTimeoutValue`() {
        val result = parseDig("dig example.com -t 5")
        assertEquals(Pair("8.8.8.8", "example.com"), result)
    }

    @Test
    fun `digNoServerWithTimeoutBefore_parsesFqdn`() {
        val result = parseDig("dig -t 5 example.com")
        assertEquals(Pair("8.8.8.8", "example.com"), result)
    }

    @Test
    fun `digTimeoutBeforeServerAndFqdn_parsesCorrectly`() {
        val result = parseDig("dig -t 5 @1.1.1.1 example.com")
        assertEquals(Pair("1.1.1.1", "example.com"), result)
    }

    @Test
    fun `digTimeoutBeforeFqdnAndServer_parsesCorrectly`() {
        val result = parseDig("dig -t 5 example.com @1.1.1.1")
        assertEquals(Pair("1.1.1.1", "example.com"), result)
    }

    @Test
    fun `digNoServerNoFqdn_usesLastAsFqdn`() {
        // "dig" alone — last part is "dig" itself
        val result = parseDig("dig")
        assertEquals(Pair("8.8.8.8", "dig"), result)
    }

    // ── Edge cases ───────────────────────────────────────────────────

    @Test
    fun `digAtServerOnly_noFqdn_usesDefaultServerAndLastPart`() {
        // dig @8.8.8.8 alone — condition fails (serverIdx==1, no FQDN after), falls to else branch
        val result = parseDig("dig @8.8.8.8")
        assertEquals("8.8.8.8", result.first)
        // fqdn = parts.last() = "@8.8.8.8" — dnsjava will reject this as invalid domain
        assertEquals("@8.8.8.8", result.second)
    }

    @Test
    fun `digAtServerWithSubdomain_parsesCorrectly`() {
        val result = parseDig("dig @8.8.8.8 api.example.com")
        assertEquals(Pair("8.8.8.8", "api.example.com"), result)
    }

    @Test
    fun `digFqdnAtServerWithSubdomain_parsesCorrectly`() {
        val result = parseDig("dig api.cloudflare.com @1.0.0.1")
        assertEquals(Pair("1.0.0.1", "api.cloudflare.com"), result)
    }

    // ── Both formats produce same result ─────────────────────────────

    @Test
    fun `bothFormats_sameServerAndFqdn`() {
        val result1 = parseDig("dig @8.8.8.8 google.com")
        val result2 = parseDig("dig google.com @8.8.8.8")
        assertEquals(result1, result2)
    }

    @Test
    fun `bothFormats_sameServerAndFqdn_differentOrderings`() {
        val result1 = parseDig("dig @1.1.1.1 example.com")
        val result2 = parseDig("dig example.com @1.1.1.1")
        assertEquals(result1, result2)
    }

    @Test
    fun `bothFormats_withTimeout_sameResult`() {
        val result1 = parseDig("dig @8.8.8.8 -t 30 google.com")
        val result2 = parseDig("dig google.com @8.8.8.8 -t 30")
        assertEquals(result1, result2)
    }

    // ── Extended parser with --type / record types ───────────────────

    @Test
    fun `parseDigCommandFull_defaultsToAAndAAAA`() {
        val res = BulkActionsRepository.parseDigCommandFull("dig @1.1.1.1 example.com")
            as BulkActionsRepository.Companion.DigCommandParseResult.Success
        assertEquals("1.1.1.1", res.server)
        assertEquals("example.com", res.fqdn)
        assertEquals(DigRecordType.DEFAULT_SELECTION, res.recordTypes)
    }

    @Test
    fun `parseDigCommandFull_supportsCommaSeparatedTypeFlagAndEqualsForm`() {
        val res1 = BulkActionsRepository.parseDigCommandFull("dig @1.1.1.1 --type txt,mx example.com")
            as BulkActionsRepository.Companion.DigCommandParseResult.Success
        assertEquals("1.1.1.1", res1.server)
        assertEquals("example.com", res1.fqdn)
        assertEquals(listOf(DigRecordType.MX, DigRecordType.TXT), res1.recordTypes)

        val res2 = BulkActionsRepository.parseDigCommandFull("dig example.com --type=caa,any")
            as BulkActionsRepository.Companion.DigCommandParseResult.Success
        assertEquals("8.8.8.8", res2.server)
        assertEquals("example.com", res2.fqdn)
        assertEquals(listOf(DigRecordType.CAA, DigRecordType.ANY), res2.recordTypes)
    }

    @Test
    fun `parseDigCommandFull_supportsPositionalRecordTypesAfterFqdn`() {
        val res = BulkActionsRepository.parseDigCommandFull("dig example.com @9.9.9.9 -t 5 NS MX")
            as BulkActionsRepository.Companion.DigCommandParseResult.Success
        assertEquals("9.9.9.9", res.server)
        assertEquals("example.com", res.fqdn)
        assertEquals(listOf(DigRecordType.MX, DigRecordType.NS), res.recordTypes)
    }

    @Test
    fun `parseDigCommandFull_failsFastOnRecordTypePassedToTimeoutFlag`() {
        val res = BulkActionsRepository.parseDigCommandFull("dig example.com -t MX")
        assert(res is BulkActionsRepository.Companion.DigCommandParseResult.Error)
        val msg = (res as BulkActionsRepository.Companion.DigCommandParseResult.Error).message
        assert(msg.contains("--type MX"))
    }

    @Test
    fun `parseDigCommandFull_failsFastOnUnsupportedRecordTypeAndMissingFqdn`() {
        val badType = BulkActionsRepository.parseDigCommandFull("dig example.com --type SRV")
        assert(badType is BulkActionsRepository.Companion.DigCommandParseResult.Error)
        assert((badType as BulkActionsRepository.Companion.DigCommandParseResult.Error).message.contains("SRV"))

        val missingFqdn = BulkActionsRepository.parseDigCommandFull("dig @8.8.8.8 --type MX")
        assert(missingFqdn is BulkActionsRepository.Companion.DigCommandParseResult.Error)
    }

    @Test
    fun `parseDigCommandFull_normalizesCoOccurringAtServerAndDnsServerFlagAndRejectsConflicts`() {
        // Equivalent IPv4 with implicit vs explicit :53 succeeds
        val sameV4 = BulkActionsRepository.parseDigCommandFull("dig @1.0.0.1 --dns-server 1.0.0.1:53 example.com")
            as BulkActionsRepository.Companion.DigCommandParseResult.Success
        assertEquals("1.0.0.1", sameV4.server)
        assertEquals("1.0.0.1", sameV4.dnsServerSpec?.host)

        // Equivalent unbracketed vs bracketed IPv6 succeeds
        val sameV6 = BulkActionsRepository.parseDigCommandFull("dig @2001:4860:4860::8888 --dns-server=[2001:4860:4860::8888]:53 example.com")
            as BulkActionsRepository.Companion.DigCommandParseResult.Success
        assertEquals("2001:4860:4860::8888", sameV6.dnsServerSpec?.host)

        // Conflicting IP or port fails fast
        val diffIp = BulkActionsRepository.parseDigCommandFull("dig @1.0.0.1 --dns-server 8.8.8.8 example.com")
        assert(diffIp is BulkActionsRepository.Companion.DigCommandParseResult.Error)
        assert((diffIp as BulkActionsRepository.Companion.DigCommandParseResult.Error).message.contains("Conflicting"))

        val diffPort = BulkActionsRepository.parseDigCommandFull("dig @1.0.0.1:53 --dns-server 1.0.0.1:5353 example.com")
        assert(diffPort is BulkActionsRepository.Companion.DigCommandParseResult.Error)

        // FQDN @server combined with --dns-server fails fast
        val fqdnAt = BulkActionsRepository.parseDigCommandFull("dig @dns.google --dns-server 8.8.8.8 example.com")
        assert(fqdnAt is BulkActionsRepository.Companion.DigCommandParseResult.Error)

        // --dns-server alone sets hasExplicitServer = true
        val flagOnly = BulkActionsRepository.parseDigCommandFull("dig --dns-server 9.9.9.9 example.com")
            as BulkActionsRepository.Companion.DigCommandParseResult.Success
        assertEquals("9.9.9.9", flagOnly.server)
        assert(flagOnly.hasExplicitServer)
    }
}
