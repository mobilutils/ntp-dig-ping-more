package io.github.mobilutils.ntp_dig_ping_more

import android.os.Bundle
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguageManager
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextStripTestTags
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class DnsFamilyUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        ManagedConfigRepository.restrictionsBundleOverride = null
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settingsRepo = SettingsRepository(context)
        AppLanguageManager.applyLanguage(context, AppLanguage.SYSTEM)
        runBlocking {
            settingsRepo.updateAppLanguage(AppLanguage.SYSTEM)
            settingsRepo.updateIpv6DnsResolution(false)
            settingsRepo.updateIpv4DnsResolution(false)
            settingsRepo.updateDnsServerEnabled(false)
            settingsRepo.updateDnsServer("")
            settingsRepo.saveProxyConfig(ProxyConfig(enabled = false, pacUrl = ""))
        }
    }

    @After
    fun tearDown() {
        ManagedConfigRepository.restrictionsBundleOverride = null
    }

    @Test
    fun ipv4Badge_displaysTextAndContentDescription() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                Ipv4Badge(contentDescriptionText = context.getString(R.string.cd_ipv4_used))
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.badge_ipv4)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_ipv4_used))
            .assertIsDisplayed()
            .assertHasNoClickAction()
    }

    @Test
    fun badges_clickableMode_exposesButtonRoleAndInvokesOnClick() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var ipv6Clicks = 0
        var ipv4Clicks = 0
        var dnsClicks = 0
        var proxyClicks = 0

        composeRule.setContent {
            NtpDigPingMoreTheme {
                Column {
                    Ipv6Badge(onClick = { ipv6Clicks++ })
                    Ipv4Badge(onClick = { ipv4Clicks++ })
                    DnsBadge(dnsServer = "1.0.0.1", onClick = { dnsClicks++ })
                    ProxyBadge(
                        contentDescriptionText = context.getString(R.string.cd_proxy_active),
                        onClick = { proxyClicks++ },
                    )
                }
            }
        }

        val buttonRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_ipv6_active))
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(buttonRole)
            .performClick()

        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_ipv4_active))
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(buttonRole)
            .performClick()

        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_dns_active, "1.0.0.1"))
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(buttonRole)
            .performClick()

        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_proxy_active))
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(buttonRole)
            .performClick()

        assertEquals(1, ipv6Clicks)
        assertEquals(1, ipv4Clicks)
        assertEquals(1, dnsClicks)
        assertEquals(1, proxyClicks)
    }

    @Test
    fun badges_nonClickableMode_haveNoClickAction() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                Column {
                    Ipv6Badge(contentDescriptionText = context.getString(R.string.cd_ipv6_used))
                    Ipv4Badge(contentDescriptionText = context.getString(R.string.cd_ipv4_used))
                    DnsBadge(dnsServer = "1.0.0.1")
                    ProxyBadge()
                }
            }
        }

        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_ipv6_used))
            .assertIsDisplayed()
            .assertHasNoClickAction()
        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_ipv4_used))
            .assertIsDisplayed()
            .assertHasNoClickAction()
        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_dns_active, "1.0.0.1"))
            .assertIsDisplayed()
            .assertHasNoClickAction()
        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_proxy_used))
            .assertIsDisplayed()
            .assertHasNoClickAction()
    }

    @Test
    fun appRoot_tappingIpv6ContextChip_navigatesToManageNetworkAndToolsTabReturnsToToolsHome() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settingsRepo = SettingsRepository(context)
        runBlocking {
            settingsRepo.updateIpv6DnsResolution(true)
        }

        composeRule.setContent {
            NtpDigPingMoreTheme {
                AppRoot()
            }
        }

        val ipv6ChipCd = context.getString(
            R.string.ctx_strip_cd_family,
            context.getString(R.string.ctx_strip_family_ipv6),
        )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(ipv6ChipCd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_DNS_FAMILY).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.ctx_sheet_link_network_settings))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.settings_section_network)).assertIsDisplayed()

        composeRule.openToolsHome(context)
        composeRule.onNodeWithTag(NavShellTestTags.TOOLS_HOME_LIST).assertIsDisplayed()
    }

    @Test
    fun appRoot_tappingIpv6ContextChip_thenNtpThenDigThenNtp_neverStuckInSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settingsRepo = SettingsRepository(context)
        runBlocking {
            settingsRepo.updateIpv6DnsResolution(true)
        }

        composeRule.setContent {
            NtpDigPingMoreTheme {
                AppRoot()
            }
        }

        val ipv6ChipCd = context.getString(
            R.string.ctx_strip_cd_family,
            context.getString(R.string.ctx_strip_family_ipv6),
        )
        val ntpButton = context.getString(R.string.ntp_btn_check)
        val digButton = context.getString(R.string.dig_btn_run)
        val networkSection = context.getString(R.string.settings_section_network)

        // Open NTP Check and tap the IPv6 ContextStrip chip -> Network settings -> Manage
        composeRule.navigateToTool(context, AppScreen.NtpCheck)
        composeRule.onNodeWithText(ntpButton).assertIsDisplayed()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(ipv6ChipCd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_DNS_FAMILY).assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.ctx_sheet_link_network_settings))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(networkSection).assertIsDisplayed()

        // Navigate to NTP via Tools -> must return to NTP (not stay stuck in Manage/Settings)
        composeRule.navigateToTool(context, AppScreen.NtpCheck)
        composeRule.onNodeWithText(ntpButton).assertIsDisplayed()
        composeRule.onNodeWithText(networkSection).assertDoesNotExist()

        // Navigate to DIG -> opens DIG
        composeRule.navigateToTool(context, AppScreen.DigTest)
        composeRule.onNodeWithText(digButton).assertIsDisplayed()

        // Navigate to NTP again -> must show NTP (must NOT restore Settings)
        composeRule.navigateToTool(context, AppScreen.NtpCheck)
        composeRule.onNodeWithText(ntpButton).assertIsDisplayed()
        composeRule.onNodeWithText(networkSection).assertDoesNotExist()
    }

    @Test
    fun appRoot_tappingDnsContextChipFromDig_thenDigAndNtp_navigatesCleanly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settingsRepo = SettingsRepository(context)
        runBlocking {
            settingsRepo.updateDnsServerEnabled(true)
            settingsRepo.updateDnsServer("1.0.0.1")
        }

        composeRule.setContent {
            NtpDigPingMoreTheme {
                AppRoot()
            }
        }

        val dnsChipCd = context.getString(
            R.string.ctx_strip_cd_dns,
            context.getString(R.string.ctx_strip_dns_active, "1.0.0.1"),
        )
        val ntpButton = context.getString(R.string.ntp_btn_check)
        val digButton = context.getString(R.string.dig_btn_run)
        val customDnsSection = context.getString(R.string.settings_section_custom_dns)

        // Navigate to DIG and tap the Custom DNS ContextStrip chip -> Network settings (Custom DNS)
        composeRule.navigateToTool(context, AppScreen.DigTest)
        composeRule.onNodeWithText(digButton).assertIsDisplayed()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(dnsChipCd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_CUSTOM_DNS).assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.ctx_sheet_link_network_settings))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(customDnsSection).assertIsDisplayed()

        // Navigate back to DIG -> must show DIG (not stay stuck in Manage/Settings)
        composeRule.navigateToTool(context, AppScreen.DigTest)
        composeRule.onNodeWithText(digButton).assertIsDisplayed()
        composeRule.onNodeWithText(customDnsSection).assertDoesNotExist()

        // Navigate to NTP -> must show NTP (not Settings)
        composeRule.navigateToTool(context, AppScreen.NtpCheck)
        composeRule.onNodeWithText(ntpButton).assertIsDisplayed()
        composeRule.onNodeWithText(customDnsSection).assertDoesNotExist()
    }

    @Test
    fun appRoot_tappingIpv4ContextChip_navigatesToManageNetwork() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settingsRepo = SettingsRepository(context)
        runBlocking {
            settingsRepo.updateIpv4DnsResolution(true)
        }

        composeRule.setContent {
            NtpDigPingMoreTheme {
                AppRoot()
            }
        }

        val ipv4ChipCd = context.getString(
            R.string.ctx_strip_cd_family,
            context.getString(R.string.ctx_strip_family_ipv4),
        )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(ipv4ChipCd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_DNS_FAMILY).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.ctx_sheet_link_network_settings))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.settings_section_network)).assertIsDisplayed()
    }

    @Test
    fun appRoot_tappingDnsContextChip_navigatesToManageCustomDns() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settingsRepo = SettingsRepository(context)
        runBlocking {
            settingsRepo.updateDnsServerEnabled(true)
            settingsRepo.updateDnsServer("1.0.0.1")
        }

        composeRule.setContent {
            NtpDigPingMoreTheme {
                AppRoot()
            }
        }

        val dnsChipCd = context.getString(
            R.string.ctx_strip_cd_dns,
            context.getString(R.string.ctx_strip_dns_active, "1.0.0.1"),
        )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(dnsChipCd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_CUSTOM_DNS).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.ctx_sheet_link_network_settings))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.settings_section_custom_dns))
            .assertIsDisplayed()
    }

    @Test
    fun appRoot_proxyContextChip_omittedOnUdpAndPresentOnHttpToolsAndNavigatesToManageProxy() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settingsRepo = SettingsRepository(context)
        runBlocking {
            settingsRepo.saveProxyConfig(ProxyConfig(enabled = false, pacUrl = ""))
        }

        composeRule.setContent {
            NtpDigPingMoreTheme {
                AppRoot()
            }
        }

        // Proxy chip must be omitted on UDP/ICMP tools like NTP Check
        composeRule.navigateToTool(context, AppScreen.NtpCheck)
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_PROXY).assertDoesNotExist()

        // Proxy chip must appear on HTTP/TLS tools like Google Time Sync
        composeRule.navigateToTool(context, AppScreen.GoogleTimeSync)
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_PROXY).assertIsDisplayed()

        runBlocking {
            settingsRepo.saveProxyConfig(
                ProxyConfig(enabled = true, pacUrl = "http://proxy.corp.com/proxy.pac"),
            )
        }
        val activeProxyCd = context.getString(
            R.string.ctx_strip_cd_proxy,
            context.getString(R.string.ctx_strip_proxy_active),
        )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(activeProxyCd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ContextStripTestTags.CHIP_PROXY).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.ctx_sheet_proxy_edit_link))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.settings_section_proxy))
            .assertIsDisplayed()

        composeRule.openToolsHome(context)
        composeRule.onNodeWithTag(NavShellTestTags.TOOLS_HOME_LIST).assertIsDisplayed()
    }

    @Test
    fun settingsScreen_proxyRowsAreFullRowToggleableAndRespectDisabledState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                SettingsScreen(initialSection = SettingsSection.PROXY)
            }
        }

        composeRule.waitForIdle()
        val proxySectionTitle = context.getString(R.string.settings_section_proxy)
        val proxyEnableLabel = context.getString(R.string.settings_proxy_enable_label)
        val proxyLoggingLabel = context.getString(R.string.settings_proxy_logging_label)

        composeRule.onNodeWithText(proxySectionTitle).assertIsDisplayed()

        val proxyEnableRow = composeRule.onNode(hasText(proxyEnableLabel) and isToggleable())
        val proxyLoggingRow = composeRule.onNode(hasText(proxyLoggingLabel) and isToggleable())

        proxyEnableRow.performScrollTo().assertIsOff()
        proxyLoggingRow.performScrollTo().assertIsOff().assertIsNotEnabled()

        // While proxy is disabled, tapping Enable Proxy Logging must not toggle it on
        proxyLoggingRow.performClick()
        composeRule.waitForIdle()
        proxyLoggingRow.assertIsOff()

        // Tapping the Enable Proxy row turns proxy on and unlocks Enable Proxy Logging
        proxyEnableRow.performScrollTo().performClick()
        composeRule.waitForIdle()
        proxyEnableRow.assertIsOn()

        proxyLoggingRow.performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        proxyLoggingRow.assertIsOn()
    }

    @Test
    fun settingsScreen_threeWayDnsFamilyControl_switchesCleanlyAndHandlesMdmAndTimeout() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                SettingsScreen(hasMdmConfig = false)
            }
        }

        // 3-way DNS resolution segmented control: Auto -> IPv4 -> IPv6 -> Auto
        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_AUTO).performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_IPV4).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_IPV4).assertIsSelected()
        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_AUTO).assertIsDisplayed()

        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_IPV6).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_IPV6).assertIsSelected()

        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_AUTO).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_AUTO).assertIsSelected()

        // Timeout quick-pick chip & +/- stepper
        composeRule.onNodeWithTag(SettingsTestTags.timeoutChipTag(10)).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SettingsTestTags.TIMEOUT_VALUE)
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.manage_timeout_value_sec, 10))
        composeRule.onNodeWithTag(SettingsTestTags.TIMEOUT_INCREMENT).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SettingsTestTags.TIMEOUT_VALUE)
            .assertTextEquals(context.getString(R.string.manage_timeout_value_sec, 11))

        // Managed by IT section hidden when hasMdmConfig == false
        composeRule.onNodeWithTag(SettingsTestTags.MDM_SECTION).assertDoesNotExist()
    }

    @Test
    fun settingsScreen_managedByItSectionVisibleOnlyWhenMdmActive() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                SettingsScreen(
                    hasMdmConfig = true,
                    onNavigateToMdmConfigs = {},
                )
            }
        }

        composeRule.onNodeWithTag(SettingsTestTags.MDM_SECTION)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.manage_mdm_view_btn))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun settingsScreen_mdmLockedRows_showLockCaptionDisableControlsAndExposeMdmSection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ManagedConfigRepository.restrictionsBundleOverride = {
            Bundle().apply {
                putBoolean("ipv6_dns_resolution", true)
                putBoolean("dns_server_enabled", true)
                putString("dns_server", "10.0.0.53")
                putBoolean("proxy_enabled", true)
                putString("proxy_pac_url", "http://pac.corp/proxy.pac")
            }
        }

        composeRule.setContent {
            NtpDigPingMoreTheme {
                SettingsScreen(onNavigateToMdmConfigs = {})
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag(SettingsTestTags.MDM_SECTION)
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_AUTO)
            .performScrollTo()
            .assertIsNotEnabled()
        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_IPV4)
            .performScrollTo()
            .assertIsNotEnabled()
        composeRule.onNodeWithTag(SettingsTestTags.DNS_FAMILY_IPV6)
            .performScrollTo()
            .assertIsNotEnabled()

        composeRule.onNode(hasText(context.getString(R.string.settings_dns_enable_label)) and isToggleable())
            .performScrollTo()
            .assertIsNotEnabled()

        composeRule.onNode(hasText(context.getString(R.string.settings_proxy_enable_label)) and isToggleable())
            .performScrollTo()
            .assertIsNotEnabled()

        val lockedCaption = context.getString(R.string.ctx_sheet_mdm_locked_caption)
        assertTrue(
            "Expected MDM locked caption '$lockedCaption' to be rendered",
            composeRule.onAllNodes(hasText(lockedCaption)).fetchSemanticsNodes().isNotEmpty(),
        )

        composeRule.onNodeWithTag(SettingsTestTags.MDM_SECTION)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun settingsScreen_generalLanguageSectionRendersAllThreeChips() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                SettingsScreen()
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.settings_section_general))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNode(
            hasText(context.getString(R.string.settings_language_system)) and hasClickAction()
        )
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsSelected()
        composeRule.onNodeWithText(context.getString(R.string.settings_language_english))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.settings_language_french))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun settingsScreen_customDnsSwitchTogglesControlsAndPreservesServer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                SettingsScreen()
            }
        }

        val enableLabel = context.getString(R.string.settings_dns_enable_label)
        val disabledHint = context.getString(R.string.settings_dns_server_hint_disabled)
        val enabledHint = context.getString(R.string.settings_dns_server_hint)

        composeRule.onNodeWithText(context.getString(R.string.settings_section_custom_dns))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(disabledHint)
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithText(enableLabel).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(enabledHint)
            .performScrollTo()
            .assertIsDisplayed()

        val checkboxRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        composeRule.onNode(checkboxRole and hasText("1.0.0.1")).performScrollTo().performClick()
        composeRule.waitForIdle()

        // Toggle OFF: server stays displayed in the input field while disabled hint reappears
        composeRule.onNodeWithText(enableLabel).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(disabledHint)
            .performScrollTo()
            .assertIsDisplayed()
        // When disabled, OutlinedTextField removes SetText; assert EditableText directly.
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("1.0.0.1"))
        )
            .performScrollTo()
            .assertIsDisplayed()
    }
}
