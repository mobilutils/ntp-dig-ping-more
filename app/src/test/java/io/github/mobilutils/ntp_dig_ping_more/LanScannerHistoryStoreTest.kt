package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanScannerHistoryStoreTest {

    @Test
    fun `devices snapshot round-trips through JSON with optional fields`() {
        val entries = listOf(
            LanScannerHistoryEntry(
                timestamp = "2026/12/31 20:00:00",
                type = "Full Scan",
                subnet = "192.168.1.0/24",
                activeHostsCount = 2,
                devices = listOf(
                    LanDevice(ip = "192.168.1.1", mac = "aa:bb:cc:dd:ee:01", hostname = "router.local", isRouter = true, pingMs = 2),
                    LanDevice(ip = "192.168.1.42", mac = null, hostname = null, isRouter = false, pingMs = null),
                ),
                probedCount = 200,
                totalRangeCount = 254,
                timedOutOrStopped = true,
            )
        )

        val raw = LanScannerHistoryStore.serialise(entries)
        val decoded = LanScannerHistoryStore.deserialise(raw)

        assertEquals(1, decoded.size)
        val entry = decoded.single()
        assertEquals(2, entry.activeHostsCount)
        assertEquals(200, entry.probedCount)
        assertEquals(254, entry.totalRangeCount)
        assertTrue(entry.timedOutOrStopped)
        assertEquals(2, entry.devices.size)
        assertEquals("192.168.1.1", entry.devices[0].ip)
        assertEquals("aa:bb:cc:dd:ee:01", entry.devices[0].mac)
        assertEquals("router.local", entry.devices[0].hostname)
        assertTrue(entry.devices[0].isRouter)
        assertEquals(2, entry.devices[0].pingMs)
        assertEquals("192.168.1.42", entry.devices[1].ip)
        assertNull(entry.devices[1].mac)
        assertNull(entry.devices[1].hostname)
        assertFalse(entry.devices[1].isRouter)
        assertNull(entry.devices[1].pingMs)
    }

    @Test
    fun `legacy count-only JSON deserializes cleanly with empty devices list`() {
        val legacyJson = """[{"timestamp":"2026/12/01 09:00:00","type":"Full Scan","subnet":"192.168.1.0/24","activeHostsCount":5}]"""
        val decoded = LanScannerHistoryStore.deserialise(legacyJson)

        assertEquals(1, decoded.size)
        val entry = decoded.single()
        assertEquals(5, entry.activeHostsCount)
        assertTrue(entry.devices.isEmpty())
        assertEquals(0, entry.probedCount)
        assertEquals(0, entry.totalRangeCount)
        assertFalse(entry.timedOutOrStopped)
    }

    @Test
    fun `LanScanDiff compares device IP snapshots and ignores legacy count-only entries`() {
        val current = listOf(
            LanDevice(ip = "192.168.1.1", isRouter = true),
            LanDevice(ip = "192.168.1.20"),
            LanDevice(ip = "192.168.1.30"),
        )

        // Null previous scan -> empty delta
        assertEquals(LanScanDelta(emptySet(), emptySet()), LanScanDiff.compare(null, current))

        // Legacy count-only previous scan -> empty delta
        val legacy = LanScannerHistoryEntry("t", "Full Scan", "192.168.1.0/24", activeHostsCount = 3)
        assertEquals(LanScanDelta(emptySet(), emptySet()), LanScanDiff.compare(legacy, current))

        // Full snapshot diff
        val previous = LanScannerHistoryEntry(
            timestamp = "t",
            type = "Full Scan",
            subnet = "192.168.1.0/24",
            activeHostsCount = 3,
            devices = listOf(
                LanDevice(ip = "192.168.1.1", isRouter = true),
                LanDevice(ip = "192.168.1.10"),
                LanDevice(ip = "192.168.1.20"),
            ),
        )
        val delta = LanScanDiff.compare(previous, current)
        assertEquals(setOf("192.168.1.30"), delta.newIps)
        assertEquals(setOf("192.168.1.10"), delta.goneIps)
    }
}
