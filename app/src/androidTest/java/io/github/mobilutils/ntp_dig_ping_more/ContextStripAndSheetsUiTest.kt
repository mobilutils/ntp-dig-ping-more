package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.Preset
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetCatalog
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetEnvironment
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSource
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextMdmLocks
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextStrip
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextStripTestTags
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextStripWithQuickSheets
import io.github.mobilutils.ntp_dig_ping_more.ui.components.CustomDnsQuickSheet
import io.github.mobilutils.ntp_dig_ping_more.ui.components.DnsFamilyMapper
import io.github.mobilutils.ntp_dig_ping_more.ui.components.DnsFamilyQuickSheet
import io.github.mobilutils.ntp_dig_ping_more.ui.components.EnvironmentQuickSheet
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ProxyQuickSheet
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ContextStripAndSheetsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val radioRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
    private val switchRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    private fun getString(resId: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(resId, *args)

    @Test
    fun contextStrip_activeAndInactiveLabels_touchTargets_andConditionalChips() {
        var mdmClicks = 0
        var showProxy by mutableStateOf(true)
        var hasMdm by mutableStateOf(true)
        var activeEnv by mutableStateOf<String?>("Paris Corp")
        var dnsEnabled by mutableStateOf(true)
        var dnsFamily by mutableStateOf(DnsAddressFamily.IPV6_ONLY)
        var proxyEnabled by mutableStateOf(true)

        composeRule.setContent {
            NtpDigPingMoreTheme {
                ContextStrip(
                    activeEnvironmentName = activeEnv,
                    dnsServerEnabled = dnsEnabled,
                    activeDnsServer = "1.1.1.1",
                    dnsAddressFamily = dnsFamily,
                    hasRoutableIpv6 = true,
                    proxyEnabled = proxyEnabled,
                    hasMdmConfig = hasMdm,
                    showProxyChip = showProxy,
                    onEnvironmentClick = {},
                    onCustomDnsClick = {},
                    onDnsFamilyClick = {},
                    onProxyClick = {},
                    onNavigateToMdmConfigs = { mdmClicks++ },
                )
            }
        }

        // Active labels & >= 48dp touch targets
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_ENVIRONMENT)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithText("Paris Corp").assertIsDisplayed()

        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_CUSTOM_DNS)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithText(getString(R.string.ctx_strip_dns_active, "1.1.1.1")).assertIsDisplayed()

        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_DNS_FAMILY)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithText(getString(R.string.ctx_strip_family_ipv6)).assertIsDisplayed()

        composeRule.onNodeWithTag(ContextStripTestTags.STRIP_ROW)
            .performScrollToNode(androidx.compose.ui.test.hasTestTag(ContextStripTestTags.CHIP_PROXY))
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_PROXY)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithText(getString(R.string.ctx_strip_proxy_active)).assertIsDisplayed()

        composeRule.onNodeWithTag(ContextStripTestTags.STRIP_ROW)
            .performScrollToNode(androidx.compose.ui.test.hasTestTag(ContextStripTestTags.CHIP_IT_MANAGED))
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_IT_MANAGED)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, mdmClicks)

        // Inactive overrides + showProxyChip = false + hasMdmConfig = false
        composeRule.runOnIdle {
            activeEnv = null
            dnsEnabled = false
            dnsFamily = DnsAddressFamily.SYSTEM
            proxyEnabled = false
            showProxy = false
            hasMdm = false
        }

        composeRule.onNodeWithText(getString(R.string.ctx_strip_no_environment)).assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.ctx_strip_dns_system)).assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.ctx_strip_family_auto)).assertIsDisplayed()
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_PROXY).assertDoesNotExist()
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_IT_MANAGED).assertDoesNotExist()
    }

    @Test
    fun contextStripWithQuickSheets_opensSheetsAndUpdatesDnsFamilyWithNoIpv6Warning() {
        var settingsState by mutableStateOf(
            SettingsUiState(
                ipv6DnsResolution = false,
                ipv4DnsResolution = false,
                hasDeviceIpv6 = false,
            )
        )

        composeRule.setContent {
            NtpDigPingMoreTheme {
                ContextStripWithQuickSheets(
                    settingsState = settingsState,
                    catalog = PresetCatalog(),
                    mdmLocks = ContextMdmLocks(),
                    hasMdmConfig = false,
                    showProxyChip = true,
                    onSelectEnvironment = { _, _ -> },
                    onManageEnvironments = {},
                    onDnsServerEnabledChange = { settingsState = settingsState.copy(dnsServerEnabled = it) },
                    onDnsServerChange = { settingsState = settingsState.copy(dnsServerInput = it) },
                    onDnsServerQuickPick = { settingsState = settingsState.copy(dnsServerInput = it, savedDnsServer = it) },
                    onClearDnsServer = { settingsState = settingsState.copy(dnsServerInput = "") },
                    onTestDnsServer = {},
                    onDnsAddressFamilyChange = { family ->
                        val (v6, v4) = DnsFamilyMapper.toBooleans(family)
                        settingsState = settingsState.copy(
                            ipv6DnsResolution = v6,
                            ipv4DnsResolution = v4,
                        )
                    },
                    onProxyEnabledChange = { settingsState = settingsState.copy(proxyEnabled = it) },
                    onTestProxy = {},
                    onOpenNetworkSettings = {},
                    onNavigateToMdmConfigs = {},
                )
            }
        }

        // Open DNS Family sheet
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_DNS_FAMILY).performClick()
        composeRule.onNodeWithTag(ContextStripTestTags.SHEET_DNS_FAMILY).assertIsDisplayed()

        // Select IPv4 only
        composeRule.onNode(hasText(getString(R.string.ctx_sheet_family_ipv4_label)) and radioRole)
            .performClick()
        assertTrue(settingsState.ipv4DnsResolution)
        assertFalse(settingsState.ipv6DnsResolution)
        composeRule.onNodeWithTag(ContextStripTestTags.FAMILY_NO_IPV6_WARNING).assertDoesNotExist()

        // Select IPv6 only while hasDeviceIpv6 = false -> amber warning + Switch to Auto
        composeRule.onNode(hasText(getString(R.string.ctx_sheet_family_ipv6_label)) and radioRole)
            .performClick()
        assertTrue(settingsState.ipv6DnsResolution)
        assertFalse(settingsState.ipv4DnsResolution)
        composeRule.onNodeWithTag(ContextStripTestTags.FAMILY_NO_IPV6_WARNING).assertIsDisplayed()

        // Tap 1-tap "Switch to Auto"
        composeRule.onNodeWithTag(ContextStripTestTags.FAMILY_SWITCH_AUTO_BUTTON)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertFalse(settingsState.ipv6DnsResolution)
        assertFalse(settingsState.ipv4DnsResolution)
        composeRule.onNode(hasText(getString(R.string.ctx_sheet_family_auto_label)) and radioRole)
            .assertIsSelected()
    }

    @Test
    fun customDnsQuickSheet_handlesFailureTurnOff_andDisablesWhenMdmLocked() {
        var locked by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var server by mutableStateOf("10.255.0.53")

        composeRule.setContent {
            NtpDigPingMoreTheme {
                CustomDnsQuickSheet(
                    dnsServerEnabled = enabled,
                    dnsServerInput = server,
                    dnsServerError = null,
                    isTestingDns = false,
                    dnsTestResult = DnsServerTestResult(
                        success = false,
                        latencyMs = 2000L,
                        errorDetail = "Timeout",
                    ),
                    dnsLastTested = 1_700_000_000_000L,
                    isMdmLocked = locked,
                    onDnsServerEnabledChange = { enabled = it },
                    onDnsServerChange = { server = it },
                    onDnsServerQuickPick = { server = it },
                    onClearDnsServer = { server = "" },
                    onTestDnsServer = {},
                    onOpenNetworkSettings = {},
                    onDismiss = {},
                )
            }
        }

        // Failure card displays 1-tap "Turn off Custom DNS"
        composeRule.onNodeWithTag(ContextStripTestTags.DNS_TURN_OFF_BUTTON)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertFalse(enabled)

        // When MDM-locked: banner shown, switch & test button disabled
        composeRule.runOnIdle {
            enabled = true
            locked = true
        }
        composeRule.onNodeWithTag(ContextStripTestTags.MDM_LOCKED_BANNER).assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.ctx_sheet_mdm_locked_caption)).assertIsDisplayed()
        composeRule.onNode(hasText(getString(R.string.ctx_sheet_dns_switch_label)) and switchRole and isToggleable())
            .assertIsNotEnabled()
        composeRule.onNodeWithTag(ContextStripTestTags.DNS_TEST_BUTTON).assertIsNotEnabled()
    }

    @Test
    fun dnsFamilyAndProxySheets_respectMdmLock_andShowProxyTest() {
        var showProxySheet by mutableStateOf(false)
        var proxyTestClicks = 0

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = true) {
                if (!showProxySheet) {
                    DnsFamilyQuickSheet(
                        selectedFamily = DnsAddressFamily.IPV6_ONLY,
                        hasRoutableIpv6 = false,
                        isMdmLocked = true,
                        onSelectFamily = {},
                        onOpenNetworkSettings = {},
                        onDismiss = {},
                    )
                } else {
                    ProxyQuickSheet(
                        proxyEnabled = true,
                        pacSourceMode = PacSourceMode.URL,
                        proxyPacUrl = "http://pac.corp.local/proxy.pac",
                        proxyPacUrlError = null,
                        isTestingProxy = false,
                        proxyTestResult = "✓ DIRECT (42 ms)",
                        proxyLastTested = 1_700_000_000_000L,
                        isMdmLocked = true,
                        onProxyEnabledChange = {},
                        onTestProxy = { proxyTestClicks++ },
                        onOpenNetworkSettings = {},
                        onDismiss = {},
                    )
                }
            }
        }

        // Locked DNS Family sheet disables radio buttons and hides Switch to Auto
        composeRule.onNodeWithTag(ContextStripTestTags.MDM_LOCKED_BANNER).assertIsDisplayed()
        composeRule.onNode(hasText(getString(R.string.ctx_sheet_family_auto_label)) and radioRole)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag(ContextStripTestTags.FAMILY_NO_IPV6_WARNING).assertIsDisplayed()
        composeRule.onNodeWithTag(ContextStripTestTags.FAMILY_SWITCH_AUTO_BUTTON).assertDoesNotExist()

        // Switch to locked Proxy sheet
        composeRule.runOnIdle { showProxySheet = true }
        composeRule.onNodeWithTag(ContextStripTestTags.SHEET_PROXY).assertIsDisplayed()
        composeRule.onNodeWithTag(ContextStripTestTags.MDM_LOCKED_BANNER).assertIsDisplayed()
        composeRule.onNode(hasText(getString(R.string.ctx_sheet_proxy_switch_label)) and switchRole and isToggleable())
            .assertIsNotEnabled()
        composeRule.onNodeWithTag(ContextStripTestTags.PROXY_TEST_BUTTON).assertIsNotEnabled()
        composeRule.onNodeWithText("http://pac.corp.local/proxy.pac").assertIsDisplayed()
        composeRule.onNodeWithText("✓ DIRECT (42 ms)").assertIsDisplayed()
        assertEquals(0, proxyTestClicks)
    }

    @Test
    fun environmentQuickSheet_listsEnvironments_showsMdmBadge_andReappliesOnDrift() {
        val ntpPreset = Preset(
            id = "corp-ntp",
            name = "Corp NTP",
            feature = PresetFeature.NTP,
            source = PresetSource.MDM,
            configuration = NtpPresetConfig("time.corp.local", 123),
        )
        val env = PresetEnvironment(
            id = "store-net",
            name = "Store Network",
            selections = mapOf(PresetFeature.NTP to "corp-ntp"),
            source = PresetSource.MDM,
        )
        val catalog = PresetCatalog(
            presets = listOf(ntpPreset),
            selections = mapOf(PresetFeature.NTP to ntpPreset.ref),
            environments = listOf(env),
            activeEnvironment = env.ref,
            dirtyFeatures = setOf(PresetFeature.NTP),
        )
        var reapplied = false

        composeRule.setContent {
            NtpDigPingMoreTheme {
                EnvironmentQuickSheet(
                    catalog = catalog,
                    onSelectEnvironment = { ref, forceReapply ->
                        if (ref == env.ref && forceReapply) reapplied = true
                    },
                    onManageEnvironments = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag(ContextStripTestTags.SHEET_ENVIRONMENT).assertIsDisplayed()
        composeRule.onNodeWithText("Store Network").assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.ctx_sheet_mdm_locked_caption)).assertIsDisplayed()
        composeRule.onNodeWithTag(ContextStripTestTags.ENV_REAPPLY_BUTTON)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(reapplied)
    }
}
