package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@OptIn(ExperimentalCoroutinesApi::class)
class PrimaryTabHierarchyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun allLegacyBaseRoutes_arePreservedVerbatim_andManageAliasesSettings() {
        assertEquals("tools_home", AppScreen.ToolsHome.route)
        assertEquals("ntp_check", AppScreen.NtpCheck.route)
        assertEquals("dig_test", AppScreen.DigTest.route)
        assertEquals("ping", AppScreen.Ping.route)
        assertEquals("traceroute", AppScreen.Traceroute.route)
        assertEquals("port_scanner", AppScreen.PortScanner.route)
        assertEquals("lan_scanner", AppScreen.LanScanner.route)
        assertEquals("google_time_sync", AppScreen.GoogleTimeSync.route)
        assertEquals("https_cert", AppScreen.HttpsCert.route)
        assertEquals("curl", AppScreen.Curl.route)
        assertEquals("device_info", AppScreen.DeviceInfo.route)
        assertEquals("bulk_actions", AppScreen.BulkActions.route)
        assertEquals("activity", AppScreen.Activity.route)
        assertEquals("show_mdm_configurations", AppScreen.ShowMdmConfigurations.route)
        assertEquals("settings", AppScreen.Settings.route)
        assertEquals("presets", AppScreen.Presets.route)
        assertEquals("app_logs", AppScreen.AppLogs.route)

        assertSame(AppScreen.Settings, AppScreen.Manage)
        assertEquals("settings", AppScreen.Manage.route)
    }

    @Test
    fun primaryNavItems_matchesFourTabOrderAndFrench360dpTabLabels() {
        assertEquals(
            listOf(
                AppScreen.ToolsHome,
                AppScreen.BulkActions,
                AppScreen.Activity,
                AppScreen.Manage,
            ),
            primaryNavItems,
        )
        assertEquals(R.string.nav_bulk_actions, AppScreen.BulkActions.labelResId)
        assertEquals(R.string.nav_bulk_actions_tab, AppScreen.BulkActions.tabLabelResId)
        assertNotEquals(AppScreen.BulkActions.labelResId, AppScreen.BulkActions.tabLabelResId)

        val en = loadStrings("src/main/res/values/strings.xml")
        val fr = loadStrings("src/main/res/values-fr/strings.xml")

        assertEquals("Tools", en["nav_tools"])
        assertEquals("Bulk Actions", en["nav_bulk_actions_tab"])
        assertEquals("Bulk Actions", en["nav_bulk_actions"])
        assertEquals("Activity", en["nav_activity"])
        assertEquals("Manage", en["nav_manage"])

        assertEquals("Outils", fr["nav_tools"])
        assertEquals("Groupées", fr["nav_bulk_actions_tab"])
        assertEquals("Actions Groupées", fr["nav_bulk_actions"])
        assertEquals("Activité", fr["nav_activity"])
        assertEquals("Gérer", fr["nav_manage"])
    }

    @Test
    fun primaryTabForRoute_mapsAllDestinationsAndParameterizedRoutesToFourTabs() {
        // Default / ToolsHome / all 10 tool routes (bare & parameterized) -> ToolsHome
        assertEquals(AppScreen.ToolsHome, primaryTabForRoute(null))
        assertEquals(AppScreen.ToolsHome, primaryTabForRoute("tools_home"))
        toolAppScreens.forEach { tool ->
            assertEquals("Expected ${tool.route} under Tools tab", AppScreen.ToolsHome, primaryTabForRoute(tool.route))
            assertTrue(isPrimaryTabSelected(AppScreen.ToolsHome, hostTargetRoutePattern(tool)))
            assertFalse(isPrimaryTabSelected(AppScreen.Manage, tool.route))
        }
        assertTrue(isPrimaryTabSelected(AppScreen.ToolsHome, "lan_scanner?subnet={subnet}&autoRun={autoRun}"))
        assertTrue(isPrimaryTabSelected(AppScreen.ToolsHome, "dig_test?target=example.com&autoRun=true"))

        // Bulk Actions -> BulkActions
        assertEquals(AppScreen.BulkActions, primaryTabForRoute("bulk_actions"))
        assertTrue(isPrimaryTabSelected(AppScreen.BulkActions, "bulk_actions"))

        // Activity & AppLogs -> Activity
        assertEquals(AppScreen.Activity, primaryTabForRoute("activity"))
        assertEquals(AppScreen.Activity, primaryTabForRoute("app_logs"))
        assertEquals(AppScreen.Activity, primaryTabForRoute(APP_LOGS_ROUTE_PATTERN))
        assertEquals(AppScreen.Activity, primaryTabForRoute("app_logs?category=PROXY"))

        // Settings, Presets & ShowMdmConfigurations -> Manage
        assertEquals(AppScreen.Manage, primaryTabForRoute("settings"))
        assertEquals(AppScreen.Manage, primaryTabForRoute(SETTINGS_ROUTE_PATTERN))
        assertEquals(AppScreen.Manage, primaryTabForRoute("settings?section=CUSTOM_DNS"))
        assertEquals(AppScreen.Manage, primaryTabForRoute("presets"))
        assertEquals(AppScreen.Manage, primaryTabForRoute(PRESETS_ROUTE_PATTERN))
        assertEquals(AppScreen.Manage, primaryTabForRoute("presets?tab=WORKFLOWS"))
        assertEquals(AppScreen.Manage, primaryTabForRoute("show_mdm_configurations"))
    }

    @Test
    fun isChildDestinationRoute_showsBackOnlyOnNonRootChildRoutes() {
        // 4 primary root destinations never show Back arrow
        assertFalse(isChildDestinationRoute(null))
        assertFalse(isChildDestinationRoute("tools_home"))
        assertFalse(isChildDestinationRoute("bulk_actions"))
        assertFalse(isChildDestinationRoute("activity"))
        assertFalse(isChildDestinationRoute("settings"))
        assertFalse(isChildDestinationRoute(SETTINGS_ROUTE_PATTERN))
        assertFalse(isChildDestinationRoute("settings?section=NETWORK"))

        // All 10 tools + Presets + ShowMdmConfigurations + direct AppLogs show Back arrow
        toolAppScreens.forEach { tool ->
            assertTrue("Expected Back button on ${tool.route}", isChildDestinationRoute(tool.route))
            assertTrue(isChildDestinationRoute(hostTargetRoutePattern(tool)))
        }
        assertTrue(isChildDestinationRoute("presets"))
        assertTrue(isChildDestinationRoute(PRESETS_ROUTE_PATTERN))
        assertTrue(isChildDestinationRoute("show_mdm_configurations"))
        assertTrue(isChildDestinationRoute("app_logs"))
        assertTrue(isChildDestinationRoute(APP_LOGS_ROUTE_PATTERN))
    }

    @Test
    fun contextStripAndProxyChipVisibility_followSettledPerScreenRules() {
        // ContextStrip shown on ToolsHome, all 10 tools, and BulkActions
        assertTrue(shouldShowContextStrip(AppScreen.ToolsHome))
        assertTrue(shouldShowContextStrip(AppScreen.BulkActions))
        toolAppScreens.forEach { tool ->
            assertTrue("Expected ContextStrip on ${tool.route}", shouldShowContextStrip(tool))
        }

        // ContextStrip omitted on Activity, AppLogs, Manage/Settings, Presets, ShowMdmConfigurations
        assertFalse(shouldShowContextStrip(AppScreen.Activity))
        assertFalse(shouldShowContextStrip(AppScreen.AppLogs))
        assertFalse(shouldShowContextStrip(AppScreen.Manage))
        assertFalse(shouldShowContextStrip(AppScreen.Presets))
        assertFalse(shouldShowContextStrip(AppScreen.ShowMdmConfigurations))

        // Proxy PAC chip shown ONLY on ToolsHome, Curl, HttpsCert, GoogleTimeSync, BulkActions
        val expectedProxyScreens = setOf(
            AppScreen.ToolsHome,
            AppScreen.Curl,
            AppScreen.HttpsCert,
            AppScreen.GoogleTimeSync,
            AppScreen.BulkActions,
        )
        allAppScreens.forEach { screen ->
            assertEquals(
                "Unexpected Proxy chip visibility for ${screen.route}",
                screen in expectedProxyScreens,
                shouldShowProxyChipInContextStrip(screen),
            )
        }
    }

    @Test
    fun applyNavigationTarget_waitsForInitialPresetHydration_andSplitsHostAndPort() = runTest(testDispatcher) {
        val dir = tempFolder.newFolder("ntp-nav-hydration")
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            dir.resolve("sel.preferences_pb")
        }
        val presetRepo = PresetRepository(
            store = PresetStore(dir.resolve("personal.json")),
            selectionStore = PresetSelectionStore(ds),
            ioDispatcher = testDispatcher,
        )
        presetRepo.awaitLoaded()
        presetRepo.createLocalPreset(
            name = "Default NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig(server = "preset.ntp.org", port = 123),
            selectAfterCreate = true,
        ).getOrThrow()

        val historyStore = mockk<NtpHistoryStore>(relaxed = true) {
            every { historyFlow } returns flowOf(emptyList())
        }
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            coEvery { timeoutSecondsFlow } returns flowOf(5)
            coEvery { ipv6DnsResolutionFlow } returns flowOf(false)
            coEvery { ipv4DnsResolutionFlow } returns flowOf(false)
            coEvery { effectiveDnsServerFlow } returns flowOf("")
        }

        val vm = SimpleNtpViewModel(
            historyStore = historyStore,
            settingsRepository = settingsRepo,
            presetRepository = presetRepo,
        )
        // Trigger navigation target immediately upon creation (before ToolPresetController finishes hydrating)
        vm.applyNavigationTarget("ntp://time.cloudflare.com:1230", autoRun = false)
        advanceUntilIdle()

        assertEquals("time.cloudflare.com", vm.uiState.value.serverAddress)
        assertEquals("1230", vm.uiState.value.port)
        assertTrue("Preset must be marked modified when overridden by nav target", vm.presetUiState.value.isModified)
    }

    @Test
    fun lanScanner_applyNavigationSubnet_parsesRangeAndCidrFormats() {
        val lanRepo = mockk<LanScannerRepository>(relaxed = true)
        every { lanRepo.getLocalSubnetInfo() } returns null
        every { lanRepo.ipToLong(any()) } answers {
            val parts = firstArg<String>().split('.').map { it.toLong() }
            require(parts.size == 4 && parts.all { it in 0..255 })
            (parts[0] shl 24) or (parts[1] shl 16) or (parts[2] shl 8) or parts[3]
        }
        every { lanRepo.longToIp(any()) } answers {
            val v = firstArg<Long>()
            "${(v shr 24) and 0xFF}.${(v shr 16) and 0xFF}.${(v shr 8) and 0xFF}.${v and 0xFF}"
        }
        val historyStore = mockk<LanScannerHistoryStore>(relaxed = true) {
            every { historyFlow } returns flowOf(emptyList())
        }
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)

        val vm = LanScannerViewModel(
            repository = lanRepo,
            historyStore = historyStore,
            ioDispatcher = testDispatcher,
            settingsRepository = settingsRepo,
        )

        vm.applyNavigationSubnet("10.20.30.0/24", autoRun = false)
        assertEquals("10.20.30.1", vm.uiState.value.startIp)
        assertEquals("10.20.30.254", vm.uiState.value.endIp)

        vm.applyNavigationSubnet("192.168.50.10 - 192.168.50.42", autoRun = false)
        assertEquals("192.168.50.10", vm.uiState.value.startIp)
        assertEquals("192.168.50.42", vm.uiState.value.endIp)
    }

    private fun loadStrings(relativeFromApp: String): Map<String, String> {
        val file = listOf(File(relativeFromApp), File("app", relativeFromApp)).first { it.exists() }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.documentElement.getElementsByTagName("string")
        val map = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i)
            val name = el.attributes?.getNamedItem("name")?.nodeValue ?: continue
            map[name] = el.textContent ?: ""
        }
        return map
    }
}
