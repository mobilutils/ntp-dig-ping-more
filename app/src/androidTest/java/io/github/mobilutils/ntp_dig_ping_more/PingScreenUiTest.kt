package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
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
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.components.LocalNavEntryKey
import io.github.mobilutils.ntp_dig_ping_more.ui.components.LocalTopBarActionsRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolScreenTemplateTestTags
import io.github.mobilutils.ntp_dig_ping_more.ui.components.rememberTopBarActionsRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class PingScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeProcess(
        private val input: InputStream,
        private val onDestroy: (() -> Unit)? = null,
    ) : Process() {
        private val alive = AtomicBoolean(true)
        private val finished = CountDownLatch(1)
        private val out = ByteArrayOutputStream()
        private val err = ByteArrayInputStream(ByteArray(0))

        override fun getOutputStream(): OutputStream = out
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = err
        override fun waitFor(): Int {
            if (alive.get()) runCatching { finished.await(5, TimeUnit.SECONDS) }
            return 0
        }
        override fun exitValue(): Int {
            if (alive.get()) throw IllegalThreadStateException("still running")
            return 0
        }
        override fun isAlive(): Boolean = alive.get()
        override fun destroy() = terminate()
        override fun destroyForcibly(): Process {
            terminate()
            return this
        }
        private fun terminate() {
            if (alive.compareAndSet(true, false)) {
                onDestroy?.invoke()
                runCatching { input.close() }
                finished.countDown()
            }
        }
    }

    private fun buildTestViewModel(
        pingRepository: PingRepository = PingRepository(),
        hostResolver: HostResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                InetAddress.getByAddress(host, byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34))
            override fun hasDeviceIpv6Address(): Boolean = false
        },
        initialHistory: List<PingHistoryEntry> = emptyList(),
    ): PingViewModel {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("ping_ui_${System.nanoTime()}")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val presetRepo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
        val historyStore = PingHistoryStore(context)
        runBlocking { historyStore.save(initialHistory) }
        return PingViewModel(
            historyStore = historyStore,
            settingsRepository = SettingsRepository(context),
            hostResolver = hostResolver,
            presetRepository = presetRepo,
            pingRepository = pingRepository,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun setPingContent(
        vm: PingViewModel,
        onNavigateToTool: ((ToolId, String, Boolean) -> Unit)? = null,
        onOpenActivity: (() -> Unit)? = null,
        onOpenNetworkSettings: (() -> Unit)? = null,
    ) {
        composeRule.setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            val registry = rememberTopBarActionsRegistry()
            val entryKey = "ping_test_entry"
            val activeActions = registry[entryKey]
            NtpDigPingMoreTheme {
                CompositionLocalProvider(
                    LocalAppSnackbarHostState provides snackbarHostState,
                    LocalTopBarActionsRegistry provides registry,
                    LocalNavEntryKey provides entryKey,
                ) {
                    Scaffold(
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        topBar = {
                            TopAppBar(
                                title = { Text("Ping") },
                                actions = {
                                    activeActions?.onHistoryClick?.let { onHistory ->
                                        IconButton(
                                            onClick = onHistory,
                                            modifier = Modifier.testTag(NavShellTestTags.TOP_BAR_HISTORY_BUTTON),
                                        ) {
                                            Icon(Icons.Filled.History, contentDescription = "History")
                                        }
                                    }
                                },
                            )
                        },
                    ) { innerPadding ->
                        Box(modifier = Modifier.padding(innerPadding)) {
                            PingScreen(
                                vm = vm,
                                onNavigateToTool = onNavigateToTool,
                                onOpenActivity = onOpenActivity,
                                onOpenNetworkSettings = onOpenNetworkSettings,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun liveVerdictCardUpdatesWhileStreaming_andStickyStopTerminatesPing() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pipeOut = PipedOutputStream()
        val pipeIn = PipedInputStream(pipeOut)
        val started = CountDownLatch(1)

        val repo = PingRepository(
            processStarter = {
                FakeProcess(
                    input = pipeIn,
                    onDestroy = { runCatching { pipeOut.close() } },
                ).also { started.countDown() }
            },
        )
        val vm = buildTestViewModel(pingRepository = repo)
        setPingContent(vm)

        // Idle placeholder is shown before any run
        composeRule.onNodeWithTag(PingScreenTestTags.IDLE_PLACEHOLDER).assertIsDisplayed()

        vm.onHostChange("example.com")
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
        assertTrue("Ping subprocess should start", started.await(3, TimeUnit.SECONDS))

        pipeOut.write("PING example.com (93.184.216.34) 56(84) bytes of data.\n".toByteArray())
        pipeOut.write("64 bytes from 93.184.216.34: icmp_seq=1 ttl=56 time=12.5 ms\n".toByteArray())
        pipeOut.flush()

        composeRule.waitUntil(3_000L) { vm.uiState.value.stats.received == 1 }
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.VERDICT_CARD).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(
                R.string.ping_verdict_live_suffix,
                context.getString(R.string.ping_verdict_reachable),
            ),
        ).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.common_btn_stop)).assertIsDisplayed()

        // Tap sticky Stop button to terminate run
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
        composeRule.waitUntil(3_000L) { !vm.uiState.value.isRunning }
        assertFalse(vm.uiState.value.isRunning)
        composeRule.onNodeWithText(context.getString(R.string.ping_verdict_reachable)).assertIsDisplayed()
    }

    @Test
    fun summaryRawToggle_resetsOnNewRun_andNextStepsOmitPingResolvedIp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val output = listOf(
            "PING example.com (93.184.216.34) 56(84) bytes of data.",
            "64 bytes from 93.184.216.34: icmp_seq=1 ttl=56 time=14.0 ms",
        ).joinToString("\n", postfix = "\n")

        val repo = PingRepository(
            processStarter = {
                FakeProcess(ByteArrayInputStream(output.toByteArray(Charsets.UTF_8))).also {
                    it.destroyForcibly()
                }
            },
        )
        val navigated = mutableListOf<Triple<ToolId, String, Boolean>>()
        val vm = buildTestViewModel(pingRepository = repo)
        setPingContent(
            vm = vm,
            onNavigateToTool = { tool, target, autoRun -> navigated += Triple(tool, target, autoRun) },
        )

        vm.onHostChange("example.com")
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
        composeRule.waitUntil(3_000L) { !vm.uiState.value.isRunning && vm.uiState.value.outputLines.isNotEmpty() }

        // Default view is Summary
        composeRule.onNodeWithTag(PingScreenTestTags.SUMMARY_DETAIL_CARD).assertIsDisplayed()

        // Switch to Raw output
        composeRule.onNodeWithTag(PingScreenTestTags.VIEW_TOGGLE_RAW).performClick()
        composeRule.onNodeWithTag(PingScreenTestTags.RAW_OUTPUT_CARD).assertIsDisplayed()

        // Fresh run resets view toggle back to Summary
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
        composeRule.waitUntil(3_000L) { vm.uiState.value.lastRunId >= 2 && !vm.uiState.value.isRunning }
        composeRule.onNodeWithTag(PingScreenTestTags.SUMMARY_DETAIL_CARD).assertIsDisplayed()

        // Scroll to NextStepChipsRow and confirm NO "Ping resolved IP" chip exists
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasTestTag(ToolScreenTemplateTestTags.NEXT_STEP_CHIPS_ROW))
        composeRule.onNodeWithText("Ping 93.184.216.34").assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.ping_next_traceroute)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.ping_next_dig)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.ping_next_curl, "example.com")).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.ping_next_https_cert)).assertIsDisplayed()

        composeRule.onNodeWithText(context.getString(R.string.ping_next_traceroute)).performClick()
        assertEquals(listOf(Triple(ToolId.TRACEROUTE, "example.com", true)), navigated)
    }

    @Test
    fun historyBottomSheetOpensFromTopBar_andDnsFailureOffersDigFix() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val navigated = mutableListOf<Triple<ToolId, String, Boolean>>()
        var openedActivity = false

        val failingRepo = PingRepository(
            processStarter = {
                FakeProcess(
                    ByteArrayInputStream(
                        "ping: nohost.invalid: Temporary failure in name resolution\n".toByteArray(Charsets.UTF_8),
                    ),
                ).also { it.destroyForcibly() }
            },
        )
        val seedHistory = listOf(
            PingHistoryEntry(
                timestamp = "2027/01/02 12:00:00",
                host = "8.8.8.8",
                status = PingStatus.ALL_SUCCESS,
            ),
        )
        val vm = buildTestViewModel(
            pingRepository = failingRepo,
            initialHistory = seedHistory,
        )
        setPingContent(
            vm = vm,
            onNavigateToTool = { tool, target, autoRun -> navigated += Triple(tool, target, autoRun) },
            onOpenActivity = { openedActivity = true },
        )

        // Open history bottom sheet via hoisted TopAppBar icon
        composeRule.onNodeWithTag(NavShellTestTags.TOP_BAR_HISTORY_BUTTON).performClick()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.HISTORY_SHEET).assertIsDisplayed()
        composeRule.onNodeWithText("8.8.8.8").assertIsDisplayed()

        // Footer button navigates to Activity
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.HISTORY_SEE_ALL_BUTTON).performClick()
        assertTrue(openedActivity)

        // Trigger DNS failure and verify 1-tap "Check DNS records in DIG" fix button
        vm.onHostChange("nohost.invalid")
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
        composeRule.waitUntil(3_000L) { !vm.uiState.value.isRunning && vm.uiState.value.errorKind == PingErrorKind.DNS_FAILURE }

        composeRule.onNodeWithText(context.getString(R.string.ping_verdict_dns_failure)).assertIsDisplayed()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.VERDICT_FIX_BUTTON).performClick()
        assertEquals(listOf(Triple(ToolId.DIG, "nohost.invalid", true)), navigated)
    }
}
