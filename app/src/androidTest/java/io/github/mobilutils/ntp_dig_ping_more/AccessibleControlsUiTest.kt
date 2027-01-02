package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.components.AccessibleCheckboxRow
import io.github.mobilutils.ntp_dig_ping_more.ui.components.AccessibleRadioRow
import io.github.mobilutils.ntp_dig_ping_more.ui.components.AccessibleSwitchRow
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AccessibleControlsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val switchRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
    private val checkboxRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
    private val radioRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    @Test
    fun accessibleSwitchRow_singleMergedNodeAndDisabledGating() {
        var enabledChecked by mutableStateOf(false)
        var disabledChecked by mutableStateOf(false)

        composeRule.setContent {
            NtpDigPingMoreTheme {
                Column {
                    AccessibleSwitchRow(
                        checked = enabledChecked,
                        onCheckedChange = { enabledChecked = it },
                        label = "Enable option",
                        description = "Details",
                    )
                    AccessibleSwitchRow(
                        checked = disabledChecked,
                        onCheckedChange = { disabledChecked = it },
                        label = "Disabled option",
                        enabled = false,
                        leadingControl = true,
                        fillMaxWidth = false,
                    )
                }
            }
        }

        val enabledNode = composeRule.onNode(hasText("Enable option") and switchRole and isToggleable())
        composeRule.onAllNodes(hasText("Enable option") and isToggleable()).assertCountEquals(1)
        enabledNode.assertIsOff().performClick()
        assertTrue(enabledChecked)
        enabledNode.assertIsOn()

        val disabledNode = composeRule.onNode(hasText("Disabled option") and switchRole and isToggleable())
        disabledNode.assertIsNotEnabled().assertIsOff()
    }

    @Test
    fun accessibleCheckboxRow_keepsTrailingActionSeparate() {
        var checked by mutableStateOf(false)
        var helpClicks = 0

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = true) {
                AccessibleCheckboxRow(
                    checked = checked,
                    onCheckedChange = { checked = it },
                    label = "Load MDM",
                    trailing = {
                        IconButton(onClick = { helpClicks++ }) {
                            Icon(Icons.Filled.Info, contentDescription = "MDM help")
                        }
                    },
                )
            }
        }

        val rowNode = composeRule.onNode(hasText("Load MDM") and checkboxRole and isToggleable())
        composeRule.onAllNodes(hasText("Load MDM") and isToggleable()).assertCountEquals(1)
        rowNode.assertIsOff().performClick()
        assertTrue(checked)
        rowNode.assertIsOn()

        composeRule.onNodeWithContentDescription("MDM help").performClick()
        assertEquals(1, helpClicks)
        // Clicking the trailing button must not merge into or toggle the checkbox node.
        assertEquals(
            0,
            composeRule.onAllNodes(
                hasContentDescription("MDM help") and hasAnyAncestor(isToggleable())
            ).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun accessibleRadioRow_switchesSelectionWithRadioRole() {
        var selected by mutableStateOf("TCP")

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = true) {
                Row {
                    AccessibleRadioRow(
                        selected = selected == "TCP",
                        onSelect = { selected = "TCP" },
                        label = "TCP",
                    )
                    AccessibleRadioRow(
                        selected = selected == "UDP",
                        onSelect = { selected = "UDP" },
                        label = "UDP",
                    )
                }
            }
        }

        val tcpNode = composeRule.onNode(hasText("TCP") and radioRole)
        val udpNode = composeRule.onNode(hasText("UDP") and radioRole)
        tcpNode.assertIsSelected()
        udpNode.assertIsNotSelected().performClick()
        tcpNode.assertIsNotSelected()
        udpNode.assertIsSelected()
        assertEquals("UDP", selected)
    }

    @Test
    fun settingsScreen_allMigratedControlsExposeSingleToggleableNode() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                SettingsScreen()
            }
        }

        // 3-way DNS resolution segmented control exposes single radio buttons for Auto / IPv4 / IPv6
        val familyTags = listOf(
            SettingsTestTags.DNS_FAMILY_AUTO,
            SettingsTestTags.DNS_FAMILY_IPV4,
            SettingsTestTags.DNS_FAMILY_IPV6,
        )
        familyTags.forEach { tag ->
            composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }

        val switchLabels = listOf(
            R.string.settings_dns_enable_label,
            R.string.settings_proxy_enable_label,
            R.string.settings_proxy_logging_label,
            R.string.settings_logging_enable_label,
            R.string.settings_logging_verbose_label,
            R.string.settings_logging_include_logcat_label,
            R.string.settings_bulk_keep_screen_on_label,
        )
        switchLabels.forEach { resId ->
            val label = context.getString(resId)
            val node = composeRule.onNode(hasText(label) and switchRole and isToggleable())
            node.performScrollTo().assertIsDisplayed()
            composeRule.onAllNodes(hasText(label) and isToggleable()).assertCountEquals(1)
        }
    }

    @Test
    fun portScannerScreen_protocolRadiosExposeSingleRadioNode() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                PortScannerScreen()
            }
        }

        val tcpLabel = context.getString(R.string.port_scanner_label_protocol_tcp)
        val udpLabel = context.getString(R.string.port_scanner_label_protocol_udp)

        val tcpNode = composeRule.onNode(hasText(tcpLabel) and radioRole)
        val udpNode = composeRule.onNode(hasText(udpLabel) and radioRole)
        composeRule.onAllNodes(hasText(tcpLabel) and radioRole).assertCountEquals(1)
        composeRule.onAllNodes(hasText(udpLabel) and radioRole).assertCountEquals(1)
        tcpNode.assertIsSelected()
        udpNode.performClick()
        tcpNode.assertIsNotSelected()
        udpNode.assertIsSelected()
    }

    @Test
    fun historySections_announceLocalizedStatusWithoutRawEmoji() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = true) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    PingHistorySection(
                        entries = listOf(
                            PingHistoryEntry("2026/12/30 10:00:00", "a.example", PingStatus.ALL_SUCCESS),
                            PingHistoryEntry("2026/12/30 10:01:00", "b.example", PingStatus.PARTIAL),
                            PingHistoryEntry("2026/12/30 10:02:00", "c.example", PingStatus.ALL_FAILED),
                        ),
                        isEntryMatchedByPreset = { false },
                        onEntryClick = {},
                        onSavePresetClick = {},
                        onClearHistory = {},
                    )
                    TracerouteHistorySection(
                        entries = listOf(
                            TracerouteHistoryEntry("2026/12/30 10:00:00", "d.example", TracerouteStatus.ALL_SUCCESS),
                            TracerouteHistoryEntry("2026/12/30 10:01:00", "e.example", TracerouteStatus.PARTIAL),
                            TracerouteHistoryEntry("2026/12/30 10:02:00", "f.example", TracerouteStatus.ALL_FAILED),
                        ),
                        isEntryMatchedByPreset = { false },
                        onEntryClick = {},
                        onSavePresetClick = {},
                        onClearHistory = {},
                    )
                    DigHistorySection(
                        entries = listOf(
                            DigHistoryEntry("2026/12/30 10:00:00", "", "g.example", DigStatus.SUCCESS),
                            DigHistoryEntry("2026/12/30 10:01:00", "", "h.example", DigStatus.FAILED),
                        ),
                        isEntryMatchedByPreset = { false },
                        onEntryClick = {},
                        onSavePresetClick = {},
                        onClearHistory = {},
                    )
                    HttpsCertHistorySection(
                        entries = listOf(
                            HttpsCertHistoryEntry("2026/12/30 10:00:00", "i.example", 443, CertHistoryStatus.VALID, "valid"),
                            HttpsCertHistoryEntry("2026/12/30 10:01:00", "j.example", 443, CertHistoryStatus.EXPIRING_SOON, "soon"),
                            HttpsCertHistoryEntry("2026/12/30 10:02:00", "k.example", 443, CertHistoryStatus.EXPIRED, "expired"),
                            HttpsCertHistoryEntry("2026/12/30 10:03:00", "l.example", 443, CertHistoryStatus.UNTRUSTED, "untrusted"),
                            HttpsCertHistoryEntry("2026/12/30 10:04:00", "m.example", 443, CertHistoryStatus.ERROR, "error"),
                        ),
                        isEntryMatchedByPreset = { false },
                        onEntryClick = {},
                        onSavePresetClick = {},
                        onClearHistory = {},
                    )
                }
            }
        }

        val expectedDescriptions = listOf(
            R.string.ping_status_all_success,
            R.string.ping_status_partial,
            R.string.ping_status_all_failed,
            R.string.traceroute_status_all_success,
            R.string.traceroute_status_partial,
            R.string.traceroute_status_all_failed,
            R.string.dig_status_resolved,
            R.string.dig_status_failed,
            R.string.cert_status_valid,
            R.string.cert_status_expiring_soon,
            R.string.cert_status_expired,
            R.string.cert_status_untrusted,
            R.string.cert_status_error,
        )
        expectedDescriptions.forEach { resId ->
            val cd = context.getString(resId)
            assertTrue(
                "Expected status icon contentDescription '$cd'",
                composeRule.onAllNodesWithContentDescription(cd).fetchSemanticsNodes().isNotEmpty(),
            )
        }

        val forbiddenEmoji = listOf("✅", "❌", "\uD83E\uDD37", "🟢", "🟡", "🔴", "⚠️")
        forbiddenEmoji.forEach { glyph ->
            composeRule.onAllNodes(hasText(glyph, substring = true)).assertCountEquals(0)
        }
    }

    @Test
    fun toolsHomeScreen_hasNoDuplicateNavigateDescription() {
        composeRule.setContent {
            NtpDigPingMoreTheme {
                io.github.mobilutils.ntp_dig_ping_more.navigation.ToolsHomeScreen(
                    onOpenTool = { _, _, _ -> },
                )
            }
        }

        composeRule.onAllNodesWithContentDescription("Navigate").assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription("Naviguer").assertCountEquals(0)
    }

    @Test
    fun portScannerScreen_actionIconDoesNotDuplicateButtonLabel() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                PortScannerScreen()
            }
        }

        val scanLabel = context.getString(R.string.port_scanner_btn_scan)
        val stopLabel = context.getString(R.string.common_btn_stop)
        composeRule.onAllNodesWithContentDescription(scanLabel).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription("Scan").assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(stopLabel).assertCountEquals(0)
    }

    @Test
    fun portScannerHistorySection_announcesPluralOpenPortsCount() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                PortScannerHistorySection(
                    entries = listOf(
                        PortScannerHistoryEntry("2026/12/30 10:00:00", "a.example", "80", PortScannerProtocol.TCP, 0),
                        PortScannerHistoryEntry("2026/12/30 10:01:00", "b.example", "22", PortScannerProtocol.TCP, 1),
                        PortScannerHistoryEntry("2026/12/30 10:02:00", "c.example", "80,443", PortScannerProtocol.TCP, 2),
                    ),
                    isEntryMatchedByPreset = { false },
                    onEntryClick = {},
                    onSavePresetClick = {},
                    onClearHistory = {},
                )
            }
        }

        listOf(0, 1, 2).forEach { count ->
            val expectedCd = context.resources.getQuantityString(
                R.plurals.port_scanner_history_open_ports_cd,
                count,
                count,
            )
            composeRule.onNodeWithContentDescription(expectedCd)
                .assertIsDisplayed()
        }
    }

    @Test
    fun digScreen_recordTypesHelpButtonMeetsMinimumTouchTarget() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                DigScreen()
            }
        }

        composeRule.onNodeWithContentDescription(context.getString(R.string.dig_cd_record_types_help))
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }
}
