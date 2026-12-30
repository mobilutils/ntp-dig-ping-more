package io.github.mobilutils.ntp_dig_ping_more

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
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
        every { repo.ipToLong(any()) } answers {
            val parts = firstArg<String>().split(".")
            (parts[0].toLong() shl 24) or (parts[1].toLong() shl 16) or (parts[2].toLong() shl 8) or parts[3].toLong()
        }
        coEvery { repo.ping("192.168.1.1") } returns 2
        coEvery { repo.ping("192.168.1.2") } returns 4
        coEvery { repo.ping("192.168.1.3") } returns null
        coEvery { repo.readArpTable() } returns mapOf(
            "192.168.1.1" to "AA:BB:CC:DD:EE:01",
            "192.168.1.2" to "AA:BB:CC:DD:EE:02",
        )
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
        assertEquals("AA:BB:CC:DD:EE:01", devices[0].mac)
        assertNull(devices[0].hostname)
        assertFalse(devices[1].isRouter)
        assertEquals("AA:BB:CC:DD:EE:02", devices[1].mac)
        assertNull(devices[1].hostname)
        assertEquals(1, warnings.size)
        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progress)
        coVerify(exactly = 1) { repo.resolveHostname(any(), dns, 3000L) }
    }

    @Test
    fun `scanIps reads ARP table once per active batch skips inactive batches and sorts by ipToLong`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repo = mockk<LanScannerRepository>()
        every { repo.ipToLong(any()) } answers {
            val parts = firstArg<String>().split(".")
            (parts[0].toLong() shl 24) or (parts[1].toLong() shl 16) or (parts[2].toLong() shl 8) or parts[3].toLong()
        }
        // Batch 1 (concurrencyLimit = 3): 2 live hosts out of order across /23 octets, 1 offline
        coEvery { repo.ping("192.168.1.2") } returns 5
        coEvery { repo.ping("192.168.0.250") } returns 3
        coEvery { repo.ping("192.168.1.3") } returns null
        // Batch 2: all 3 offline -> readArpTable() must NOT be called for Batch 2
        coEvery { repo.ping("192.168.1.4") } returns null
        coEvery { repo.ping("192.168.1.5") } returns null
        coEvery { repo.ping("192.168.1.6") } returns null
        coEvery { repo.readArpTable() } returns mapOf(
            "192.168.1.2" to "11:22:33:44:55:02",
            "192.168.0.250" to "11:22:33:44:55:FA",
        )
        coEvery { repo.resolveHostname(any()) } returns null

        val devices = LanScannerRepository.scanIps(
            repository = repo,
            ips = listOf(
                "192.168.1.2",
                "192.168.0.250",
                "192.168.1.3",
                "192.168.1.4",
                "192.168.1.5",
                "192.168.1.6",
            ),
            concurrencyLimit = 3,
            ioDispatcher = dispatcher,
        )

        assertEquals(listOf("192.168.0.250", "192.168.1.2"), devices.map { it.ip })
        assertEquals(listOf("11:22:33:44:55:FA", "11:22:33:44:55:02"), devices.map { it.mac })
        // Only Batch 1 had live hosts, so readArpTable() must have run once total (not once per host)
        coVerify(exactly = 1) { repo.readArpTable() }
    }
}
