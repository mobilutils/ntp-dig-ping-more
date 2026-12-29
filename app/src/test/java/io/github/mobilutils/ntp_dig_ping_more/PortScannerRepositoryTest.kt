package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

@OptIn(ExperimentalCoroutinesApi::class)
class PortScannerRepositoryTest {

    private val repo = PortScannerRepository()

    @Test
    fun `isUnreachableMessage recognizes ENETUNREACH and EHOSTUNREACH variants`() {
        assertTrue(repo.isUnreachableMessage("connect failed: ENETUNREACH (Network is unreachable)"))
        assertTrue(repo.isUnreachableMessage("Network is unreachable"))
        assertTrue(repo.isUnreachableMessage("EHOSTUNREACH"))
        assertTrue(repo.isUnreachableMessage("No route to host"))
        assertFalse(repo.isUnreachableMessage("Connection refused"))
        assertFalse(repo.isUnreachableMessage(null))
    }

    @Test
    fun `scanPorts finds local open TCP port and reports progress`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val loopback = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, loopback).use { server ->
            val openPort = server.localPort
            val progressSnapshots = mutableListOf<Triple<Int, Int, List<Int>>>()
            val result = repo.scanPorts(
                address = loopback,
                ports = listOf(openPort),
                protocol = PortScannerProtocol.TCP,
                tcpTimeoutMs = 500,
                concurrencyLimit = 4,
                scanDispatcher = dispatcher,
                onProgress = { scanned, total, open -> progressSnapshots.add(Triple(scanned, total, open)) },
            )
            assertEquals(listOf(openPort), result.openPorts)
            assertNull(result.networkUnreachableError)
            assertEquals(1, progressSnapshots.size)
            assertEquals(Triple(1, 1, listOf(openPort)), progressSnapshots.single())
        }
    }
}
