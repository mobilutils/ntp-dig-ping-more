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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.xbill.DNS.ARecord
import org.xbill.DNS.CNAMERecord
import org.xbill.DNS.DClass
import org.xbill.DNS.HINFORecord
import org.xbill.DNS.MXRecord
import org.xbill.DNS.Message
import org.xbill.DNS.Name
import org.xbill.DNS.Rcode
import org.xbill.DNS.Resolver
import org.xbill.DNS.ResolverListener
import org.xbill.DNS.Section
import org.xbill.DNS.Type
import java.net.InetAddress
import java.time.Duration

class DigScreenRedesignUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeResolver(
        private val responder: (Message) -> Message,
    ) : Resolver {
        override fun setPort(port: Int) = Unit
        override fun setTCP(flag: Boolean) = Unit
        override fun setIgnoreTruncation(flag: Boolean) = Unit
        override fun setEDNS(level: Int) = Unit
        override fun setEDNS(level: Int, payloadSize: Int, flags: Int, options: List<org.xbill.DNS.EDNSOption>?) = Unit
        override fun setTSIGKey(key: org.xbill.DNS.TSIG?) = Unit
        override fun setTimeout(timeout: Duration?) = Unit
        override fun send(query: Message): Message = responder(query)
        override fun sendAsync(query: Message, listener: ResolverListener): Any =
            throw UnsupportedOperationException()
    }

    private fun buildTestViewModel(
        resolverFactory: (String) -> Resolver,
    ): DigViewModel {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("dig_redesign_${System.nanoTime()}")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val presetRepo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
        val historyStore = DigHistoryStore(context)
        runBlocking { historyStore.save(emptyList()) }
        return DigViewModel(
            repository = DigRepository(resolverFactory = resolverFactory),
            historyStore = historyStore,
            settingsRepository = SettingsRepository(context),
            presetRepository = presetRepo,
        )
    }

    private var lastSnackbarHostState: SnackbarHostState? = null

    @OptIn(ExperimentalMaterial3Api::class)
    private fun setDigContent(
        vm: DigViewModel,
        onNavigateToTool: ((ToolId, String, Boolean) -> Unit)? = null,
        onOpenActivity: (() -> Unit)? = null,
        onOpenDnsSettings: (() -> Unit)? = null,
    ) {
        composeRule.setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            lastSnackbarHostState = snackbarHostState
            val registry = rememberTopBarActionsRegistry()
            val entryKey = "dig_test_entry"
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
                                title = { Text("DIG") },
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
                            DigScreen(
                                viewModel = vm,
                                onNavigateToTool = onNavigateToTool,
                                onOpenActivity = onOpenActivity,
                                onOpenDnsSettings = onOpenDnsSettings,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun domainFirstLayout_serverSheetOverrideAndReset_andManageLink() {
        var openedDnsSettings = false
        val vm = buildTestViewModel {
            FakeResolver { query ->
                Message(query.header.id).apply {
                    header.rcode = Rcode.NOERROR
                    addRecord(query.question, Section.QUESTION)
                }
            }
        }
        setDigContent(vm = vm, onOpenDnsSettings = { openedDnsSettings = true })

        // Domain field is positioned above the @server chip
        val domainBounds = composeRule.onNodeWithTag(DigScreenTestTags.DOMAIN_INPUT).getUnclippedBoundsInRoot()
        val serverBounds = composeRule.onNodeWithTag(DigScreenTestTags.SERVER_CHIP).getUnclippedBoundsInRoot()
        assertTrue("Domain field should render above server chip", domainBounds.top < serverBounds.top)

        // Server chip meets 48dp minimum touch target
        composeRule.onNodeWithTag(DigScreenTestTags.SERVER_CHIP)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(DigScreenTestTags.SERVER_SHEET).assertIsDisplayed()

        // Pick Quad9 quick override
        composeRule.onNodeWithTag(DigScreenTestTags.serverQuickPickTag("9.9.9.9")).performClick()
        composeRule.waitForIdle()
        assertEquals("9.9.9.9", vm.uiState.value.dnsServer)
        assertEquals(DigServerSource.OVERRIDE, vm.uiState.value.serverSource)

        // Re-open sheet and reset to App Settings DNS
        composeRule.onNodeWithTag(DigScreenTestTags.SERVER_CHIP).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(DigScreenTestTags.SERVER_OPTION_APP_SETTINGS).performClick()
        composeRule.waitForIdle()
        assertEquals("", vm.uiState.value.dnsServer)

        // Re-open sheet and tap Manage DNS in Settings link
        composeRule.onNodeWithTag(DigScreenTestTags.SERVER_CHIP).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(DigScreenTestTags.SERVER_MANAGE_LINK).performClick()
        composeRule.waitForIdle()
        assertTrue(openedDnsSettings)
    }

    @Test
    fun groupedRecords_cnameChain_summaryRawToggleResetsOnNewRun_andNextStepCallbacks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val navigatedSteps = mutableListOf<Triple<ToolId, String, Boolean>>()

        val vm = buildTestViewModel {
            FakeResolver { query ->
                val qName = query.question.name
                val qType = query.question.type
                Message(query.header.id).apply {
                    header.rcode = Rcode.NOERROR
                    addRecord(query.question, Section.QUESTION)
                    if (qType == Type.A) {
                        addRecord(
                            CNAMERecord(qName, DClass.IN, 300, Name.fromString("example.com.")),
                            Section.ANSWER,
                        )
                        addRecord(
                            ARecord(
                                Name.fromString("example.com."),
                                DClass.IN,
                                60,
                                InetAddress.getByName("93.184.216.34"),
                            ),
                            Section.ANSWER,
                        )
                    } else if (qType == Type.MX) {
                        addRecord(
                            MXRecord(qName, DClass.IN, 300, 10, Name.fromString("mail.example.com.")),
                            Section.ANSWER,
                        )
                    }
                }
            }
        }
        setDigContent(
            vm = vm,
            onNavigateToTool = { tool, target, autoRun ->
                navigatedSteps.add(Triple(tool, target, autoRun))
            },
        )

        val checkboxRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        composeRule.onNode(checkboxRole and hasText("MX")).performClick()
        composeRule.onNodeWithTag(DigScreenTestTags.DOMAIN_INPUT)
            .performTextReplacement("www.example.com")
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { vm.uiState.value.result is DigResult.Success }
        composeRule.waitForIdle()

        // Summary mode shows CNAME answer chain, grouped A & MX cards, and 48dp per-row copy
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasTestTag(DigScreenTestTags.CNAME_CHAIN_CARD))
        composeRule.onNodeWithTag(DigScreenTestTags.CNAME_CHAIN_CARD).assertIsDisplayed()

        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasTestTag(DigScreenTestTags.recordGroupCardTag("A")))
        composeRule.onNodeWithTag(DigScreenTestTags.recordGroupCardTag("A")).assertIsDisplayed()
        composeRule.onNodeWithTag(DigScreenTestTags.recordCopyButtonTag("93.184.216.34"))
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.runOnIdle { lastSnackbarHostState?.currentSnackbarData?.dismiss() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasTestTag(DigScreenTestTags.recordGroupCardTag("MX")))
        composeRule.onNodeWithTag(DigScreenTestTags.recordGroupCardTag("MX")).assertIsDisplayed()
        composeRule.onNodeWithText("mail.example.com").assertIsDisplayed()

        // Switch to Raw dig output -> verbatim sections displayed
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasTestTag(DigScreenTestTags.VIEW_TOGGLE_RAW))
        composeRule.onNodeWithTag(DigScreenTestTags.VIEW_TOGGLE_RAW).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasTestTag(DigScreenTestTags.RAW_OUTPUT_BLOCK))
        composeRule.onNodeWithTag(DigScreenTestTags.RAW_OUTPUT_BLOCK).assertIsDisplayed()
        composeRule.onNode(hasText(";; ANSWER SECTION:", substring = true)).assertIsDisplayed()
        composeRule.onNode(hasText(";; Query time:", substring = true)).assertIsDisplayed()

        // NextStepChipsRow passes resolved IP to Ping with autoRun = true
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasTestTag(ToolScreenTemplateTestTags.NEXT_STEP_CHIPS_ROW))
        composeRule.onNodeWithText(context.getString(R.string.dig_next_ping_ip, "93.184.216.34"))
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(Triple(ToolId.PING, "93.184.216.34", true)), navigatedSteps)

        // Running again resets segmented view toggle back to Summary
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            !vm.uiState.value.isLoading && vm.uiState.value.lastRunId >= 2
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasTestTag(DigScreenTestTags.VIEW_TOGGLE_SUMMARY))
        composeRule.onNodeWithTag(DigScreenTestTags.VIEW_TOGGLE_SUMMARY).assertIsSelected()
    }

    @Test
    fun anyMinimalAnswerShowsInlineRfc8482Notice_andHistorySheetOpensFromTopBar() {
        var openedActivity = false
        val vm = buildTestViewModel {
            FakeResolver { query ->
                Message(query.header.id).apply {
                    header.rcode = Rcode.NOERROR
                    addRecord(query.question, Section.QUESTION)
                    if (query.question.type == Type.ANY) {
                        addRecord(
                            HINFORecord(query.question.name, DClass.IN, 3600, "RFC8482", ""),
                            Section.ANSWER,
                        )
                    }
                }
            }
        }
        setDigContent(vm = vm, onOpenActivity = { openedActivity = true })

        val checkboxRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        composeRule.onNode(checkboxRole and hasText("ANY")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(DigScreenTestTags.ANY_INLINE_WARNING).assertIsDisplayed()
        composeRule.runOnIdle { lastSnackbarHostState?.currentSnackbarData?.dismiss() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(DigScreenTestTags.DOMAIN_INPUT).performTextReplacement("example.com")
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { vm.uiState.value.result is DigResult.Success }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasTestTag(DigScreenTestTags.ANY_MINIMAL_RESULT_NOTICE))
        composeRule.onNodeWithTag(DigScreenTestTags.ANY_MINIMAL_RESULT_NOTICE).assertIsDisplayed()

        // Open History bottom sheet from TopAppBar button and tap See all in Activity
        composeRule.onNodeWithTag(NavShellTestTags.TOP_BAR_HISTORY_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.HISTORY_SHEET).assertIsDisplayed()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.HISTORY_SEE_ALL_BUTTON).performClick()
        composeRule.waitForIdle()
        assertTrue(openedActivity)
    }
}
