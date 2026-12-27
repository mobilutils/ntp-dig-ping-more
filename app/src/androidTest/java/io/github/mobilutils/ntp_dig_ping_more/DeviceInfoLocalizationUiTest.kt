package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.DeviceInfo
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.DeviceInfoContent
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.SystemInfoRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class DeviceInfoLocalizationUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun frenchContext(): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(base.resources.configuration).apply {
            setLocale(Locale.FRENCH)
            setLayoutDirection(Locale.FRENCH)
        }
        return base.createConfigurationContext(config)
    }

    private fun setFrenchContent(deviceInfo: DeviceInfo): Context {
        val frContext = frenchContext()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalContext provides frContext,
                LocalConfiguration provides frContext.resources.configuration,
            ) {
                NtpDigPingMoreTheme {
                    DeviceInfoContent(deviceInfo = deviceInfo)
                }
            }
        }
        return frContext
    }

    private fun SemanticsNodeInteraction.getTextLayoutResult(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected text layout result action", action.action?.invoke(results) == true)
        assertTrue("Expected at least one TextLayoutResult", results.isNotEmpty())
        return results.first()
    }

    @Test
    fun deviceInfoContent_frenchLocale_localizesValuesAndPreservesCommentAndMonospaceStyles() {
        val frContext = setFrenchContent(
            DeviceInfo(
                deviceName = SystemInfoRepository.VALUE_UNKNOWN_DEVICE,
                deviceTime = SystemInfoRepository.VALUE_UNKNOWN,
                timeSinceReboot = SystemInfoRepository.VALUE_UNKNOWN,
                timeSinceScreenOff = SystemInfoRepository.TIME_SINCE_SCREEN_OFF_NOT_EXPOSED,
                activeNetworkType = SystemInfoRepository.NETWORK_CELLULAR,
                subnetMask = "255.255.255.0",
                defaultGateway = "192.168.1.1",
                batteryHealth = SystemInfoRepository.BATTERY_HEALTH_GOOD,
                totalRam = "8.0 GB",
                availableRam = "3.2 GB",
                usedRam = "4.8 GB",
                totalStorage = SystemInfoRepository.VALUE_UNKNOWN,
                availableStorage = null,
                usedStorage = null,
                mdmStatus = SystemInfoRepository.MDM_DEVICE_OWNER,
                isAppManaged = true,
            )
        )

        val unknownDevice = frContext.getString(R.string.device_info_value_unknown_device)
        val notExposed = frContext.getString(R.string.device_info_not_exposed_by_os)
        val cellular = frContext.getString(R.string.device_info_network_cellular)
        val batteryGood = frContext.getString(R.string.device_info_battery_health_good)
        val ramSummary = "Total : 8.0 GB | Disponible : 3.2 GB | Utilisée : 4.8 GB"
        val storageSummary = "Total : Inconnu"
        val mdmOwner = frContext.getString(R.string.device_info_mdm_device_owner)

        composeRule.onNodeWithText(unknownDevice).assertIsDisplayed()
        composeRule.onNodeWithText(notExposed).assertIsDisplayed()
        assertEquals(
            FontStyle.Italic,
            composeRule.onNodeWithText(notExposed).getTextLayoutResult().layoutInput.style.fontStyle,
        )

        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(cellular))
        composeRule.onNodeWithText(cellular).assertIsDisplayed()
        assertEquals(
            FontFamily.Monospace,
            composeRule.onNodeWithText("255.255.255.0").getTextLayoutResult().layoutInput.style.fontFamily,
        )
        assertEquals(
            FontFamily.Monospace,
            composeRule.onNodeWithText("192.168.1.1").getTextLayoutResult().layoutInput.style.fontFamily,
        )

        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(batteryGood))
        composeRule.onNodeWithText(batteryGood).assertIsDisplayed()

        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(ramSummary))
        composeRule.onNodeWithText(ramSummary).assertIsDisplayed()

        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(storageSummary))
        composeRule.onNodeWithText(storageSummary).assertIsDisplayed()

        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(mdmOwner))
        composeRule.onNodeWithText(mdmOwner).assertIsDisplayed()
    }

    @Test
    fun deviceInfoContent_frenchLocale_managedWithNullStatusUsesLocalizedFallback() {
        val frContext = setFrenchContent(
            DeviceInfo(
                deviceName = "SM-T575",
                isAppManaged = true,
                mdmStatus = null,
            )
        )

        val fallback = frContext.getString(R.string.device_info_mdm_managed_default)
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(fallback))
        composeRule.onNodeWithText(fallback).assertIsDisplayed()
    }
}
