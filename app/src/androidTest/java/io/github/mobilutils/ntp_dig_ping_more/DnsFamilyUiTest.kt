package io.github.mobilutils.ntp_dig_ping_more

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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguageManager
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class DnsFamilyUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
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
    fun appRoot_tappingIpv6Badge_navigatesToSettingsAndMoreTabNavigatesToMoreTools() {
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

        val ipv6Cd = context.getString(R.string.cd_ipv6_active)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(ipv6Cd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(ipv6Cd).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.settings_section_network)).assertIsDisplayed()

        composeRule.onNode(
            hasText(context.getString(R.string.nav_more)) and
                hasClickAction() and
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab),
        ).performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText(context.getString(R.string.more_tools_show_mdm_configs)))
        composeRule.onNodeWithText(context.getString(R.string.more_tools_show_mdm_configs))
            .assertIsDisplayed()
    }

    @Test
    fun appRoot_tappingIpv6Badge_thenNtpThenDigThenNtp_neverStuckInSettings() {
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

        val ipv6Cd = context.getString(R.string.cd_ipv6_active)
        val ntpLabel = context.getString(R.string.nav_ntp_check)
        val digLabel = context.getString(R.string.nav_dig_test)
        val ntpButton = context.getString(R.string.ntp_btn_check)
        val digButton = context.getString(R.string.dig_btn_run)
        val networkSection = context.getString(R.string.settings_section_network)

        // Start on NTP and tap the IPv6 TopAppBar badge -> Settings
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(ipv6Cd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(ipv6Cd).assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(networkSection).assertIsDisplayed()

        // Tap NTP -> must return to NTP (not stay stuck in Settings)
        composeRule.onNode(hasText(ntpLabel) and hasClickAction()).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(ntpButton).assertIsDisplayed()
        composeRule.onNodeWithText(networkSection).assertDoesNotExist()

        // Tap DIG -> opens DIG
        composeRule.onNode(hasText(digLabel) and hasClickAction()).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(digButton).assertIsDisplayed()

        // Tap NTP again -> must return to NTP (must NOT restore Settings)
        composeRule.onNode(hasText(ntpLabel) and hasClickAction()).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(ntpButton).assertIsDisplayed()
        composeRule.onNodeWithText(networkSection).assertDoesNotExist()
    }

    @Test
    fun appRoot_tappingDnsBadgeFromDig_thenDigAndNtp_navigatesCleanly() {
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

        val dnsCd = context.getString(R.string.cd_dns_active, "1.0.0.1")
        val ntpLabel = context.getString(R.string.nav_ntp_check)
        val digLabel = context.getString(R.string.nav_dig_test)
        val ntpButton = context.getString(R.string.ntp_btn_check)
        val digButton = context.getString(R.string.dig_btn_run)
        val customDnsSection = context.getString(R.string.settings_section_custom_dns)

        // Navigate to DIG and tap the DNS TopAppBar badge -> Settings
        composeRule.onNode(hasText(digLabel) and hasClickAction()).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(digButton).assertIsDisplayed()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(dnsCd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(dnsCd).assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(customDnsSection).assertIsDisplayed()

        // Tap DIG -> must return to DIG (not stay stuck in Settings)
        composeRule.onNode(hasText(digLabel) and hasClickAction()).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(digButton).assertIsDisplayed()
        composeRule.onNodeWithText(customDnsSection).assertDoesNotExist()

        // Tap NTP -> must show NTP (not Settings)
        composeRule.onNode(hasText(ntpLabel) and hasClickAction()).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(ntpButton).assertIsDisplayed()
        composeRule.onNodeWithText(customDnsSection).assertDoesNotExist()
    }

    @Test
    fun appRoot_tappingIpv4Badge_navigatesToSettings() {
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

        val ipv4Cd = context.getString(R.string.cd_ipv4_active)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(ipv4Cd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(ipv4Cd).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.settings_section_network)).assertIsDisplayed()
    }

    @Test
    fun appRoot_tappingDnsBadge_navigatesToSettings() {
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

        val dnsCd = context.getString(R.string.cd_dns_active, "1.0.0.1")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(dnsCd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(dnsCd).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.settings_section_custom_dns))
            .assertIsDisplayed()
    }

    @Test
    fun appRoot_proxyBadge_requiresPacUrlAndNavigatesToSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settingsRepo = SettingsRepository(context)
        runBlocking {
            settingsRepo.saveProxyConfig(ProxyConfig(enabled = true, pacUrl = ""))
        }

        composeRule.setContent {
            NtpDigPingMoreTheme {
                AppRoot()
            }
        }

        composeRule.onNode(
            hasText(context.getString(R.string.nav_more)) and
                hasClickAction() and
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab),
        ).performClick()
        composeRule.waitForIdle()

        val googleTimeSyncLabel = context.getString(R.string.nav_google_time_sync)
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(googleTimeSyncLabel))
        composeRule.onNodeWithText(googleTimeSyncLabel).performClick()
        composeRule.waitForIdle()

        val proxyCd = context.getString(R.string.cd_proxy_active)
        composeRule.onNodeWithContentDescription(proxyCd).assertDoesNotExist()

        runBlocking {
            settingsRepo.saveProxyConfig(
                ProxyConfig(enabled = true, pacUrl = "http://proxy.corp.com/proxy.pac"),
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription(proxyCd)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(proxyCd).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.settings_section_proxy))
            .assertIsDisplayed()

        composeRule.onNode(
            hasText(context.getString(R.string.nav_more)) and
                hasClickAction() and
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab),
        ).performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText(context.getString(R.string.more_tools_show_mdm_configs)))
        composeRule.onNodeWithText(context.getString(R.string.more_tools_show_mdm_configs))
            .assertIsDisplayed()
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
    fun settingsScreen_ipv4AndIpv6CheckboxesAreMutuallyExclusive() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                SettingsScreen()
            }
        }

        val v6Label = context.getString(R.string.settings_ipv6_dns_resolution_label)
        val v4Label = context.getString(R.string.settings_ipv4_dns_resolution_label)

        composeRule.onNodeWithText(v6Label).assertIsDisplayed()
        composeRule.onNodeWithText(v4Label).assertIsDisplayed()

        // First two toggleable controls on SettingsScreen are IPv6 then IPv4 checkboxes
        val toggles = composeRule.onAllNodes(isToggleable())
        composeRule.onNodeWithText(v4Label).performClick()
        composeRule.waitForIdle()
        toggles[0].assertIsOff()
        toggles[1].assertIsOn()

        // Enabling IPv6 automatically unchecks IPv4
        composeRule.onNodeWithText(v6Label).performClick()
        composeRule.waitForIdle()
        toggles[0].assertIsOn()
        toggles[1].assertIsOff()

        // Unchecking IPv6 leaves both unchecked (System DNS)
        composeRule.onNodeWithText(v6Label).performClick()
        composeRule.waitForIdle()
        toggles[0].assertIsOff()
        toggles[1].assertIsOff()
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
        composeRule.onNodeWithText(context.getString(R.string.settings_language_system))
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
