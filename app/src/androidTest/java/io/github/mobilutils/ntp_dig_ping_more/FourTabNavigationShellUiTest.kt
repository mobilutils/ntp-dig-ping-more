package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogPeekMode
import io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguageManager
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextStripTestTags
import io.github.mobilutils.ntp_dig_ping_more.ui.components.LocalNavEntryKey
import io.github.mobilutils.ntp_dig_ping_more.ui.components.LocalTopBarActionsRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.components.RegisterTopBarActions
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolTopBarActions
import io.github.mobilutils.ntp_dig_ping_more.ui.components.TopBarActionsRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end instrumented Compose UI tests for the Wave 3A 4-tab navigation shell (#275):
 * - Start destination is `ToolsHome` with all 4 primary tabs (`Tools · Bulk Actions · Activity · Manage`).
 * - Opening a tool keeps `Tools` tab selected, displays the TopAppBar Back button, and pops back to
 *   `ToolsHome` on Back arrow or re-tapping the selected `Tools` tab.
 * - `ContextStrip` omits the Proxy PAC chip on UDP/ICMP/local tools (`Ping`, `NTP Check`) and
 *   displays it on `ToolsHome`, `Curl`, and `Bulk Actions` (and hides the entire strip on `Activity` / `Manage`).
 * - Parameterized `?target={target}&autoRun=true` executes `autoRun` strictly once per navigation
 *   entry ID and does not replay across `Activity.recreate()` (rotation).
 */
@RunWith(AndroidJUnit4::class)
class FourTabNavigationShellUiTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PendingBulkIntentLaunchStore.clear()
        PendingBulkLaunchStore.consume()
        PendingMdmBulkAutoRunStore.clear()
        ManagedConfigRepository.restrictionsBundleOverride = null

        val settingsRepo = SettingsRepository(context)
        AppLanguageManager.applyLanguage(context, AppLanguage.SYSTEM)
        runBlocking {
            settingsRepo.updateAppLanguage(AppLanguage.SYSTEM)
            settingsRepo.updateIpv6DnsResolution(false)
            settingsRepo.updateIpv4DnsResolution(false)
            settingsRepo.updateDnsServerEnabled(false)
            settingsRepo.updateDnsServer("")
            settingsRepo.saveProxyConfig(ProxyConfig(enabled = false, pacUrl = ""))
            settingsRepo.updateQuickPeekMode(QuickLogPeekMode.SMART)
            AppContainer.getInstance(context).historyStores.portScanner.save(emptyList())
        }
    }

    @After
    fun tearDown() {
        scenario?.close()
        scenario = null
        PendingBulkIntentLaunchStore.clear()
        PendingBulkLaunchStore.consume()
        PendingMdmBulkAutoRunStore.clear()
    }

    private fun activityContext(): Context {
        lateinit var ctx: Context
        scenario!!.onActivity { ctx = it }
        return ctx
    }

    @Test
    fun startScreen_isToolsHome_andFourPrimaryTabsSwitchAndPopToRoot() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitForIdle()
        val ctx = activityContext()

        // Start screen is ToolsHome with no Back arrow and Tools tab selected
        composeRule.onNodeWithTag(NavShellTestTags.TOOLS_HOME_LIST).assertIsDisplayed()
        composeRule.onNodeWithTag(NavShellTestTags.TOP_BAR_BACK_BUTTON).assertDoesNotExist()
        composeRule.onNode(primaryTabMatcher(ctx, AppScreen.ToolsHome)).assertIsSelected()
        composeRule.onNode(primaryTabMatcher(ctx, AppScreen.BulkActions)).assertIsNotSelected()
        composeRule.onNode(primaryTabMatcher(ctx, AppScreen.Activity)).assertIsNotSelected()
        composeRule.onNode(primaryTabMatcher(ctx, AppScreen.Manage)).assertIsNotSelected()

        // Switch across Bulk Actions -> Activity -> Manage -> Tools
        composeRule.navigateToBulkActions(ctx)
        composeRule.onNode(primaryTabMatcher(ctx, AppScreen.BulkActions)).assertIsSelected()
        composeRule.onNodeWithText(ctx.getString(R.string.bulk_btn_load_config)).assertIsDisplayed()
        composeRule.onNodeWithTag(NavShellTestTags.TOP_BAR_BACK_BUTTON).assertDoesNotExist()

        composeRule.navigateToActivity(ctx)
        composeRule.onNode(primaryTabMatcher(ctx, AppScreen.Activity)).assertIsSelected()
        composeRule.onNodeWithTag(NavShellTestTags.ACTIVITY_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(NavShellTestTags.TOP_BAR_BACK_BUTTON).assertDoesNotExist()

        composeRule.navigateToManageSection(ctx)
        composeRule.onNode(primaryTabMatcher(ctx, AppScreen.Manage)).assertIsSelected()
        composeRule.onNodeWithText(ctx.getString(R.string.settings_section_network)).assertIsDisplayed()
        composeRule.onNodeWithTag(NavShellTestTags.TOP_BAR_BACK_BUTTON).assertDoesNotExist()

        // Open a tool from ToolsHome -> Tools tab stays selected and Back arrow appears
        composeRule.navigateToTool(ctx, AppScreen.DigTest)
        composeRule.onNode(primaryTabMatcher(ctx, AppScreen.ToolsHome)).assertIsSelected()
        composeRule.onNodeWithTag(NavShellTestTags.TOP_BAR_BACK_BUTTON).assertIsDisplayed()
        composeRule.onNodeWithText(ctx.getString(R.string.dig_btn_run)).assertIsDisplayed()

        // TopAppBar Back button pops back to ToolsHome
        composeRule.navigateBackFromTopBar()
        composeRule.onNodeWithTag(NavShellTestTags.TOOLS_HOME_LIST).assertIsDisplayed()
        composeRule.onNodeWithTag(NavShellTestTags.TOP_BAR_BACK_BUTTON).assertDoesNotExist()

        // Re-tapping the already-selected Tools tab from a tool screen also pops back to ToolsHome
        composeRule.navigateToTool(ctx, AppScreen.Ping)
        composeRule.onNode(
            hasText(ctx.getString(R.string.ping_btn_start)) and
                hasClickAction() and
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button),
        ).assertIsDisplayed()
        composeRule.navigateToPrimaryTab(ctx, AppScreen.ToolsHome)
        composeRule.onNodeWithTag(NavShellTestTags.TOOLS_HOME_LIST).assertIsDisplayed()
    }

    @Test
    fun contextStrip_omitsProxyChipOnPingAndNtp_andShowsProxyChipOnToolsHomeCurlAndBulk() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitForIdle()
        val ctx = activityContext()

        // ToolsHome shows ContextStrip including Proxy chip
        composeRule.onNodeWithTag(ContextStripTestTags.STRIP_ROW).assertIsDisplayed()
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_PROXY).assertIsDisplayed()

        // Ping (ICMP) shows ContextStrip but omits Proxy chip
        composeRule.navigateToTool(ctx, AppScreen.Ping)
        composeRule.onNodeWithTag(ContextStripTestTags.STRIP_ROW).assertIsDisplayed()
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_PROXY).assertDoesNotExist()

        // NTP Check (UDP) shows ContextStrip but omits Proxy chip
        composeRule.navigateToTool(ctx, AppScreen.NtpCheck)
        composeRule.onNodeWithTag(ContextStripTestTags.STRIP_ROW).assertIsDisplayed()
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_PROXY).assertDoesNotExist()

        // Curl (HTTP/HTTPS) shows ContextStrip including Proxy chip
        composeRule.navigateToTool(ctx, AppScreen.Curl)
        composeRule.onNodeWithTag(ContextStripTestTags.STRIP_ROW).assertIsDisplayed()
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_PROXY).assertIsDisplayed()

        // Bulk Actions shows ContextStrip including Proxy chip
        composeRule.navigateToBulkActions(ctx)
        composeRule.onNodeWithTag(ContextStripTestTags.STRIP_ROW).assertIsDisplayed()
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_PROXY).assertIsDisplayed()

        // Activity and Manage omit ContextStrip altogether
        composeRule.navigateToActivity(ctx)
        composeRule.onNodeWithTag(ContextStripTestTags.STRIP_ROW).assertDoesNotExist()
        composeRule.navigateToManageSection(ctx)
        composeRule.onNodeWithTag(ContextStripTestTags.STRIP_ROW).assertDoesNotExist()
    }

    @Test
    fun parameterizedToolRoute_autoRunExecutesOnce_andDoesNotReplayAcrossRotation() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val portHistoryStore = AppContainer.getInstance(appContext).historyStores.portScanner

        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitForIdle()

        // Navigate via parameterized ?target=127.0.0.1:1&autoRun=true (fast offline loopback TCP probe)
        scenario!!.onActivity {
            val nav = checkNotNull(AppNavTestingHooks.navController)
            nav.navigate(toolRoute(AppScreen.PortScanner, target = "127.0.0.1:1", autoRun = true))
        }

        // Wait for single Port Scan execution on 127.0.0.1 port 1 to finish and persist 1 history entry
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            runBlocking { portHistoryStore.historyFlow.first().size == 1 }
        }
        val firstRunHistory = runBlocking { portHistoryStore.historyFlow.first() }
        assertEquals(1, firstRunHistory.size)
        assertEquals("127.0.0.1", firstRunHistory.single().host)
        assertEquals("1", firstRunHistory.single().portsSpec)

        // Simulate device rotation via Activity.recreate() — autoRun MUST NOT re-execute
        scenario!!.recreate()
        composeRule.waitForIdle()
        Thread.sleep(700L)

        val ctxAfterRotate = activityContext()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(ctxAfterRotate.getString(R.string.port_scanner_btn_scan))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val postRotateHistory = runBlocking { portHistoryStore.historyFlow.first() }
        assertEquals(
            "autoRun=true must execute strictly once per NavBackStackEntry.id and never replay on rotation",
            1,
            postRotateHistory.size,
        )
    }

    @Test
    fun topBarActionsRegistry_isolatesActionsByNavEntryKeyAcrossCrossfades() {
        val registry = TopBarActionsRegistry()
        val actionsA = ToolTopBarActions(onHistoryClick = {}, historyCount = 3)
        val actionsB = ToolTopBarActions(onSavePresetClick = {}, isSavedAsPreset = true, onShareClick = {})

        var showEntryA by mutableStateOf(true)
        var showEntryB by mutableStateOf(false)

        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitForIdle()

        // Verify pure registry crossfade isolation directly: B mounts before A disposes
        scenario!!.onActivity { activity ->
            activity.setContentView(
                androidx.compose.ui.platform.ComposeView(activity).apply {
                    setContent {
                        CompositionLocalProvider(LocalTopBarActionsRegistry provides registry) {
                            if (showEntryA) {
                                CompositionLocalProvider(LocalNavEntryKey provides "entry-a") {
                                    RegisterTopBarActions(actionsA)
                                }
                            }
                            if (showEntryB) {
                                CompositionLocalProvider(LocalNavEntryKey provides "entry-b") {
                                    RegisterTopBarActions(actionsB)
                                }
                            }
                        }
                    }
                }
            )
        }
        composeRule.waitForIdle()
        assertNotNull(registry["entry-a"])
        assertNull(registry["entry-b"])

        // Simulate NavHost crossfade: entry-b enters while entry-a is still mounted, then entry-a disposes
        showEntryB = true
        composeRule.waitForIdle()
        assertNotNull(registry["entry-a"])
        assertNotNull(registry["entry-b"])

        showEntryA = false
        composeRule.waitForIdle()
        assertNull(registry["entry-a"])
        assertEquals(actionsB, registry["entry-b"])
    }
}
