package io.github.mobilutils.ntp_dig_ping_more.navigation

import io.github.mobilutils.ntp_dig_ping_more.history.ActivityRepository
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class ToolsHomeAndActivityLogicTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleCatalog(): ToolsSearchCatalog = ToolsSearchCatalog(
        tools = listOf(
            ToolSearchCatalogEntry(
                toolId = ToolId.HTTPS_CERT,
                title = "HTTPS Cert",
                description = "Inspect TLS/SSL certificate chain",
                keywords = listOf("ssl", "tls", "x509"),
            ),
            ToolSearchCatalogEntry(
                toolId = ToolId.DIG,
                title = "DIG Test",
                description = "Query DNS records",
                keywords = listOf("dns", "nslookup"),
            ),
        ),
        settings = listOf(
            SettingSearchCatalogEntry(
                anchor = SettingsDestinationAnchor.PROXY_PAC,
                title = "Proxy PAC",
                description = "Configure PAC routing",
                keywords = listOf("proxy", "pac"),
            ),
        ),
    )

    @Test
    fun `pinnedTools toggle enforces max 4 limit, persists, and syncs shortcuts`() = runTest {
        val pinnedFlow = MutableStateFlow(listOf(ToolId.NTP, ToolId.DIG, ToolId.PING, ToolId.CURL))
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            every { this@mockk.pinnedToolsFlow } returns pinnedFlow
        }
        val activityRepo = mockk<ActivityRepository>(relaxed = true) {
            every { runsFlow } returns flowOf(emptyList())
        }
        val synced = mutableListOf<List<ToolId>>()
        val vm = ToolsHomeViewModel(
            settingsRepository = settingsRepo,
            activityRepository = activityRepo,
            catalog = sampleCatalog(),
            onSyncShortcuts = { synced.add(it) },
        )
        val emittedMessages = mutableListOf<Any>()
        val collectJob = launch { vm.snackbarEvents.collect { emittedMessages.add(it) } }

        advanceUntilIdle()
        assertEquals(4, vm.uiState.value.pinnedTools.size)

        // Attempt to pin a 5th tool -> rejected with limit snackbar
        vm.onTogglePin(ToolId.TRACEROUTE)
        advanceUntilIdle()
        assertEquals(4, vm.uiState.value.pinnedTools.size)
        assertEquals(1, emittedMessages.size)

        // Unpin CURL -> persists 3 items and syncs shortcuts
        vm.onTogglePin(ToolId.CURL)
        advanceUntilIdle()
        assertEquals(listOf(ToolId.NTP, ToolId.DIG, ToolId.PING), vm.uiState.value.pinnedTools)
        coVerify { settingsRepo.setPinnedTools(listOf(ToolId.NTP, ToolId.DIG, ToolId.PING)) }
        assertEquals(listOf(ToolId.NTP, ToolId.DIG, ToolId.PING), synced.last())

        // Pin TRACEROUTE -> succeeds now that slot is free
        vm.onTogglePin(ToolId.TRACEROUTE)
        advanceUntilIdle()
        assertEquals(
            listOf(ToolId.NTP, ToolId.DIG, ToolId.PING, ToolId.TRACEROUTE),
            vm.uiState.value.pinnedTools,
        )
        collectJob.cancel()
    }

    @Test
    fun `search updates results and edit mode clears active query`() = runTest {
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            every { pinnedToolsFlow } returns flowOf(listOf(ToolId.NTP, ToolId.DIG))
        }
        val activityRepo = mockk<ActivityRepository>(relaxed = true) {
            every { runsFlow } returns flowOf(emptyList())
        }
        val vm = ToolsHomeViewModel(settingsRepo, activityRepo, sampleCatalog())
        advanceUntilIdle()

        vm.onQueryChange("ssl")
        assertNotNull(vm.uiState.value.searchResult)
        assertEquals(listOf(ToolId.HTTPS_CERT), vm.uiState.value.searchResult!!.tools.map { it.toolId })

        vm.onToggleEditPinned()
        assertTrue(vm.uiState.value.isEditPinnedMode)
        assertEquals("", vm.uiState.value.query)
        assertNull(vm.uiState.value.searchResult)
    }

    @Test
    fun `classifyDateGroup buckets today, yesterday, earlier, and invalid timestamps`() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2027, 1, 2)
        val todayMs = today.atTime(9, 30).toInstant(zone).toEpochMilli()
        val yesterdayMs = today.minusDays(1).atTime(23, 59).toInstant(zone).toEpochMilli()
        val earlierMs = today.minusDays(2).atTime(12, 0).toInstant(zone).toEpochMilli()

        assertEquals(ActivityDateGroup.TODAY, classifyDateGroup(todayMs, today, zone))
        assertEquals(ActivityDateGroup.YESTERDAY, classifyDateGroup(yesterdayMs, today, zone))
        assertEquals(ActivityDateGroup.EARLIER, classifyDateGroup(earlierMs, today, zone))
        assertEquals(ActivityDateGroup.EARLIER, classifyDateGroup(0L, today, zone))
    }

    @Test
    fun `appShortcutsSync filters out non-interactive tools, deduplicates, and caps at 4`() {
        val filtered = AppShortcutsSync.filterForShortcuts(
            listOf(
                ToolId.BULK_ACTIONS,
                ToolId.DIG,
                ToolId.DIG,
                ToolId.PING,
                ToolId.CURL,
                ToolId.HTTPS_CERT,
                ToolId.NTP,
            )
        )
        assertEquals(listOf(ToolId.DIG, ToolId.PING, ToolId.CURL, ToolId.HTTPS_CERT), filtered)
        assertEquals("pinned_tool_https_cert", AppShortcutsSync.shortcutIdFor(ToolId.HTTPS_CERT))
    }

    @Test
    fun `pendingToolShortcutStore allows only static interactive tool routes`() {
        assertTrue(PendingToolShortcutStore.isAllowedShortcutRoute("dig_test"))
        assertTrue(PendingToolShortcutStore.isAllowedShortcutRoute("curl"))
        assertTrue(PendingToolShortcutStore.isAllowedShortcutRoute("device_info"))

        assertFalse(PendingToolShortcutStore.isAllowedShortcutRoute(null))
        assertFalse(PendingToolShortcutStore.isAllowedShortcutRoute("bulk_actions"))
        assertFalse(PendingToolShortcutStore.isAllowedShortcutRoute("dig_test?target=example.com"))
        assertFalse(PendingToolShortcutStore.isAllowedShortcutRoute("https://evil.example"))
    }
}
