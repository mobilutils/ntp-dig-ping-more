package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguageManager
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.runBlocking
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
        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_ipv4_used)).assertIsDisplayed()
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

        composeRule.onNodeWithText("1.0.0.1").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Toggle OFF: server stays displayed while disabled hint reappears
        composeRule.onNodeWithText(enableLabel).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(disabledHint)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("1.0.0.1")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
