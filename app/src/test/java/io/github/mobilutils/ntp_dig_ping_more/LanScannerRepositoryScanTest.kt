package io.github.mobilutils.ntp_dig_ping_more

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LanScannerRepositoryScanTest {

    @Test
    fun `scanIps reports custom DNS PTR failure only once and marks router host`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dns = DnsServerSpec.parse("192.168.1.53", DnsServerSource.APP_SETTINGS)!!
        val repo = mockk<LanScannerRepository>()
        coEvery { repo.ping("192.168.1.1") } returns 2
        coEvery { repo.ping("192.168.1.2") } returns 4
        coEvery { repo.ping("192.168.1.3") } returns null
        coEvery { repo.getMacFromArpTable("192.168.1.1") } returns "AA:BB:CC:DD:EE:01"
        coEvery { repo.getMacFromArpTable("192.168.1.2") } returns "AA:BB:CC:DD:EE:02"
        coEvery { repo.resolveHostname("192.168.1.1", dns, 3000L) } throws
            CustomDnsResolutionException("192.168.1.1", dns, "TIMEOUT")
        coEvery { repo.resolveHostname("192.168.1.2", dns, 3000L) } returns "host2.local"

        val warnings = mutableListOf<CustomDnsResolutionException>()
        val progress = mutableListOf<Pair<Int, Int>>()
        val devices = LanScannerRepository.scanIps(
            repository = repo,
            ips = listOf("192.168.1.1", "192.168.1.2", "192.168.1.3"),
            routerIp = "192.168.1.1",
            dnsServer = dns,
            timeoutMs = 3000L,
            concurrencyLimit = 1,
            ioDispatcher = dispatcher,
            onPtrWarning = { warnings.add(it) },
            onProgress = { done, total -> progress.add(done to total) },
        )

        assertEquals(2, devices.size)
        assertTrue(devices[0].isRouter)
        assertNull(devices[0].hostname)
        assertFalse(devices[1].isRouter)
        assertNull(devices[1].hostname)
        assertEquals(1, warnings.size)
        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progress)
        coVerify(exactly = 1) { repo.resolveHostname(any(), dns, 3000L) }
    }
}
