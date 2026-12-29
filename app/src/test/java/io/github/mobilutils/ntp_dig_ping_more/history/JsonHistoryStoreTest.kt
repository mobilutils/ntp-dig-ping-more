package io.github.mobilutils.ntp_dig_ping_more.history

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.mobilutils.ntp_dig_ping_more.CertHistoryStatus
import io.github.mobilutils.ntp_dig_ping_more.CurlHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.CurlHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.DigHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.DigHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.DigRecordType
import io.github.mobilutils.ntp_dig_ping_more.DigStatus
import io.github.mobilutils.ntp_dig_ping_more.GoogleTimeSyncHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.GoogleTimeSyncHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.LanScannerHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.LanScannerHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.NtpHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.NtpHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.PingHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.PingHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.PingStatus
import io.github.mobilutils.ntp_dig_ping_more.PortScannerHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.PortScannerHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.TracerouteHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.TracerouteHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.TracerouteStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class JsonHistoryStoreTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    // ─────────────────────────────────────────────────────────────────────
    // JSON round-trip with pipes & newlines
    // ─────────────────────────────────────────────────────────────────────

    @Test
    fun `ntp codec round-trips pipe and newline safely`() {
        val entries = listOf(
            NtpHistoryEntry("2026/12/29 10:00:00", "ntp|a\nb.example", 123, success = true, isIpv6 = true, forceIpv4 = false),
        )
        val encoded = JsonHistoryStore.encodeJsonList(entries, NtpHistoryStore.MAX_ENTRIES, NtpHistoryStore::toJson)
        assertTrue(encoded.startsWith("["))
        val decoded = JsonHistoryStore.decodeRawEntries(encoded, NtpHistoryStore.MAX_ENTRIES, NtpHistoryStore::fromJson, NtpHistoryStore::parseLegacyLine)
        assertEquals(entries, decoded)
    }

    @Test
    fun `dig codec round-trips canonical recordTypes and special chars`() {
        val entries = listOf(
            DigHistoryEntry(
                timestamp = "2026/12/29 10:00:00",
                dnsServer = "1.1.1.1|alt",
                fqdn = "sub|line\n.example.com",
                status = DigStatus.SUCCESS,
                recordTypes = listOf(DigRecordType.TXT, DigRecordType.A, DigRecordType.AAAA),
            ),
        )
        val encoded = JsonHistoryStore.encodeJsonList(entries, DigHistoryStore.MAX_ENTRIES, DigHistoryStore::toJson)
        val decoded = JsonHistoryStore.decodeRawEntries(encoded, DigHistoryStore.MAX_ENTRIES, DigHistoryStore::fromJson, DigHistoryStore::parseLegacyLine)
        assertEquals(
            listOf(entries.first().copy(recordTypes = DigRecordType.canonicalOrder(entries.first().recordTypes))),
            decoded,
        )
    }

    @Test
    fun `ping codec round-trips pipe and newline safely`() {
        val entries = listOf(
            PingHistoryEntry("2026/12/29 10:00:00", "host|1\nhost2", PingStatus.PARTIAL, isIpv6 = true, forceIpv4 = true),
        )
        val encoded = JsonHistoryStore.encodeJsonList(entries, PingHistoryStore.MAX_ENTRIES, PingHistoryStore::toJson)
        val decoded = JsonHistoryStore.decodeRawEntries(encoded, PingHistoryStore.MAX_ENTRIES, PingHistoryStore::fromJson, PingHistoryStore::parseLegacyLine)
        assertEquals(entries, decoded)
    }

    @Test
    fun `traceroute codec round-trips and coerces maxHops`() {
        val valid = listOf(
            TracerouteHistoryEntry("2026/12/29 10:00:00", "trace|a\nb", TracerouteStatus.ALL_SUCCESS, isIpv6 = false, forceIpv4 = true, maxHops = 16),
        )
        val encoded = JsonHistoryStore.encodeJsonList(valid, TracerouteHistoryStore.MAX_ENTRIES, TracerouteHistoryStore::toJson)
        assertEquals(
            valid,
            JsonHistoryStore.decodeRawEntries(encoded, TracerouteHistoryStore.MAX_ENTRIES, TracerouteHistoryStore::fromJson, TracerouteHistoryStore::parseLegacyLine),
        )

        val outOfRangeJson = """[{"timestamp":"t","host":"h","status":"PARTIAL","maxHops":999}]"""
        val coerced = JsonHistoryStore.decodeRawEntries(outOfRangeJson, TracerouteHistoryStore.MAX_ENTRIES, TracerouteHistoryStore::fromJson, TracerouteHistoryStore::parseLegacyLine)
        assertEquals(TracerouteHistoryEntry.DEFAULT_MAX_HOPS, coerced.single().maxHops)
    }

    @Test
    fun `port scanner codec round-trips JSON safely`() {
        val entries = listOf(
            PortScannerHistoryEntry("2026/12/29 10:00:00", "scan|host\n1", "22,80|443", PortScannerProtocol.UDP, 3, isIpv6 = true, forceIpv4 = true),
        )
        val encoded = PortScannerHistoryStore.serialise(entries)
        assertTrue(encoded.startsWith("["))
        assertEquals(entries, PortScannerHistoryStore.deserialise(encoded))
    }

    @Test
    fun `google time sync codec round-trips URL containing pipe and newline`() {
        val entries = listOf(
            GoogleTimeSyncHistoryEntry(
                timestamp = "2026/12/29 10:00:00",
                url = "https://time.example.com/sync?a=1|2\n3",
                offsetMs = -42L,
                rttMs = 15L,
                success = true,
                isProxyfied = true,
                isIpv6 = false,
                forceIpv4 = true,
            ),
        )
        val encoded = JsonHistoryStore.encodeJsonList(entries, GoogleTimeSyncHistoryStore.MAX_ENTRIES, GoogleTimeSyncHistoryStore::toJson)
        assertTrue(encoded.startsWith("["))
        val decoded = JsonHistoryStore.decodeRawEntries(encoded, GoogleTimeSyncHistoryStore.MAX_ENTRIES, GoogleTimeSyncHistoryStore::fromJson, GoogleTimeSyncHistoryStore::parseLegacyLine)
        assertEquals(entries, decoded)
    }

    @Test
    fun `https cert codec round-trips summary containing pipes and newlines`() {
        val entries = listOf(
            HttpsCertHistoryEntry(
                timestamp = "2026/12/29 10:00:00",
                host = "cert.example.com",
                port = 8443,
                status = CertHistoryStatus.EXPIRING_SOON,
                summary = "CN=a|b\nSAN=c|d",
                isProxyfied = true,
                isIpv6 = true,
                forceIpv4 = false,
            ),
        )
        val encoded = JsonHistoryStore.encodeJsonList(entries, HttpsCertHistoryStore.MAX_ENTRIES, HttpsCertHistoryStore::toJson)
        val decoded = JsonHistoryStore.decodeRawEntries(encoded, HttpsCertHistoryStore.MAX_ENTRIES, HttpsCertHistoryStore::fromJson, HttpsCertHistoryStore::parseLegacyLine)
        assertEquals(entries, decoded)
    }

    @Test
    fun `lan scanner codec caps at 10 and ignores non-json legacy lines`() {
        assertEquals(10, LanScannerHistoryStore.MAX_ENTRIES)
        val entries = (1..12).map { i ->
            LanScannerHistoryEntry("2026/12/29 10:00:${i.toString().padStart(2, '0')}", "Quick Scan", "192.168.$i.0/24", i)
        }
        val encoded = JsonHistoryStore.encodeJsonList(entries, LanScannerHistoryStore.MAX_ENTRIES, LanScannerHistoryStore::toJson)
        val decoded = JsonHistoryStore.decodeRawEntries(encoded, LanScannerHistoryStore.MAX_ENTRIES, LanScannerHistoryStore::fromJson)
        assertEquals(10, decoded.size)
        assertEquals("192.168.10.0/24", decoded.last().subnet)

        val invalidLegacy = "2026/12/29 10:00:00|Quick Scan|192.168.1.0/24|3"
        assertTrue(JsonHistoryStore.decodeRawEntries(invalidLegacy, LanScannerHistoryStore.MAX_ENTRIES, LanScannerHistoryStore::fromJson).isEmpty())
    }

    @Test
    fun `curl codec masks sensitive headers and preserves pipe and newline in non-sensitive headers`() {
        val entries = listOf(
            CurlHistoryEntry(
                timestamp = "2026/12/29 10:00:00",
                target = "api.example.com/v1",
                https = true,
                verbose = true,
                head = false,
                include = false,
                followRedirects = true,
                insecure = false,
                timing = true,
                compressed = true,
                headersRaw = "Authorization: Bearer secret-token\nX-Pipe: a|b",
                userAgent = "UA|1",
                statusLabel = "HTTP 200",
                proxyUsed = true,
                isIpv6 = true,
                resolveOption = true,
                forceIpv4 = true,
            ),
        )
        val encoded = CurlHistoryStore.serialise(entries)
        assertFalse(encoded.contains("secret-token"))
        val decoded = CurlHistoryStore.deserialise(encoded)
        assertEquals("Authorization: ••••••\nX-Pipe: a|b", decoded.single().headersRaw)
        assertTrue(decoded.single().resolveOption)
        assertTrue(decoded.single().forceIpv4)
    }

    // ─────────────────────────────────────────────────────────────────────
    // Legacy pipe-delimited migration
    // ─────────────────────────────────────────────────────────────────────

    @Test
    fun `legacy pipe migration covers all 7 legacy stores and skips corrupt or blank lines`() {
        // NTP
        val ntpLegacy = "\n\nbad|line\n2024/01/15 10:30:00|pool.ntp.org|notaport|true\n2024/01/15 10:30:01|pool.ntp.org|123|true|true|false"
        val ntpParsed = JsonHistoryStore.decodeRawEntries(ntpLegacy, NtpHistoryStore.MAX_ENTRIES, NtpHistoryStore::fromJson, NtpHistoryStore::parseLegacyLine)
        assertEquals(1, ntpParsed.size)
        assertTrue(ntpParsed[0].success && ntpParsed[0].isIpv6 && !ntpParsed[0].forceIpv4)

        // DIG
        val digLegacy = "\nshort|line\n2024/01/15 10:30:00|8.8.8.8|example.com|SUCCESS|TXT,A"
        val digParsed = JsonHistoryStore.decodeRawEntries(digLegacy, DigHistoryStore.MAX_ENTRIES, DigHistoryStore::fromJson, DigHistoryStore::parseLegacyLine)
        assertEquals(1, digParsed.size)
        assertEquals(DigRecordType.canonicalOrder(listOf(DigRecordType.TXT, DigRecordType.A)), digParsed[0].recordTypes)

        // PING ("true" -> ALL_SUCCESS)
        val pingLegacy = "bad\n2024/01/15 10:30:00|8.8.8.8|true|true|false"
        val pingParsed = JsonHistoryStore.decodeRawEntries(pingLegacy, PingHistoryStore.MAX_ENTRIES, PingHistoryStore::fromJson, PingHistoryStore::parseLegacyLine)
        assertEquals(PingStatus.ALL_SUCCESS, pingParsed.single().status)
        assertTrue(pingParsed.single().isIpv6)

        // Traceroute
        val traceLegacy = "bad\n2024/01/15 10:30:00|example.com|PARTIAL|false|true|20\n2024/01/15 10:30:01|b.com|ALL_FAILED|false|false|0"
        val traceParsed = JsonHistoryStore.decodeRawEntries(traceLegacy, TracerouteHistoryStore.MAX_ENTRIES, TracerouteHistoryStore::fromJson, TracerouteHistoryStore::parseLegacyLine)
        assertEquals(20, traceParsed[0].maxHops)
        assertTrue(traceParsed[0].forceIpv4)
        assertEquals(TracerouteHistoryEntry.DEFAULT_MAX_HOPS, traceParsed[1].maxHops)

        // PortScanner 5/6/7-field legacy + current pipe format
        val portLegacy = listOf(
            "2024/01/15 10:30:00|h1|80|443|TCP",
            "2024/01/15 10:30:01|h2|53|53|UDP|1",
            "2024/01/15 10:30:02|h3|22|22|TCP|1|ipv6=true",
            "2024/01/15 10:30:03|h4|80,443|TCP|2|ipv6=false|ipv4=true",
        ).joinToString("\n")
        val portParsed = PortScannerHistoryStore.deserialise(portLegacy)
        assertEquals(4, portParsed.size)
        assertEquals("80-443", portParsed[0].portsSpec)
        assertEquals("53", portParsed[1].portsSpec)
        assertTrue(portParsed[2].isIpv6)
        assertTrue(portParsed[3].forceIpv4)

        // Google Time Sync
        val gtsLegacy = "bad|1|notlong|2\n2024/01/15 10:30:00|http://g.co|10|20|true|true|false|true"
        val gtsParsed = JsonHistoryStore.decodeRawEntries(gtsLegacy, GoogleTimeSyncHistoryStore.MAX_ENTRIES, GoogleTimeSyncHistoryStore::fromJson, GoogleTimeSyncHistoryStore::parseLegacyLine)
        assertEquals(1, gtsParsed.size)
        assertTrue(gtsParsed[0].isProxyfied && gtsParsed[0].forceIpv4)

        // HTTPS Cert (1/2/3 booleans + multi-pipe summary)
        val certLegacy = listOf(
            "2024/01/15 10:30:00|h1|443|VALID|a|b",
            "2024/01/15 10:30:01|h2|443|VALID|true|a|b",
            "2024/01/15 10:30:02|h3|443|VALID|false|true|a|b",
            "2024/01/15 10:30:03|h4|443|VALID|true|false|true|a|b|c",
        ).joinToString("\n")
        val certParsed = JsonHistoryStore.decodeRawEntries(certLegacy, HttpsCertHistoryStore.MAX_ENTRIES, HttpsCertHistoryStore::fromJson, HttpsCertHistoryStore::parseLegacyLine)
        assertEquals("a|b", certParsed[0].summary)
        assertFalse(certParsed[0].isProxyfied)
        assertTrue(certParsed[1].isProxyfied)
        assertEquals("a|b", certParsed[1].summary)
        assertTrue(certParsed[2].isIpv6)
        assertEquals("a|b", certParsed[2].summary)
        assertTrue(certParsed[3].isProxyfied && !certParsed[3].isIpv6 && certParsed[3].forceIpv4)
        assertEquals("a|b|c", certParsed[3].summary)
    }

    // ─────────────────────────────────────────────────────────────────────
    // DataStore integration: migration save, record dedup, clear, rewrite
    // ─────────────────────────────────────────────────────────────────────

    @Test
    fun `legacy pipe data is read seamlessly and rewritten as JSON on save`() = runTest {
        val dsScope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val key = stringPreferencesKey("history")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope.backgroundScope,
            produceFile = { File(tmpFolder.newFolder(), "ntp_test.preferences_pb") },
        )
        val store = JsonHistoryStore(
            dataStore = dataStore,
            key = key,
            maxEntries = 5,
            toJson = NtpHistoryStore::toJson,
            fromJson = NtpHistoryStore::fromJson,
            legacyLineParser = NtpHistoryStore::parseLegacyLine,
        )

        dataStore.edit { it[key] = "2024/01/15 10:30:00|pool.ntp.org|123|true|false|false" }
        val loaded = store.historyFlow.first()
        assertEquals(1, loaded.size)
        assertEquals("pool.ntp.org", loaded[0].server)

        store.save(loaded)
        val rawAfterSave = dataStore.data.first()[key].orEmpty()
        assertTrue("Expected JSON array after save, got: $rawAfterSave", rawAfterSave.startsWith("["))
    }

    @Test
    fun `record deduplicates and caps at maxEntries and clear empties store`() = runTest {
        val dsScope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val key = stringPreferencesKey("history")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope.backgroundScope,
            produceFile = { File(tmpFolder.newFolder(), "record_test.preferences_pb") },
        )
        val store = JsonHistoryStore(
            dataStore = dataStore,
            key = key,
            maxEntries = 3,
            toJson = PingHistoryStore::toJson,
            fromJson = PingHistoryStore::fromJson,
        )

        val e1 = PingHistoryEntry("t1", "1.1.1.1", PingStatus.ALL_SUCCESS)
        val e2 = PingHistoryEntry("t2", "2.2.2.2", PingStatus.ALL_SUCCESS)
        val e3 = PingHistoryEntry("t3", "3.3.3.3", PingStatus.ALL_SUCCESS)
        val e1New = PingHistoryEntry("t4", "1.1.1.1", PingStatus.PARTIAL)
        val e4 = PingHistoryEntry("t5", "4.4.4.4", PingStatus.ALL_FAILED)

        store.record(e1) { a, b -> a.host == b.host }
        store.record(e2) { a, b -> a.host == b.host }
        store.record(e3) { a, b -> a.host == b.host }
        store.record(e1New) { a, b -> a.host == b.host }
        assertEquals(listOf("1.1.1.1", "3.3.3.3", "2.2.2.2"), store.historyFlow.first().map { it.host })
        assertEquals(PingStatus.PARTIAL, store.historyFlow.first().first().status)

        store.record(e4) { a, b -> a.host == b.host }
        assertEquals(listOf("4.4.4.4", "1.1.1.1", "3.3.3.3"), store.historyFlow.first().map { it.host })

        store.clear()
        assertTrue(store.historyFlow.first().isEmpty())
    }

    @Test
    fun `needsRewriteOnRead scrubs unmasked curl headers on disk`() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val key = stringPreferencesKey("curl_history_json")
            val dataStore = PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { File(tmpFolder.newFolder(), "curl_scrub_test.preferences_pb") },
            )
            val store = JsonHistoryStore(
                dataStore = dataStore,
                key = key,
                maxEntries = CurlHistoryStore.MAX_ENTRIES,
                toJson = CurlHistoryStore::toJson,
                fromJson = CurlHistoryStore::fromJson,
                needsRewriteOnRead = CurlHistoryStore::hasUnmaskedSensitiveHeaders,
            )

            val unmaskedJson = """[{"timestamp":"t","target":"example.com","headersRaw":"Authorization: Bearer leaked-secret"}]"""
            dataStore.edit { it[key] = unmaskedJson }

            val readBack = store.historyFlow.first()
            assertEquals("Authorization: ••••••", readBack.single().headersRaw)

            val rewritten = withTimeout(5_000) {
                dataStore.data.first { prefs ->
                    val raw = prefs[key].orEmpty()
                    raw.isNotEmpty() && !raw.contains("leaked-secret")
                }[key].orEmpty()
            }
            assertFalse(rewritten.contains("leaked-secret"))
            assertFalse(CurlHistoryStore.hasUnmaskedSensitiveHeaders(rewritten))
        } finally {
            dsScope.cancel()
        }
    }
}
