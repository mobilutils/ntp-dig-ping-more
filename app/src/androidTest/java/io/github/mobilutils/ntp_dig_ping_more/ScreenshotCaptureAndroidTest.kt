package io.github.mobilutils.ntp_dig_ping_more

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import java.net.Inet4Address
import java.net.InetAddress
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogPeekMode
import io.github.mobilutils.ntp_dig_ping_more.presets.CompiledBulkLaunch
import io.github.mobilutils.ntp_dig_ping_more.presets.CurlOption
import io.github.mobilutils.ntp_dig_ping_more.presets.CurlPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.HttpsCertPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PingPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRef
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSource
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetTestTags
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguageManager
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.xbill.DNS.DClass
import org.xbill.DNS.Message
import org.xbill.DNS.Name
import org.xbill.DNS.Record
import org.xbill.DNS.SimpleResolver
import org.xbill.DNS.Type
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

/**
 * Opt-in instrumented screenshot suite driven by `scripts/CAPTURE-SCREENSHOTS.sh`.
 *
 * Skips immediately when `-e captureScreenshots true` is absent so normal
 * `./gradlew connectedDebugAndroidTest` runs stay fast and offline-safe.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotCaptureAndroidTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var targetContext: Context
    private lateinit var localizedContext: Context
    private lateinit var screenshotDir: File
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var presetRepo: PresetRepository
    private var scenario: ActivityScenario<MainActivity>? = null
    private var filters: List<String> = emptyList()

    @Before
    fun setUp() {
        val args = InstrumentationRegistry.getArguments()
        val enabled = args.getString("captureScreenshots")?.equals("true", ignoreCase = true) == true
        assumeTrue("Skipping screenshot capture (pass -e captureScreenshots true to run)", enabled)

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        targetContext = instrumentation.targetContext

        val langArg = args.getString("screenshotLang")?.lowercase()?.trim() ?: "en"
        val appLang = when (langArg) {
            "fr" -> AppLanguage.FRENCH
            else -> AppLanguage.ENGLISH
        }

        filters = args.getString("screenshotFilter")
            ?.split(",")
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        // Grant optional phone permission upfront so Device Info never displays a blocking prompt.
        runCatching {
            instrumentation.uiAutomation.grantRuntimePermission(
                targetContext.packageName,
                Manifest.permission.READ_PHONE_STATE,
            )
        }

        // Prepare clean output directory in app private storage (pulled via run-as).
        screenshotDir = File(targetContext.filesDir, "screenshots")
        if (!screenshotDir.exists()) {
            screenshotDir.mkdirs()
        } else {
            screenshotDir.listFiles()?.forEach { it.delete() }
        }

        // Seed settings, language, and sample presets/environments/workflows before MainActivity boots.
        settingsRepo = SettingsRepository(targetContext)
        AppLanguageManager.applyLanguage(targetContext, appLang)
        localizedContext = AppLanguageManager.wrapContext(targetContext)

        runBlocking {
            settingsRepo.updateAppLanguage(appLang)
            settingsRepo.updateTimeout(8)
            settingsRepo.updateIpv6DnsResolution(false)
            settingsRepo.updateIpv4DnsResolution(false)
            settingsRepo.updateDnsServerEnabled(false)
            settingsRepo.updateDnsServer("")
            settingsRepo.saveProxyConfig(ProxyConfig(enabled = false))
            settingsRepo.updateAppLoggingEnabled(true)
            settingsRepo.updateVerboseLoggingEnabled(false)
            settingsRepo.updateQuickPeekMode(QuickLogPeekMode.SMART)
            settingsRepo.updateIncludeLogcatOnExport(true)

            AppLogger.getInstance(File(targetContext.filesDir, "app-logs.log")).clear()

            PresetRepository.resetInstance()
            presetRepo = PresetRepository.getInstance(targetContext)
            presetRepo.awaitLoaded()
            presetRepo.loadSamplePack()
            presetRepo.createLocalPreset(
                name = "NTP Pool #1",
                feature = PresetFeature.NTP,
                configuration = NtpPresetConfig(server = "1.pool.ntp.org", port = 123),
                description = "Secondary NTP Pool time server",
                tags = listOf("sample", "public"),
                selectAfterCreate = false,
            )
            presetRepo.createLocalPreset(
                name = "Ping 8.8.8.8",
                feature = PresetFeature.PING,
                configuration = PingPresetConfig(host = "8.8.8.8"),
                description = "Connectivity check to Google Public DNS",
                tags = listOf("sample", "public"),
                selectAfterCreate = false,
            )
            presetRepo.createLocalPreset(
                name = "HTTPS HEAD example.org",
                feature = PresetFeature.CURL,
                configuration = CurlPresetConfig(
                    target = "example.org",
                    https = true,
                    options = setOf(CurlOption.HEAD, CurlOption.TIMING),
                ),
                description = "Quick HTTPS HEAD & timing probe against example.org",
                tags = listOf("sample", "web"),
                selectAfterCreate = false,
            )
            presetRepo.togglePin(PresetRef(PresetSource.LOCAL, "sample-ntp-pool"))
            presetRepo.togglePin(PresetRef(PresetSource.LOCAL, "sample-ping-cloudflare"))
            presetRepo.loadSampleWorkflow()
            // Keep environments empty initially so no Environment sub-bar is shown before Ping.
            presetRepo.selectPreset(PresetFeature.NTP, PresetRef(PresetSource.LOCAL, "sample-ntp-pool"))
            presetRepo.selectPreset(PresetFeature.DIG, PresetRef(PresetSource.LOCAL, "sample-dig-cloudflare"))
        }
    }

    @After
    fun tearDown() {
        scenario?.close()
    }

    @Test
    fun captureAllDocsAndPlayStoreScreenshots() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitForIdle()
        Thread.sleep(600)

        // 1. NTP Check
        if (shouldCapture("1_screencap_ntp")) {
            val checkBtn = str(R.string.ntp_btn_check)
            waitForText(checkBtn)
            composeRule.onNodeWithText(checkBtn).performClick()
            waitForAnyText(
                listOf(
                    str(R.string.ntp_status_reachable),
                    str(R.string.ntp_status_unreachable_timeout),
                    str(R.string.ntp_status_unreachable_dns),
                    str(R.string.common_label_error),
                ),
                timeoutMs = 20_000L,
            )
            capture("1_screencap_ntp")
        }

        // 2. DIG Test
        if (shouldCapture("2_screencap_dig")) {
            navigateBottomTab(R.string.nav_dig_test)
            val runDig = str(R.string.dig_btn_run)
            waitForText(runDig)
            if (!isDnsReachable("1.1.1.1")) {
                val fallbackDns = activeDnsServer()
                    ?.takeIf { isDnsReachable(it) }
                    ?: activeDnsServer()
                    ?: "10.0.2.3"
                setFieldValue(str(R.string.dig_label_dns_server), fallbackDns)
            }
            composeRule.onNodeWithText(runDig).performClick()
            waitForAnyText(
                listOf(
                    str(R.string.dig_status_resolved),
                    str(R.string.dig_status_resolver_error),
                    str(R.string.dig_status_nxdomain),
                    str(R.string.common_label_error),
                ),
                timeoutMs = 25_000L,
            )
            // Scroll slightly so Record Types, Run DIG, and ;; ANSWER SECTION: A/AAAA records are visible.
            composeRule.onNode(verticalScrollableMatcher()).performTouchInput {
                swipeUp(startY = centerY + height * 0.16f, endY = centerY - height * 0.20f)
            }
            composeRule.waitForIdle()
            capture("2_screencap_dig")
        }

        // 3. Ping (clean active Environment sub-bar) + 25. Multi-Preset Picker (no Environment sub-bar)
        if (shouldCapture("3_screencap_ping") || shouldCapture("15_screencap_presets_picker")) {
            val sampleEnvRef = PresetRef(PresetSource.LOCAL, "sample-env-public")
            navigateBottomTab(R.string.nav_ping)
            val pingBtn = str(R.string.ping_btn_start)
            waitForText(pingBtn)

            if (shouldCapture("3_screencap_ping")) {
                runBlocking {
                    presetRepo.loadSampleEnvironment()
                    presetRepo.selectEnvironment(sampleEnvRef, forceReapply = true)
                }
                composeRule.waitForIdle()
                waitForTag(PresetTestTags.ENVIRONMENT_SUB_BAR, timeoutMs = 5_000L)
                waitForText(
                    localizedContext.getString(R.string.env_bar_active_label, "Public Baseline"),
                    timeoutMs = 5_000L,
                )
                waitForText("1.1.1.1", timeoutMs = 5_000L)

                clickButton(R.string.ping_btn_start)
                val gotReplies = waitUntilOptional(6_500L) {
                    existsWithText("Sent: 4", substring = true) ||
                        buttonExists(R.string.ping_btn_start)
                }
                if (!gotReplies || !existsWithText("Sent: 4", substring = true)) {
                    if (buttonExists(R.string.common_btn_stop)) {
                        clickButton(R.string.common_btn_stop)
                        waitForButton(R.string.ping_btn_start, timeoutMs = 5_000L)
                    }
                    // If external ICMP is dropped on this network, ping the active gateway for live RTT output.
                    if (!existsWithText("bytes from", substring = true)) {
                        val gw = activeGatewayIp()
                        if (gw != null) {
                            setFieldValue(str(R.string.common_label_hostname_ip), gw)
                            runBlocking {
                                presetRepo.setFeatureModified(PresetFeature.PING, false)
                            }
                            clickButton(R.string.ping_btn_start)
                            waitUntilOptional(6_000L) {
                                existsWithText("Sent: 4", substring = true)
                            }
                            if (buttonExists(R.string.common_btn_stop)) {
                                clickButton(R.string.common_btn_stop)
                                waitForButton(R.string.ping_btn_start, timeoutMs = 5_000L)
                            }
                        }
                    }
                } else if (buttonExists(R.string.common_btn_stop)) {
                    clickButton(R.string.common_btn_stop)
                    waitForButton(R.string.ping_btn_start, timeoutMs = 5_000L)
                }
                capture("3_screencap_ping")

                // Remove sample environment immediately so the picker sheet and all later screens have no banner.
                runBlocking {
                    presetRepo.deleteEnvironment(sampleEnvRef)
                }
                composeRule.waitForIdle()
            }

            if (shouldCapture("15_screencap_presets_picker")) {
                waitForTag(PresetTestTags.MORE_BUTTON)
                composeRule.onNodeWithTag(PresetTestTags.MORE_BUTTON).performClick()
                waitForTag(PresetTestTags.PICKER_MULTI_SELECT_TOGGLE)
                composeRule.onNodeWithTag(PresetTestTags.PICKER_MULTI_SELECT_TOGGLE).performClick()
                waitForText("Ping 1.1.1.1")
                composeRule.onAllNodesWithText("Ping 1.1.1.1").onLast().performClick()
                composeRule.onAllNodesWithText("Ping 8.8.8.8").onLast().performClick()
                waitForTag(PresetTestTags.PICKER_RUN_SELECTED_BUTTON)
                capture("15_screencap_presets_picker")
                Espresso.pressBack()
                composeRule.waitForIdle()
            }
        }

        // 4. More Menu
        if (shouldCapture("4_screencap_more")) {
            openMoreHub()
            waitForText(str(R.string.more_tools_presets_title))
            capture("4_screencap_more")
        }

        // 5-7. Settings (Top, Middle, Bottom Presets + Language)
        if (
            shouldCapture("5_screencap_settings_top") ||
            shouldCapture("5_screencap_settings_bottom") ||
            shouldCapture("5_screencap_settings_presets_lang")
        ) {
            openMoreTool(R.string.nav_settings)
            waitForText(str(R.string.settings_section_network))
            if (shouldCapture("5_screencap_settings_top")) {
                capture("5_screencap_settings_top")
            }
            if (shouldCapture("5_screencap_settings_bottom")) {
                composeRule.onNodeWithText(str(R.string.settings_logging_btn_view_export))
                    .performScrollTo()
                capture("5_screencap_settings_bottom")
            }
            if (shouldCapture("5_screencap_settings_presets_lang")) {
                composeRule.onNodeWithText(str(R.string.settings_language_french))
                    .performScrollTo()
                capture("5_screencap_settings_presets_lang")
            }
        }

        // 10. Traceroute (with Max Hops)
        if (shouldCapture("7_screencap_traceroute")) {
            openMoreTool(R.string.nav_traceroute)
            waitForButton(R.string.traceroute_btn_start)
            setFieldValue(str(R.string.common_label_hostname_ip), "1.1.1.1")
            setFieldValue(str(R.string.traceroute_label_max_hops), "15")
            clickButton(R.string.traceroute_btn_start)
            waitForAnyText(listOf("1.1.1.1", "traceroute to"), timeoutMs = 6_000L)
            Thread.sleep(4_000L)
            if (buttonExists(R.string.common_btn_stop)) {
                clickButton(R.string.common_btn_stop)
                waitForButton(R.string.traceroute_btn_start, timeoutMs = 5_000L)
            }
            capture("7_screencap_traceroute")
        }

        // 11. Port Scan
        if (shouldCapture("8_screencap_portscan")) {
            openMoreTool(R.string.nav_port_scanner)
            val scanBtn = str(R.string.port_scanner_btn_scan)
            waitForText(scanBtn)
            setFieldValue(str(R.string.common_label_hostname_ip), "example.com")
            setFieldValue(str(R.string.port_scanner_label_ports), "80, 443")
            composeRule.onNodeWithText(scanBtn).performClick()
            waitForText(scanBtn, timeoutMs = 20_000L)
            capture("8_screencap_portscan")
        }

        // 12. LAN Scan
        if (shouldCapture("9_screencap_lanscan")) {
            openMoreTool(R.string.nav_lan_scanner)
            val fullScanBtn = str(R.string.lan_scanner_label_full_scan)
            waitForText(fullScanBtn)
            val lanRepo = LanScannerRepository(targetContext)
            val subnet = lanRepo.getLocalSubnetInfo()
            if (subnet != null) {
                setFieldValue(str(R.string.lan_scanner_label_end_ip), lanRepo.longToIp(subnet.baseIp + 20))
            } else {
                setFieldValue(str(R.string.lan_scanner_label_start_ip), "10.0.2.1")
                setFieldValue(str(R.string.lan_scanner_label_end_ip), "10.0.2.20")
            }
            composeRule.onNodeWithText(fullScanBtn).performClick()
            waitUntilOptional(3_000L) { !buttonExists(R.string.lan_scanner_label_full_scan) }
            waitForButton(R.string.lan_scanner_label_full_scan, timeoutMs = 25_000L)
            capture("9_screencap_lanscan")
        }

        // 13. Google Time Sync
        if (shouldCapture("10_screencap_ggtimesync")) {
            openMoreTool(R.string.nav_google_time_sync)
            val syncBtn = str(R.string.google_time_sync_btn_sync)
            waitForText(syncBtn)
            composeRule.onNodeWithText(syncBtn).performClick()
            waitForText(str(R.string.google_time_sync_status_success), timeoutMs = 15_000L)
            capture("10_screencap_ggtimesync")
        }

        // 14-15. HTTPS Cert (Expired warning + Valid full chain & history)
        if (shouldCapture("11_screencap_checkcert_expired") || shouldCapture("11_screencap_checkcert_chain")) {
            openMoreTool(R.string.nav_https_cert)
            val fetchBtn = str(R.string.https_cert_btn_fetch)
            waitForText(fetchBtn)

            if (shouldCapture("11_screencap_checkcert_expired")) {
                setFieldValue(str(R.string.https_cert_label_host), "expired.badssl.com")
                composeRule.onNodeWithText(fetchBtn).performClick()
                waitForText("expired.badssl.com", substring = true, timeoutMs = 15_000L)
                waitForText(str(R.string.https_cert_section_subject), timeoutMs = 15_000L)
                capture("11_screencap_checkcert_expired")
            }

            if (shouldCapture("11_screencap_checkcert_chain")) {
                setFieldValue(str(R.string.https_cert_label_host), "google.com")
                composeRule.onNodeWithText(fetchBtn).performClick()
                waitForAnyText(
                    listOf("*.google.com", "Valid · ", str(R.string.https_cert_validity_valid)),
                    timeoutMs = 15_000L,
                )
                waitForText(str(R.string.https_cert_btn_recheck), timeoutMs = 15_000L)
                composeRule.onNode(verticalScrollableMatcher())
                    .performScrollToNode(hasText(str(R.string.https_cert_history_title)))
                capture("11_screencap_checkcert_chain")
            }
        }

        // 16. Device Info
        if (shouldCapture("12_screencap_deviceinfo")) {
            openMoreTool(R.string.nav_device_info)
            waitForText(str(R.string.device_info_section_network), timeoutMs = 10_000L)
            capture("12_screencap_deviceinfo")
        }

        // 17-19. Curl (--resolve HTTP 200, -k expired.badssl.com, Options dropdown) + 21. Quick-Peek Logs
        if (
            shouldCapture("13_screencap_curl_options") ||
            shouldCapture("13_screencap_curl_badcert") ||
            shouldCapture("13_screencap_curl_good") ||
            shouldCapture("14_screencap_applogs_quickpeek")
        ) {
            openMoreTool(R.string.nav_curl)
            val runCurlBtn = str(R.string.curl_btn_run)
            waitForText(runCurlBtn)

            if (shouldCapture("13_screencap_curl_badcert")) {
                setFieldValue(str(R.string.curl_label_target), "expired.badssl.com")
                openCurlOptionsMenu()
                composeRule.onNodeWithText(str(R.string.curl_options_clear_all)).performClick()
                tapCurlOption("-k")
                tapCurlOption("-i")
                Espresso.pressBack()
                composeRule.waitForIdle()
                composeRule.onNodeWithText(runCurlBtn).performClick()
                waitForText(str(R.string.curl_notice_tls_bypassed), timeoutMs = 15_000L)
                capture("13_screencap_curl_badcert")
            }

            if (shouldCapture("13_screencap_curl_good")) {
                val exampleIp = runBlocking {
                    withContext(Dispatchers.IO) {
                        val all = InetAddress.getAllByName("example.com")
                        all.firstOrNull { it is Inet4Address }?.hostAddress
                            ?: all.firstOrNull()?.hostAddress
                            ?: "93.184.215.14"
                    }
                }
                openCurlOptionsMenu()
                composeRule.onNodeWithText(str(R.string.curl_options_clear_all)).performClick()
                tapCurlOption("-v")
                tapCurlOption("-i")
                tapCurlOption("-w")
                tapCurlOption("--resolve")
                Espresso.pressBack()
                composeRule.waitForIdle()

                setFieldValue(str(R.string.curl_label_target_resolve), "example.com:443:$exampleIp")
                if (!existsWithText("https://example.com", substring = true)) {
                    composeRule.onNodeWithText(str(R.string.curl_opt_https)).performClick()
                    composeRule.waitForIdle()
                }
                composeRule.onNodeWithText(runCurlBtn).performClick()
                waitUntilOptional(2_000L) { !buttonExists(R.string.curl_btn_run) }
                waitForButton(R.string.curl_btn_run, timeoutMs = 20_000L)
                waitForText("* ", substring = true, timeoutMs = 5_000L)
                capture("13_screencap_curl_good")
            }

            if (shouldCapture("13_screencap_curl_options")) {
                openCurlOptionsMenu()
                waitForText(str(R.string.curl_opt_resolve_desc))
                capture("13_screencap_curl_options")
                Espresso.pressBack()
                composeRule.waitForIdle()
            }

            if (shouldCapture("14_screencap_applogs_quickpeek")) {
                // Ensure a warning/error entry exists and show TopAppBar quick-peek icon cleanly.
                AppLogger.getInstance(File(targetContext.filesDir, "app-logs.log")).w(
                    LogCategory.CURL,
                    "Sample TLS verification warning recorded for diagnostics preview",
                )
                runBlocking { settingsRepo.updateQuickPeekMode(QuickLogPeekMode.ALWAYS) }
                waitForContentDescription(str(R.string.cd_quick_logs_peek), timeoutMs = 5_000L)
                composeRule.onNodeWithContentDescription(str(R.string.cd_quick_logs_peek)).performClick()
                waitForText(str(R.string.logs_quick_peek_title), timeoutMs = 5_000L)
                capture("14_screencap_applogs_quickpeek")
                Espresso.pressBack()
                composeRule.waitForIdle()
                runBlocking { settingsRepo.updateQuickPeekMode(QuickLogPeekMode.SMART) }
            }
        }

        // 20. App Logs (Full Viewer)
        if (shouldCapture("14_screencap_applogs")) {
            openMoreTool(R.string.nav_app_logs)
            waitForText(str(R.string.logs_btn_share), timeoutMs = 5_000L)
            capture("14_screencap_applogs")
        }

        // 22-24. Presets Manager (Presets, Environments, Workflows)
        // + 8. Bulk Actions (Workflow Run Results)
        // + 9. Bulk Actions (Multi-Preset Comparison Table)
        if (
            shouldCapture("15_screencap_presets_tab") ||
            shouldCapture("15_screencap_presets_environments") ||
            shouldCapture("15_screencap_presets_workflows") ||
            shouldCapture("6_screencap_bulkactions") ||
            shouldCapture("6_screencap_bulkactions_comparison")
        ) {
            openMoreTool(R.string.more_tools_presets_title)
            waitForTag(PresetTestTags.MANAGEMENT_LIST, timeoutMs = 10_000L)

            if (shouldCapture("15_screencap_presets_tab")) {
                capture("15_screencap_presets_tab")
            }

            if (shouldCapture("15_screencap_presets_environments")) {
                val sampleEnvRef = PresetRef(PresetSource.LOCAL, "sample-env-public")
                runBlocking {
                    presetRepo.loadSampleEnvironment()
                    presetRepo.selectEnvironment(null)
                }
                composeRule.waitForIdle()
                composeRule.onNodeWithText(
                    str(R.string.preset_mgmt_tab_environments).substringBefore(" ("),
                    substring = true,
                ).performClick()
                waitForTag(PresetTestTags.ENVIRONMENT_MANAGEMENT_LIST, timeoutMs = 5_000L)
                capture("15_screencap_presets_environments")
                runBlocking {
                    presetRepo.deleteEnvironment(sampleEnvRef)
                }
                composeRule.waitForIdle()
            }

            if (shouldCapture("15_screencap_presets_workflows") || shouldCapture("6_screencap_bulkactions")) {
                composeRule.onNodeWithText(
                    str(R.string.preset_mgmt_tab_workflows).substringBefore(" ("),
                    substring = true,
                ).performClick()
                waitForTag(PresetTestTags.WORKFLOW_MANAGEMENT_LIST, timeoutMs = 5_000L)

                if (shouldCapture("15_screencap_presets_workflows")) {
                    capture("15_screencap_presets_workflows")
                }

                if (shouldCapture("6_screencap_bulkactions")) {
                    if (isDnsReachable("1.1.1.1")) {
                        composeRule.onNodeWithText(str(R.string.wf_action_run)).performClick()
                    } else {
                        val localDns = activeDnsServer() ?: "10.0.2.3"
                        val gw = activeGatewayIp() ?: "127.0.0.1"
                        PendingBulkLaunchStore.post(
                            CompiledBulkLaunch(
                                config = BulkConfig(
                                    outputFile = null,
                                    timeoutMs = 8_000L,
                                    commands = linkedMapOf(
                                        "01_baseline" to "comment 'Start baseline diagnostics'",
                                        "02_resolve_example" to "dig @$localDns example.com",
                                        "03_ping_gateway" to "ping -c 3 $gw",
                                        "04_ntp_offset" to "ntp pool.ntp.org",
                                        "05_tls_cert" to "checkcert -p 443 example.com",
                                        "06_http_head" to "curl -I --secure example.com",
                                    ),
                                ),
                                sourceLabel = "Workflow: Public Baseline Check",
                                autoRun = true,
                            )
                        )
                        openMoreTool(R.string.nav_bulk_actions)
                    }
                    waitForAnyText(
                        listOf(
                            str(R.string.bulk_btn_write_csv),
                            str(R.string.bulk_btn_write_txt),
                        ),
                        timeoutMs = 45_000L,
                    )
                    waitForText(str(R.string.bulk_btn_run), timeoutMs = 45_000L)
                    capture("6_screencap_bulkactions")
                }
            }

            if (shouldCapture("6_screencap_bulkactions_comparison")) {
                openMoreTool(R.string.more_tools_presets_title)
                if (composeRule.onAllNodesWithTag(PresetTestTags.ENVIRONMENT_MANAGEMENT_LIST).fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithTag(PresetTestTags.WORKFLOW_MANAGEMENT_LIST).fetchSemanticsNodes().isNotEmpty()
                ) {
                    composeRule.onNode(
                        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and
                            hasText(str(R.string.preset_mgmt_tab_presets).substringBefore(" ("), substring = true)
                    ).performClick()
                }
                waitForTag(PresetTestTags.MANAGEMENT_MULTI_SELECT_TOGGLE, timeoutMs = 5_000L)
                waitForTag(PresetTestTags.MANAGEMENT_LIST, timeoutMs = 5_000L)

                composeRule.onNodeWithTag(PresetTestTags.MANAGEMENT_MULTI_SELECT_TOGGLE).performClick()
                selectPresetInManagement("NTP Pool (Public)")
                selectPresetInManagement("NTP Pool #1")
                // Scroll past cURL to Traceroute so both cURL cards sit clear of the sticky Run-on-All bar.
                composeRule.onNodeWithTag(PresetTestTags.MANAGEMENT_LIST)
                    .performScrollToNode(hasText("Traceroute example.com"))
                composeRule.waitForIdle()
                selectPresetInManagement("HTTPS HEAD example.com")
                selectPresetInManagement("HTTPS HEAD example.org")
                waitForText(localizedContext.getString(R.string.preset_mgmt_btn_run_selected, 4), timeoutMs = 5_000L)
                composeRule.onNodeWithTag(PresetTestTags.MANAGEMENT_RUN_SELECTED_BUTTON).performClick()

                waitForTag("bulk_comparison_section", timeoutMs = 45_000L)
                waitForText(localizedContext.getString(R.string.bulk_comparison_title, 2), timeoutMs = 10_000L)
                waitForText(str(R.string.bulk_btn_run), timeoutMs = 15_000L)
                if (existsWithText(str(R.string.bulk_btn_expand))) {
                    composeRule.onNodeWithText(str(R.string.bulk_btn_expand)).performClick()
                    composeRule.waitForIdle()
                }
                capture("6_screencap_bulkactions_comparison")
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Navigation & Interaction Helpers
    // ─────────────────────────────────────────────────────────────────────────

    private fun shouldCapture(name: String): Boolean {
        if (filters.isEmpty()) return true
        val lower = name.lowercase()
        return filters.any { lower.contains(it) }
    }

    private fun str(resId: Int): String = localizedContext.getString(resId)

    private fun navigateBottomTab(labelResId: Int) {
        Espresso.closeSoftKeyboard()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText(str(labelResId))
        ).performClick()
        composeRule.waitForIdle()
    }

    private fun isOnMoreHubScreen(): Boolean =
        composeRule.onAllNodes(
            hasText(str(R.string.nav_more)) and
                !SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and
                !SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        ).fetchSemanticsNodes().isNotEmpty()

    private fun openMoreHub() {
        var didNavigate = false
        if (!isOnMoreHubScreen()) {
            navigateBottomTab(R.string.nav_more)
            didNavigate = true
        }
        // Pop back to root of More tab if a sub-screen under More was active.
        if (!isOnMoreHubScreen()) {
            navigateBottomTab(R.string.nav_more)
            didNavigate = true
        }
        composeRule.waitUntil(5_000L) { isOnMoreHubScreen() }
        if (didNavigate) {
            // Allow NavHost pop/switch transition to finish so MoreTools reaches RESUMED before clicking.
            Thread.sleep(450)
            composeRule.waitForIdle()
        }
    }

    private fun buttonMatcher(labelResId: Int): SemanticsMatcher =
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button) and
            hasClickAction() and
            hasText(str(labelResId))

    private fun buttonExists(labelResId: Int): Boolean =
        composeRule.onAllNodes(buttonMatcher(labelResId)).fetchSemanticsNodes().isNotEmpty()

    private fun waitForButton(labelResId: Int, timeoutMs: Long = 10_000L) {
        composeRule.waitUntil(timeoutMs) { buttonExists(labelResId) }
    }

    private fun clickButton(labelResId: Int) {
        composeRule.onNode(buttonMatcher(labelResId)).performClick()
        composeRule.waitForIdle()
    }

    private fun verticalScrollableMatcher(): SemanticsMatcher =
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    private fun openMoreTool(labelResId: Int) {
        openMoreHub()
        val label = str(labelResId)
        composeRule.onNode(verticalScrollableMatcher()).performScrollToNode(hasText(label))
        composeRule.waitForIdle()
        composeRule.onNodeWithText(label).performClick()
        composeRule.waitForIdle()
    }

    private fun selectPresetInManagement(name: String) {
        composeRule.onNodeWithTag(PresetTestTags.MANAGEMENT_LIST)
            .performScrollToNode(hasText(name))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(name).onFirst().performClick()
        composeRule.waitForIdle()
    }

    private fun tapCurlOption(flag: String) {
        composeRule.onAllNodesWithText(flag).onLast().performClick()
        composeRule.waitForIdle()
    }

    private fun setFieldValue(label: String, value: String) {
        val node: SemanticsNodeInteraction = composeRule.onNode(
            hasSetTextAction() and hasText(label, substring = true),
            useUnmergedTree = false,
        )
        node.performClick()
        node.performTextReplacement(value)
        Espresso.closeSoftKeyboard()
        composeRule.waitForIdle()
    }

    private fun openCurlOptionsMenu() {
        val optionsLabel = str(R.string.curl_options_label)
        val clearAllLabel = str(R.string.curl_options_clear_all)
        if (!existsWithText(optionsLabel)) {
            composeRule.onNode(verticalScrollableMatcher()).performScrollToNode(hasText(optionsLabel))
            composeRule.waitForIdle()
        }
        repeat(3) {
            if (existsWithText(clearAllLabel)) return
            composeRule.onNodeWithText(optionsLabel).performClick()
            composeRule.waitForIdle()
            if (waitUntilOptional(1_500L) { existsWithText(clearAllLabel) }) return
        }
        waitForText(clearAllLabel, timeoutMs = 5_000L)
    }

    private fun existsWithText(text: String, substring: Boolean = false): Boolean =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun waitForText(text: String, substring: Boolean = false, timeoutMs: Long = 10_000L) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForAnyText(texts: List<String>, timeoutMs: Long = 10_000L) {
        composeRule.waitUntil(timeoutMs) {
            texts.any { t ->
                composeRule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    private fun waitForTag(tag: String, timeoutMs: Long = 10_000L) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForContentDescription(cd: String, timeoutMs: Long = 10_000L) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithContentDescription(cd).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitUntilOptional(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(250)
        }
        return condition()
    }

    private fun isDnsReachable(server: String): Boolean = runBlocking {
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = SimpleResolver(server).apply {
                    timeout = Duration.ofSeconds(2)
                }
                val q = Message.newQuery(Record.newRecord(Name.fromString("example.com."), Type.A, DClass.IN))
                resolver.send(q)
                true
            }.getOrDefault(false)
        }
    }

    private fun activeDnsServer(): String? {
        val cm = targetContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val net = cm.activeNetwork ?: return null
        val lp = cm.getLinkProperties(net) ?: return null
        return lp.dnsServers.firstOrNull { it is Inet4Address }?.hostAddress
            ?: lp.dnsServers.firstOrNull()?.hostAddress
    }

    private fun activeGatewayIp(): String? {
        val cm = targetContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val net = cm.activeNetwork ?: return null
        val lp = cm.getLinkProperties(net) ?: return null
        return lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            ?: lp.routes.firstOrNull { it.gateway != null }?.gateway?.hostAddress
    }

    private fun capture(name: String) {
        Espresso.closeSoftKeyboard()
        composeRule.waitForIdle()
        Thread.sleep(400)
        val outFile = File(screenshotDir, "$name.png")
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: error("UiAutomation.takeScreenshot() returned null for $name")
        try {
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        } finally {
            bitmap.recycle()
        }
    }
}
