package io.github.mobilutils.ntp_dig_ping_more.di

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppContainerAndroidTest {

    @After
    fun tearDown() {
        ManagedConfigRepository.restrictionsBundleOverride = null
        AppContainer.resetInstance()
    }

    @Test
    fun singletonManagedConfigSurvivesUnregisterAndReceivesLiveUpdates() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container1 = AppContainer.getInstance(context)
        val container2 = AppContainer.getInstance(context)
        assertSame(container1, container2)

        val mdm = container1.managedConfigRepository
        mdm.unregister()

        ManagedConfigRepository.restrictionsBundleOverride = {
            Bundle().apply { putString("ping_default_host", "9.9.9.9") }
        }
        assertEquals("9.9.9.9", mdm.configFlow.value.pingHost)

        ManagedConfigRepository.restrictionsBundleOverride = null
        assertNull(mdm.configFlow.value.pingHost)
    }

    @Test
    fun toolHistoryStoresRoundTripSpecialCharsCapLanAt10AndClearAll() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stores = AppContainer.getInstance(context).historyStores
        try {
            stores.ntp.save(listOf(NtpHistoryEntry("t1", "ntp|1", 123, success = true, isIpv6 = true)))
            stores.dig.save(listOf(DigHistoryEntry("t1", "1.1.1.1", "a|b.example", DigStatus.SUCCESS, listOf(DigRecordType.TXT, DigRecordType.A))))
            stores.ping.save(listOf(PingHistoryEntry("t1", "h|1", PingStatus.PARTIAL)))
            stores.traceroute.save(listOf(TracerouteHistoryEntry("t1", "tr|1", TracerouteStatus.ALL_SUCCESS, maxHops = 12)))
            stores.portScanner.save(listOf(PortScannerHistoryEntry("t1", "ps|1", "22,443", PortScannerProtocol.TCP, openPortsCount = 2)))
            stores.lanScanner.save((1..12).map { i -> LanScannerHistoryEntry("t$i", "Quick Scan", "10.0.$i.0/24", i) })
            stores.googleTimeSync.save(listOf(GoogleTimeSyncHistoryEntry("t1", "https://time.example/?a=1|2", 10L, 25L, success = true)))
            stores.httpsCert.save(listOf(HttpsCertHistoryEntry("t1", "cert.example", 443, CertHistoryStatus.VALID, "CN=a|b")))
            stores.curl.save(
                listOf(
                    CurlHistoryEntry(
                        timestamp = "t1",
                        target = "api.example/v1",
                        https = true,
                        verbose = false,
                        head = false,
                        include = false,
                        followRedirects = false,
                        insecure = false,
                        timing = false,
                        compressed = false,
                        headersRaw = "Authorization: Bearer device-secret\nX-Tag: ok|val",
                        userAgent = "ua",
                        statusLabel = "HTTP 200",
                    ),
                ),
            )

            assertEquals("ntp|1", stores.ntp.historyFlow.first().single().server)
            assertEquals("a|b.example", stores.dig.historyFlow.first().single().fqdn)
            assertEquals("h|1", stores.ping.historyFlow.first().single().host)
            assertEquals(12, stores.traceroute.historyFlow.first().single().maxHops)
            assertEquals("22,443", stores.portScanner.historyFlow.first().single().portsSpec)
            assertEquals(10, stores.lanScanner.historyFlow.first().size)
            assertEquals("https://time.example/?a=1|2", stores.googleTimeSync.historyFlow.first().single().url)
            assertEquals("CN=a|b", stores.httpsCert.historyFlow.first().single().summary)
            val curlHeaders = stores.curl.historyFlow.first().single().headersRaw
            assertFalse(curlHeaders.contains("device-secret"))
            assertTrue(curlHeaders.contains("ok|val"))

            stores.clearAllHistories()
            assertTrue(stores.ntp.historyFlow.first().isEmpty())
            assertTrue(stores.dig.historyFlow.first().isEmpty())
            assertTrue(stores.ping.historyFlow.first().isEmpty())
            assertTrue(stores.traceroute.historyFlow.first().isEmpty())
            assertTrue(stores.portScanner.historyFlow.first().isEmpty())
            assertTrue(stores.lanScanner.historyFlow.first().isEmpty())
            assertTrue(stores.googleTimeSync.historyFlow.first().isEmpty())
            assertTrue(stores.httpsCert.historyFlow.first().isEmpty())
            assertTrue(stores.curl.historyFlow.first().isEmpty())
        } finally {
            stores.clearAllHistories()
        }
    }
}
