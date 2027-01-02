package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.components.LocalNavEntryKey
import io.github.mobilutils.ntp_dig_ping_more.ui.components.LocalTopBarActionsRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolScreenTemplateTestTags
import io.github.mobilutils.ntp_dig_ping_more.ui.components.rememberTopBarActionsRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.runBlocking
import org.apache.commons.net.ntp.TimeStamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

class NtpScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    /** Minimal RFC 5905 loopback UDP responder for end-to-end NTP UI tests without mocking final classes. */
    private class LoopbackNtpServer(
        private val respond: Boolean = true,
        private val offsetMs: Long = -106L,
        private val stratum: Int = 2,
        private val leap: Int = 0,
    ) : Closeable {
        private val socket = DatagramSocket(0, InetAddress.getLoopbackAddress())
        private val running = AtomicBoolean(true)
        val port: Int get() = socket.localPort

        private val thread = Thread {
            val buf = ByteArray(48)
            while (running.get()) {
                val req = DatagramPacket(buf, buf.size)
                val received = runCatching { socket.receive(req); true }.getOrDefault(false)
                if (!received || !respond) continue

                val resp = ByteArray(48)
                resp[0] = ((leap shl 6) or (4 shl 3) or 4).toByte() // LI | VN=4 | Mode=4 (Server)
                resp[1] = stratum.toByte()
                resp[2] = 6.toByte() // poll 2^6 = 64 s
                resp[3] = (-20).toByte() // precision 2^-20
                // Echo reference ID "TEST"
                resp[12] = 'T'.code.toByte()
                resp[13] = 'E'.code.toByte()
                resp[14] = 'S'.code.toByte()
                resp[15] = 'T'.code.toByte()
                // Copy client transmit timestamp (40..47) into originate timestamp (24..31)
                System.arraycopy(buf, 40, resp, 24, 8)
                val serverNtp = TimeStamp(Date(System.currentTimeMillis() + offsetMs)).ntpValue()
                ByteBuffer.wrap(resp, 32, 8).putLong(serverNtp) // Receive timestamp (T2)
                ByteBuffer.wrap(resp, 40, 8).putLong(serverNtp) // Transmit timestamp (T3)

                runCatching {
                    socket.send(DatagramPacket(resp, resp.size, req.address, req.port))
                }
            }
        }.apply { isDaemon = true; start() }

        override fun close() {
            running.set(false)
            runCatching { socket.close() }
            runCatching { thread.join(500) }
        }
    }

    private fun buildTestViewModel(
        initialHistory: List<NtpHistoryEntry> = emptyList(),
        initialServer: String = "127.0.0.1",
        initialPort: String = "123",
        timeoutSeconds: Int = 1,
    ): SimpleNtpViewModel {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("ntp_ui_${System.nanoTime()}")
        val presetDs = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val settingsDs = PreferenceDataStoreFactory.create { dir.resolve("settings.preferences_pb") }
        runBlocking {
            settingsDs.edit { prefs -> prefs[SettingsKeys.TIMEOUT_SECONDS] = timeoutSeconds }
        }
        val presetRepo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(presetDs))
        val historyStore = NtpHistoryStore(context)
        runBlocking { historyStore.save(initialHistory) }
        val loopbackResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                InetAddress.getLoopbackAddress()
            override fun hasDeviceIpv6Address(): Boolean = false
        }
        return SimpleNtpViewModel(
            repository = NtpRepository(hostResolver = loopbackResolver),
            historyStore = historyStore,
            settingsRepository = SettingsRepository(settingsDs),
            presetRepository = presetRepo,
        ).also {
            it.onServerAddressChange(initialServer)
            it.onPortChange(initialPort)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun mountNtpScreen(
        vm: SimpleNtpViewModel,
        onNavigateToTool: ((ToolId, String, Boolean) -> Unit)? = null,
        onOpenActivity: (() -> Unit)? = null,
    ) {
        composeRule.setContent {
            NtpDigPingMoreTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                val registry = rememberTopBarActionsRegistry()
                val entryKey = "ntp_test_entry"
                val actions = registry[entryKey]
                CompositionLocalProvider(
                    LocalAppSnackbarHostState provides snackbarHostState,
                    LocalTopBarActionsRegistry provides registry,
                    LocalNavEntryKey provides entryKey,
                ) {
                    Scaffold(
                        topBar = {
                            TopAppBar(
                                title = { Text("NTP Check") },
                                actions = {
                                    actions?.onHistoryClick?.let { onHistory ->
                                        IconButton(
                                            onClick = onHistory,
                                            modifier = Modifier.testTag(NavShellTestTags.TOP_BAR_HISTORY_BUTTON),
                                        ) {
                                            Icon(Icons.Filled.History, contentDescription = "History")
                                        }
                                    }
                                    actions?.onSavePresetClick?.let { onStar ->
                                        IconButton(
                                            onClick = onStar,
                                            modifier = Modifier.testTag(NavShellTestTags.TOP_BAR_PRESET_STAR_BUTTON),
                                        ) {
                                            Icon(
                                                if (actions.isSavedAsPreset) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                                contentDescription = "Save preset",
                                            )
                                        }
                                    }
                                },
                            )
                        },
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                    ) { innerPadding ->
                        Box(modifier = Modifier.padding(innerPadding)) {
                            NtpCheckScreen(
                                viewModel = vm,
                                onNavigateToTool = onNavigateToTool,
                                onOpenActivity = onOpenActivity,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun targetPortChipOpensSheetAndUpdatesPortAndPreview() {
        val vm = buildTestViewModel()
        mountNtpScreen(vm)

        composeRule.onNodeWithTag(NtpScreenTestTags.PORT_CHIP).assertIsDisplayed().performClick()
        composeRule.onNodeWithTag(NtpScreenTestTags.PORT_SHEET).assertIsDisplayed()
        composeRule.onNodeWithTag(NtpScreenTestTags.PORT_SHEET_INPUT).performTextReplacement("1230")
        composeRule.onNodeWithTag(NtpScreenTestTags.PORT_SHEET_APPLY).assertIsEnabled().performClick()

        composeRule.waitForIdle()
        assertEquals("1230", vm.uiState.value.port)
        composeRule.onNodeWithText(":1230").assertIsDisplayed()
    }

    @Test
    fun successShowsPlainLanguageOffsetAndSwitchesPacketExchangeRawTabs() {
        LoopbackNtpServer(respond = true, offsetMs = -106L).use { server ->
            val vm = buildTestViewModel(initialPort = server.port.toString())
            mountNtpScreen(vm)

            composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) { vm.uiState.value.result is NtpResult.Success }

            composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
                .performScrollToNode(hasTestTag(NtpScreenTestTags.OFFSET_SENTENCE))
            composeRule.onNodeWithTag(NtpScreenTestTags.OFFSET_SENTENCE).assertIsDisplayed()

            // Default tab is Packet
            composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
                .performScrollToNode(hasTestTag(NtpScreenTestTags.PACKET_CARD))
            composeRule.onNodeWithTag(NtpScreenTestTags.PACKET_CARD).assertIsDisplayed()

            // Switch to Exchange
            composeRule.onNodeWithTag(NtpScreenTestTags.TAB_EXCHANGE).performClick()
            composeRule.onNodeWithTag(NtpScreenTestTags.EXCHANGE_CARD).assertIsDisplayed()

            // Switch to Raw
            composeRule.onNodeWithTag(NtpScreenTestTags.TAB_RAW).performClick()
            composeRule.onNodeWithTag(NtpScreenTestTags.RAW_CARD).assertIsDisplayed()
        }
    }

    @Test
    fun kerberosDriftShowsRedAlertBanner() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LoopbackNtpServer(respond = true, offsetMs = 312_000L).use { server ->
            val vm = buildTestViewModel(initialPort = server.port.toString())
            mountNtpScreen(vm)

            composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) { vm.uiState.value.result is NtpResult.Success }

            composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
                .performScrollToNode(hasTestTag(NtpScreenTestTags.KERBEROS_BANNER))
            composeRule.onNodeWithTag(NtpScreenTestTags.KERBEROS_BANNER).assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(R.string.ntp_pill_kerberos_alert)).assertIsDisplayed()
        }
    }

    @Test
    fun timeoutOffersResetPortOrGoogleTimeSyncFixAction() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LoopbackNtpServer(respond = false).use { server ->
            val vm = buildTestViewModel(initialPort = server.port.toString())
            mountNtpScreen(vm)

            composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
            composeRule.waitUntil(timeoutMillis = 8_000) { vm.uiState.value.result is NtpResult.Timeout }

            composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
                .performScrollToNode(hasTestTag(ToolScreenTemplateTestTags.VERDICT_FIX_BUTTON))
            composeRule.onNodeWithTag(ToolScreenTemplateTestTags.VERDICT_FIX_BUTTON).assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(R.string.ntp_fix_reset_port)).assertIsDisplayed()
        }
    }

    @Test
    fun historyButtonOpensBottomSheetWithEntriesAndSeeAllAction() {
        var openedActivity = false
        val vm = buildTestViewModel(
            initialHistory = listOf(
                NtpHistoryEntry("2026/12/30 06:40:12", "pool.ntp.org", 123, success = true),
            ),
        )
        mountNtpScreen(vm = vm, onOpenActivity = { openedActivity = true })

        composeRule.onNodeWithTag(NavShellTestTags.TOP_BAR_HISTORY_BUTTON).performClick()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.HISTORY_SHEET).assertIsDisplayed()
        composeRule.onNodeWithText("ntp://pool.ntp.org:123").assertIsDisplayed()

        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.HISTORY_SEE_ALL_BUTTON).performClick()
        assertTrue(openedActivity)
    }
}
