package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.presets.CompiledBulkLaunch
import io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.ByteArrayInputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [BulkActionsViewModel] using MockK.
 * Tests state management and input handlers without Android API dependencies.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BulkActionsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModel: BulkActionsViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        mockkObject(BulkConfigParser)
        val mockContext = mockk<Context>(relaxed = true)
        every { mockContext.contentResolver.openInputStream(any()) } returns null
        viewModel = BulkActionsViewModel(
            context = mockContext,
            repository = mockk(relaxed = true),
        )
    }

    private fun clearViewModel(target: ViewModel) {
        target.viewModelScope.cancel()
        ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(target)
    }

    @After
    fun tearDown() {
        clearViewModel(viewModel)
        PendingBulkIntentLaunchStore.clear()
        PendingBulkLaunchStore.consume()
        PendingMdmBulkAutoRunStore.clear()
        unmockkObject(BulkConfigParser)
        Dispatchers.resetMain()
    }

    @Test
    fun `initialState_allDefaults`() = runTest {
        val state = viewModel.uiState.value

        assertFalse(state.configLoaded)
        assertNull(state.configFileName)
        assertNull(state.configUri)
        assertEquals(0, state.commandCount)
        assertFalse(state.isExecuting)
        assertNull(state.currentCommand)
        assertEquals(0f, state.progress)
        assertTrue(state.results.isEmpty())
        assertFalse(state.isFileWriting)
        assertNull(state.outputFileWritten)
        assertNull(state.configTimeoutMs)
        assertFalse(state.loadMdmChecked)
        assertFalse(state.hasMdmBulkActions)
    }

    @Test
    fun `onStopClicked_stopsExecution`() = runTest {
        viewModel.onStopClicked()
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isExecuting)
    }

    @Test
    fun `onClearResults_clearsResultsAndProgress`() = runTest {
        viewModel.onClearResults()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.results.isEmpty())
        assertEquals(0f, state.progress)
        assertNull(state.currentCommand)
    }

    @Test
    fun `onRunClicked_setsExecutingTrueBeforeCoroutineRuns`() = runTest {
        val initialState = viewModel.uiState.value.isExecuting
        assertFalse(initialState)

        viewModel.onRunClicked()

        // onRunClicked sets isExecuting=true synchronously before launching the coroutine
        assertTrue(viewModel.uiState.value.isExecuting)
    }

    @Test
    fun `uiState_isImmutableCopy`() = runTest {
        val initial = viewModel.uiState.value
        viewModel.onClearResults()

        // Original state object should be unchanged
        assertEquals(initial.configLoaded, viewModel.uiState.value.configLoaded)
    }

    @Test
    fun `initialState_configTimeoutMsDefaultsToNull`() = runTest {
        assertNull(viewModel.uiState.value.configTimeoutMs)
    }

    // ────────────────────────────────────────────────────────────────
    // MDM Bulk Actions tests
    // ────────────────────────────────────────────────────────────────

    @Test
    fun `setLoadMdmChecked_whenNoManagedConfigRepository_leavesConfigUnloaded`() = runTest {
        viewModel.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value.loadMdmChecked)
        assertFalse(viewModel.uiState.value.configLoaded)
        assertEquals(0, viewModel.uiState.value.commandCount)
    }

    @Test
    fun `setLoadMdmChecked_whenMdmJsonNull_leavesConfigUnloaded`() = runTest {
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = null))
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepo,
        )

        vm.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.loadMdmChecked)
        assertFalse(vm.uiState.value.configLoaded)
        assertEquals(0, vm.uiState.value.commandCount)
    }

    @Test
    fun `setLoadMdmChecked_whenMdmJsonBlank_leavesConfigUnloaded`() = runTest {
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = "   "))
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepo,
        )

        vm.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.loadMdmChecked)
        assertFalse(vm.uiState.value.configLoaded)
        assertEquals(0, vm.uiState.value.commandCount)
    }

    @Test
    fun `setLoadMdmChecked_whenMdmJsonValid_loadsConfigAndSetsCommandCount`() = runTest {
        val validJson = """{"run":{"cmd1":"ping -c 2 google.com","cmd2":"dig @1.1.1.1 example.com"}}"""
        every { BulkConfigParser.parse(validJson) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("cmd1" to "ping -c 2 google.com", "cmd2" to "dig @1.1.1.1 example.com"),
        )

        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = validJson))
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepo,
        )

        vm.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.loadMdmChecked)
        assertTrue(state.configLoaded)
        assertEquals(2, state.commandCount)
        assertEquals("Bulk Actions JSON Config", state.configFileName)
    }

    @Test
    fun `setLoadMdmChecked_whenMdmJsonMalformed_setsErrorValidationMessage`() = runTest {
        val malformedJson = "{ not valid json }"
        every { BulkConfigParser.parse(malformedJson) } throws IllegalArgumentException("Malformed JSON")

        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = malformedJson))
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepo,
        )

        vm.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.loadMdmChecked)
        assertFalse(state.configLoaded)
        assertEquals(0, state.commandCount)
        assertTrue(state.validationMessage is BulkActionsViewModel.ValidationMessage.Error)
    }

    @Test
    fun `setLoadMdmChecked_whenMdmJsonEmptyCommands_leavesConfigUnloaded`() = runTest {
        val emptyCommandsJson = """{"run":{}}"""
        every { BulkConfigParser.parse(emptyCommandsJson) } returns BulkConfig(
            outputFile = null,
            commands = emptyMap(),
        )

        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = emptyCommandsJson))
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepo,
        )

        vm.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.loadMdmChecked)
        assertFalse(state.configLoaded)
        assertEquals(0, state.commandCount)
    }

    @Test
    fun `setLoadMdmChecked_uncheck_clearsMdmConfig`() = runTest {
        val validJson = """{"run":{"cmd1":"ping -c 2 google.com"}}"""
        every { BulkConfigParser.parse(validJson) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("cmd1" to "ping -c 2 google.com"),
        )

        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = validJson))
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepo,
        )

        vm.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.configLoaded)

        vm.setLoadMdmChecked(false)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.loadMdmChecked)
        assertFalse(state.configLoaded)
        assertEquals(0, state.commandCount)
        assertNull(state.configFileName)
    }

    @Test
    fun `onRunClicked_whenMdmConfigLoaded_runsMdmBulkActionsPayload`() = runTest {
        val validJson = """{"run":{"ping_cmd":"ping -c 2 google.com"}}"""
        every { BulkConfigParser.parse(validJson) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("ping_cmd" to "ping -c 2 google.com"),
        )

        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = validJson))
        val mockRepository = mockk<BulkActionsRepository>(relaxed = true)
        coEvery {
            mockRepository.executeSingleCommand("ping_cmd", "ping -c 2 google.com", any())
        } returns BulkCommandSuccess("ping_cmd", "ping -c 2 google.com", listOf("64 bytes from ..."), 15L)

        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockRepository,
            managedConfigRepository = mockRepo,
        )

        vm.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.configLoaded)

        vm.onRunClicked()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isExecuting)
        assertEquals(1, state.results.size)
        assertEquals("ping_cmd", state.results[0].commandName)
        assertTrue(state.results[0] is BulkCommandSuccess)
        coVerify { mockRepository.executeSingleCommand("ping_cmd", "ping -c 2 google.com", any()) }
    }

    @Test
    fun `onFileSelected_resetsLoadMdmCheckedToFalse`() = runTest {
        viewModel.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.loadMdmChecked)

        viewModel.onFileSelected(mockk(relaxed = true), "custom_config.json")
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.loadMdmChecked)
    }

    @Test
    fun `mdmAutoRun_automaticallyChecksMdmAndRunsConfig`() = runTest {
        val validJson = """{"run":{"cmd_auto":"ping -c 1 127.0.0.1"}}"""
        every { BulkConfigParser.parse(validJson) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("cmd_auto" to "ping -c 1 127.0.0.1"),
        )

        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(
            ManagedConfig(bulkActionsJson = validJson, bulkActionsAutoRun = true)
        )
        val mockRepository = mockk<BulkActionsRepository>(relaxed = true)
        coEvery {
            mockRepository.executeSingleCommand("cmd_auto", any(), any())
        } returns BulkCommandSuccess("cmd_auto", "ping -c 1 127.0.0.1", listOf("1 packets received"), 5L)

        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockRepository,
            managedConfigRepository = mockRepo,
        )

        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.loadMdmChecked)
        assertTrue(state.isMdmAutoRun)
        assertTrue(state.configLoaded)
        assertEquals(1, state.results.size)
        assertEquals("cmd_auto", state.results[0].commandName)
    }

    @Test
    fun `mdmAutoRun_withSharedSessionTracker_runsOnceAndDoesNotReplayOnRevisitUntilPolicyChanges`() = runTest {
        val jsonV1 = """{"run":{"cmd_v1":"ping -c 1 127.0.0.1"}}"""
        val jsonV2 = """{"run":{"cmd_v2":"ping -c 1 1.1.1.1"}}"""
        every { BulkConfigParser.parse(jsonV1) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("cmd_v1" to "ping -c 1 127.0.0.1"),
        )
        every { BulkConfigParser.parse(jsonV2) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("cmd_v2" to "ping -c 1 1.1.1.1"),
        )

        val sharedTracker = MdmBulkAutoRunTracker()
        val mdmFlow = MutableStateFlow(ManagedConfig(bulkActionsJson = jsonV1, bulkActionsAutoRun = true))
        val mockMdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }
        val mockBulkRepo = mockk<BulkActionsRepository>(relaxed = true)
        coEvery { mockBulkRepo.executeSingleCommand("cmd_v1", any(), any()) } returns
            BulkCommandSuccess("cmd_v1", "ping -c 1 127.0.0.1", listOf("ok"), 5L)
        coEvery { mockBulkRepo.executeSingleCommand("cmd_v2", any(), any()) } returns
            BulkCommandSuccess("cmd_v2", "ping -c 1 1.1.1.1", listOf("ok"), 5L)

        // Simulate AppRoot consuming startup navigation before BulkActionsViewModel is created
        val rev1 = sharedTracker.onPolicyObserved(jsonV1, bulkActionsAutoRun = true)!!
        assertTrue(sharedTracker.consumeNavigation(rev1))

        // First ViewModel instance on startup executes jsonV1 once
        val vmStartup = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockBulkRepo,
            managedConfigRepository = mockMdmRepo,
            mdmAutoRunTracker = sharedTracker,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vmStartup.uiState.value.isMdmAutoRun)
        coVerify(exactly = 1) { mockBulkRepo.executeSingleCommand("cmd_v1", any(), any()) }

        // Simulate BulkActionsScreen back-stack entry clearing when user switches to another tab
        clearViewModel(vmStartup)

        // User later manually revisits More -> Bulk Actions (new ViewModel instance, same session tracker)
        val vmRevisit = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockBulkRepo,
            managedConfigRepository = mockMdmRepo,
            mdmAutoRunTracker = sharedTracker,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse("Manual revisit in same session must not re-trigger MDM auto-run", vmRevisit.uiState.value.isMdmAutoRun)
        assertTrue(vmRevisit.uiState.value.hasMdmBulkActions)
        coVerify(exactly = 1) { mockBulkRepo.executeSingleCommand("cmd_v1", any(), any()) }

        // Live MDM push with updated bulk_actions_json triggers new revision once
        mdmFlow.value = ManagedConfig(bulkActionsJson = jsonV2, bulkActionsAutoRun = true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vmRevisit.uiState.value.isMdmAutoRun)
        assertEquals("cmd_v2", vmRevisit.uiState.value.results.single().commandName)
        coVerify(exactly = 1) { mockBulkRepo.executeSingleCommand("cmd_v2", any(), any()) }
        clearViewModel(vmRevisit)
    }

    @Test
    fun `mdmAutoRun_yieldsToPendingCompiledBulkLaunch`() = runTest {
        // Clear the default setup() ViewModel so its active collector does not steal PendingBulkLaunchStore
        clearViewModel(viewModel)

        val mdmJson = """{"run":{"mdm_cmd":"ping -c 1 10.0.0.1"}}"""
        every { BulkConfigParser.parse(mdmJson) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("mdm_cmd" to "ping -c 1 10.0.0.1"),
        )
        val presetConfig = BulkConfig(
            outputFile = null,
            commands = mapOf("preset_cmd" to "ntp pool.ntp.org"),
        )
        PendingBulkLaunchStore.post(
            CompiledBulkLaunch(
                config = presetConfig,
                sourceLabel = "Environment: Prod",
                autoRun = true,
            )
        )

        val mdmFlow = MutableStateFlow(ManagedConfig(bulkActionsJson = mdmJson, bulkActionsAutoRun = true))
        val mockMdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }
        val mockBulkRepo = mockk<BulkActionsRepository>(relaxed = true)
        coEvery { mockBulkRepo.executeSingleCommand("preset_cmd", any(), any()) } returns
            BulkCommandSuccess("preset_cmd", "ntp pool.ntp.org", listOf("ok"), 5L)

        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockBulkRepo,
            managedConfigRepository = mockMdmRepo,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.loadMdmChecked)
        assertFalse(vm.uiState.value.isMdmAutoRun)
        assertEquals("Environment: Prod", vm.uiState.value.configFileName)
        assertEquals("preset_cmd", vm.uiState.value.results.single().commandName)
        coVerify(exactly = 0) { mockBulkRepo.executeSingleCommand("mdm_cmd", any(), any()) }
        coVerify(exactly = 1) { mockBulkRepo.executeSingleCommand("preset_cmd", any(), any()) }
        clearViewModel(vm)
    }

    @Test
    fun `setLoadMdmChecked_true_clearsPreviousRunResults`() = runTest {
        val validJson = """{"run":{"cmd1":"ping -c 2 google.com"}}"""
        every { BulkConfigParser.parse(validJson) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("cmd1" to "ping -c 2 google.com"),
        )

        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = validJson))
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepo,
        )

        // Seed previous results and progress into UI state
        vm._uiState.value = vm._uiState.value.copy(
            results = listOf(BulkCommandSuccess("prev_cmd", "ping 1.1.1.1", listOf("ok"), 10L)),
            progress = 1.0f,
            currentCommand = "prev_cmd",
            autoSaved = true,
            autoSavedPath = "/path/to/prev.txt",
        )
        assertEquals(1, vm.uiState.value.results.size)

        // Checking loadMdm must clear previous results as if Clear was clicked
        vm.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.loadMdmChecked)
        assertTrue(state.results.isEmpty())
        assertEquals(0f, state.progress)
        assertNull(state.currentCommand)
        assertFalse(state.autoSaved)
        assertNull(state.autoSavedPath)
    }

    @Test
    fun `setLoadMdmChecked_true_whenMdmMalformed_stillClearsPreviousRunResults`() = runTest {
        val malformedJson = "{ invalid"
        every { BulkConfigParser.parse(malformedJson) } throws IllegalArgumentException("Malformed JSON")

        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = malformedJson))
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepo,
        )

        vm._uiState.value = vm._uiState.value.copy(
            results = listOf(BulkCommandSuccess("old_cmd", "ping 1.1.1.1", listOf("ok"), 10L)),
            progress = 1.0f,
        )
        assertEquals(1, vm.uiState.value.results.size)

        vm.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.loadMdmChecked)
        assertTrue(state.results.isEmpty())
        assertEquals(0f, state.progress)
        assertTrue(state.validationMessage is BulkActionsViewModel.ValidationMessage.Error)
    }

    @Test
    fun `hasMdmBulkActions_whenNoRepo_isFalse`() = runTest {
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = null,
        )
        assertFalse(vm.uiState.value.hasMdmBulkActions)
    }

    @Test
    fun `hasMdmBulkActions_whenBulkActionsJsonNullOrBlank_isFalse`() = runTest {
        val mockRepoNull = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepoNull.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = null))
        val vmNull = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepoNull,
        )
        assertFalse(vmNull.uiState.value.hasMdmBulkActions)

        val mockRepoBlank = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepoBlank.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = "   "))
        val vmBlank = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepoBlank,
        )
        assertFalse(vmBlank.uiState.value.hasMdmBulkActions)
    }

    @Test
    fun `hasMdmBulkActions_whenBulkActionsJsonPresent_isTrue`() = runTest {
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = """{"run":{"cmd":"ping"}}"""))
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepo,
        )
        assertTrue(vm.uiState.value.hasMdmBulkActions)
    }

    @Test
    fun `hasMdmBulkActions_liveUpdate_updatesState`() = runTest {
        val flow = MutableStateFlow(ManagedConfig(bulkActionsJson = """{"run":{"cmd":"ping"}}"""))
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns flow
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockRepo,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.hasMdmBulkActions)

        // Clear MDM config dynamically
        flow.value = ManagedConfig(bulkActionsJson = null)
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.hasMdmBulkActions)
    }

    @Test
    fun `generateOutputContent_withProxyfiedResult_appendsProxyfiedMarker`() {
        val results = listOf(
            BulkCommandSuccess(
                commandName = "GOOGLE-TIMESYNC",
                command = "google-timesync",
                outputLines = listOf("Status: SUCCESS (50ms)"),
                durationMs = 50L,
                isProxyfied = true,
            ),
            BulkCommandSuccess(
                commandName = "CHECKCERT",
                command = "checkcert google.com",
                outputLines = listOf("Status: SUCCESS (100ms)"),
                durationMs = 100L,
                isProxyfied = false,
            ),
        )

        val output = viewModel.generateOutputContent(results)

        assertTrue(output.contains("[1] GOOGLE-TIMESYNC: google-timesync ( PROXYFIED )"))
        assertTrue(output.contains("[2] CHECKCERT: checkcert google.com"))
        assertFalse(output.contains("[2] CHECKCERT: checkcert google.com ( PROXYFIED )"))
    }

    @Test
    fun `generateOutputContent_withIpv6Result_appendsIpv6Marker`() {
        val results = listOf(
            BulkCommandSuccess(
                commandName = "CHECKCERT",
                command = "checkcert -p 443 --ipv6 contoso.com",
                outputLines = listOf("Status: SUCCESS (40ms)"),
                durationMs = 40L,
                isProxyfied = true,
                isIpv6 = true,
            ),
            BulkCommandSuccess(
                commandName = "PORTSCAN",
                command = "port-scan -p 80 contoso.com",
                outputLines = listOf("Status: SUCCESS (20ms)"),
                durationMs = 20L,
                isProxyfied = false,
                isIpv6 = false,
            ),
        )

        val output = viewModel.generateOutputContent(results)

        assertTrue(output.contains("[1] CHECKCERT: checkcert -p 443 --ipv6 contoso.com ( IPv6 ) ( PROXYFIED )"))
        assertTrue(output.contains("[2] PORTSCAN: port-scan -p 80 contoso.com"))
        assertFalse(output.contains("[2] PORTSCAN: port-scan -p 80 contoso.com ( IPv6 )"))
    }

    @Test
    fun `generateOutputContent_withComments_doesNotAccountCommentsInActionCountsAndFormatsComments`() {
        val resultsWithoutComments = listOf(
            BulkCommandSuccess(
                commandName = "COMMAND1",
                command = "google-timesync",
                outputLines = listOf("Status: SUCCESS (20ms)"),
                durationMs = 20L,
            ),
            BulkCommandSuccess(
                commandName = "COMMAND4",
                command = "device-info",
                outputLines = listOf("Status: SUCCESS (10ms)"),
                durationMs = 10L,
            ),
        )

        val resultsWithComments = listOf(
            BulkCommandSuccess(
                commandName = "COMMAND1",
                command = "google-timesync",
                outputLines = listOf("Status: SUCCESS (20ms)"),
                durationMs = 20L,
            ),
            BulkCommandComment(
                commandName = "COMMAND2",
                command = "comment 'after google timesync'",
                comment = "after google timesync",
            ),
            BulkCommandComment(
                commandName = "COMMAND3",
                command = "comment \"below will show device informations",
                comment = "below will show device informations",
            ),
            BulkCommandSuccess(
                commandName = "COMMAND4",
                command = "device-info",
                outputLines = listOf("Status: SUCCESS (10ms)"),
                durationMs = 10L,
            ),
        )

        val outputWithout = viewModel.generateOutputContent(resultsWithoutComments)
        val outputWith = viewModel.generateOutputContent(resultsWithComments)

        // Action numbering: COMMAND4 is [2] in both cases
        assertTrue(outputWith.contains("[1] COMMAND1: google-timesync"))
        assertTrue(outputWith.contains("// COMMAND2: after google timesync"))
        assertTrue(outputWith.contains("// COMMAND3: below will show device informations"))
        assertTrue(outputWith.contains("[2] COMMAND4: device-info"))

        // Total commands count in summary table must be identical (2 commands)
        val expectedTotalRow = "│ Total commands          │      2 │  100.0% │"
        val expectedSuccessRow = "│ ✓ SUCCESS               │      2 │  100.0% │"
        assertTrue(outputWithout.contains(expectedTotalRow))
        assertTrue(outputWith.contains(expectedTotalRow))
        assertTrue(outputWithout.contains(expectedSuccessRow))
        assertTrue(outputWith.contains(expectedSuccessRow))

        // Progress bar is 2/2 in both cases
        assertTrue(outputWithout.contains("Progress: [██] 2/2"))
        assertTrue(outputWith.contains("Progress: [██] 2/2"))
    }

    @Test
    fun `generateOutputContent_emptyComment_formatsOnlyCommandName`() {
        val results = listOf(
            BulkCommandComment(
                commandName = "NOTE",
                command = "comment",
                comment = "",
            ),
        )
        val output = viewModel.generateOutputContent(results)
        assertTrue(output.contains("// NOTE"))
    }

    @Test
    fun `generateCsvContent_withComments_outputsCommentRow`() {
        val results = listOf(
            BulkCommandSuccess(
                commandName = "CMD1",
                command = "ping 1.1.1.1",
                outputLines = listOf("SUCCESS"),
                durationMs = 5L,
            ),
            BulkCommandComment(
                commandName = "NOTE1",
                command = "comment 'hello world'",
                comment = "hello world",
            ),
        )

        val csv = viewModel.generateCsvContent(results)
        val lines = csv.lines()
        assertEquals(BulkCsvExporter.HEADER, lines[0])
        assertEquals(3, lines.size)
        val commentCols = lines[2].split(';')
        assertEquals("NOTE1", commentCols[1])
        assertEquals("comment", commentCols[2])
        assertEquals("INFO", commentCols[8])
        assertEquals("hello world", commentCols[11])
        assertEquals("comment 'hello world'", commentCols[13])
        assertEquals("hello world", commentCols[14])
    }

    @Test
    fun `generateOutputContent and generateCsvContent mask sensitive curl headers`() {
        val results = listOf(
            BulkCommandSuccess(
                commandName = "HEALTH",
                command = """curl -H "Authorization: Bearer super-secret" -H "X-Probe: ok" https://api.corp/health""",
                outputLines = listOf("Status: SUCCESS (15ms)"),
                durationMs = 15L,
            ),
        )

        val textReport = viewModel.generateOutputContent(results)
        assertFalse(textReport.contains("super-secret"))
        assertTrue(textReport.contains("Authorization: ••••••"))
        assertTrue(textReport.contains("X-Probe: ok"))

        val csvReport = viewModel.generateCsvContent(results)
        assertFalse(csvReport.contains("super-secret"))
        assertFalse(csvReport.contains("••••••"))
        assertTrue(csvReport.contains("Authorization: [REDACTED]"))
        assertTrue(csvReport.contains("X-Probe: ok"))
    }

    @Test
    fun `unrelated MDM update does not re-trigger autoRun execution`() = runTest {
        val validJson = """{"run":{"cmd1":"ping -c 1 1.1.1.1"}}"""
        every { BulkConfigParser.parse(validJson) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("cmd1" to "ping -c 1 1.1.1.1"),
        )
        val mockRepo = mockk<BulkActionsRepository>(relaxed = true)
        coEvery { mockRepo.executeSingleCommand(any(), any(), any()) } returns BulkCommandSuccess(
            commandName = "cmd1",
            command = "ping -c 1 1.1.1.1",
            outputLines = listOf("ok"),
            durationMs = 5L,
        )

        val mdmFlow = MutableStateFlow(ManagedConfig(bulkActionsJson = validJson, bulkActionsAutoRun = true))
        val mockMdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }

        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockRepo,
            managedConfigRepository = mockMdmRepo,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify(exactly = 1) { mockRepo.executeSingleCommand(any(), any(), any()) }

        // Push unrelated MDM key change -> autoRun must not trigger again
        mdmFlow.value = ManagedConfig(
            bulkActionsJson = validJson,
            bulkActionsAutoRun = true,
            pingHost = "8.8.8.8",
        )
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify(exactly = 1) { mockRepo.executeSingleCommand(any(), any(), any()) }

        ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(vm)
        verify(exactly = 1) { mockMdmRepo.unregister() }
    }

    @Test
    fun `generateOutputContent stamps IPv4 suffix when isForcedIpv4 is true`() = runTest {
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
        )
        val results = listOf(
            BulkCommandSuccess(
                commandName = "ntp_v4",
                command = "ntp --ipv4 pool.ntp.org",
                outputLines = listOf("Status: SUCCESS (12ms)"),
                durationMs = 12L,
                isIpv6 = false,
                isForcedIpv4 = true,
            ),
            BulkCommandSuccess(
                commandName = "ntp_v6",
                command = "ntp --ipv6 pool.ntp.org",
                outputLines = listOf("Status: SUCCESS (14ms)"),
                durationMs = 14L,
                isIpv6 = true,
                isForcedIpv4 = false,
            ),
        )
        val report = vm.generateOutputContent(results)
        assertTrue(report.contains("[1] ntp_v4: ntp --ipv4 pool.ntp.org ( IPv4 )"))
        assertTrue(report.contains("[2] ntp_v6: ntp --ipv6 pool.ntp.org ( IPv6 )"))
    }

    @Test
    fun `keepScreenOn reflects settings flow and MDM override`() = runTest {
        val keepScreenOnFlow = MutableStateFlow(false)
        val mockSettingsRepo = mockk<io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository>(relaxed = true) {
            every { bulkActionsKeepScreenOnFlow } returns keepScreenOnFlow
        }
        val mdmFlow = MutableStateFlow(ManagedConfig())
        val mockMdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockk(relaxed = true),
            managedConfigRepository = mockMdmRepo,
            settingsRepository = mockSettingsRepo,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.keepScreenOn)

        keepScreenOnFlow.value = true
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.keepScreenOn)

        mdmFlow.value = ManagedConfig(bulkActionsKeepScreenOn = false)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.keepScreenOn)
        coVerify { mockSettingsRepo.updateBulkActionsKeepScreenOn(false) }

        ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(vm)
    }

    @Test
    fun `json output-as-csv writes 16-column CSV even when persisted default is false and post-run toggle does not pollute default`() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("bulk_vm_csv_test").toFile()
        try {
            val outFile = java.io.File(tempDir, "auto.csv")
            val validJson = """{"output-file":"${outFile.absolutePath}","output-as-csv":true,"run":{"c1":"ping -c 1 1.1.1.1"}}"""
            every { BulkConfigParser.parse(validJson) } returns BulkConfig(
                outputFile = outFile.absolutePath,
                commands = mapOf("c1" to "ping -c 1 1.1.1.1"),
                outputAsCsv = true,
            )
            every { BulkConfigParser.validateOutputFile(outFile.absolutePath) } returns
                BulkConfigParser.OutputFileValidationResult.Valid(outFile.absolutePath)

            val mockRepo = mockk<BulkActionsRepository>(relaxed = true)
            coEvery { mockRepo.executeSingleCommand(any(), any(), any()) } returns BulkCommandSuccess(
                commandName = "c1",
                command = "ping -c 1 1.1.1.1",
                outputLines = listOf("0% packet loss"),
                durationMs = 42L,
            )
            val mdmFlow = MutableStateFlow(ManagedConfig(bulkActionsJson = validJson, bulkActionsAutoRun = false))
            val mockMdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
                every { configFlow } returns mdmFlow
            }
            val vm = BulkActionsViewModel(
                context = mockk(relaxed = true),
                repository = mockRepo,
                managedConfigRepository = mockMdmRepo,
            )
            assertFalse(vm.persistedCsvDefault.value)

            vm.setLoadMdmChecked(true)
            assertTrue(vm.uiState.value.csvOutputEnabled)

            vm.onRunClicked()
            repeat(100) {
                testDispatcher.scheduler.advanceUntilIdle()
                if (!vm.uiState.value.isExecuting) return@repeat
                Thread.sleep(20)
            }

            // Verify auto-saved file is 16-column CSV even though DataStore default is false
            assertTrue("Expected auto-saved file to exist", outFile.exists())
            val savedLines = outFile.readText(Charsets.UTF_8).lines()
            assertEquals(BulkCsvExporter.HEADER, savedLines[0])
            assertEquals(2, savedLines.size)

            // Post-run toggle to TXT and back to CSV must NOT overwrite auto-saved file or lock default on
            vm.toggleCsvOutput()
            assertFalse(vm.uiState.value.csvOutputEnabled)
            assertTrue(vm.buildCurrentExportContent().contains("BULK ACTIONS — OUTPUT REPORT"))
            assertEquals(BulkCsvExporter.HEADER, outFile.readText(Charsets.UTF_8).lines()[0])

            vm.toggleCsvOutput()
            assertTrue(vm.uiState.value.csvOutputEnabled)
            assertFalse("Re-enabling CSV on output-as-csv:true config must not lock persisted default", vm.persistedCsvDefault.value)

            ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(vm)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `generateOutputContent includes CANCELLED row and sums durationMs across all outcomes`() {
        val results = listOf(
            BulkCommandSuccess("s1", "ping 1.1.1.1", listOf("ok"), durationMs = 100L),
            BulkCommandWarning("w1", "checkcert soon.example.com", listOf("warn"), durationMs = 50L),
            BulkCommandError("e1", "dig bad.invalid", "NXDOMAIN", durationMs = 25L),
            BulkCommandTimeout("t1", "ntp slow.example.com", durationMs = 200L),
            BulkCommandCancelled("x1", "sleep 60", durationMs = 15L),
        )
        val report = viewModel.generateOutputContent(results)
        assertTrue(report.contains("Status: CANCELLED (15ms)"))
        assertTrue(report.contains("⊘ CANCELLED"))
        assertTrue("Expected total duration 390 ms across all outcomes", report.contains("     390 ms"))
    }

    @Test
    fun `generateExportFileName uses bulk-actions prefix and matching extension`() {
        val fixedTs = 1766217600000L
        val csvName = BulkActionsViewModel.generateExportFileName(csv = true, nowMs = fixedTs)
        val txtName = BulkActionsViewModel.generateExportFileName(csv = false, nowMs = fixedTs)
        assertTrue(csvName.startsWith("bulk-actions-") && csvName.endsWith(".csv"))
        assertTrue(txtName.startsWith("bulk-actions-") && txtName.endsWith(".txt"))
    }

    // ────────────────────────────────────────────────────────────────
    // Intent auto_run Job tracking, Stop cancellation, and warm relaunch
    // ────────────────────────────────────────────────────────────────

    @Test
    fun `onLoadAndRun_onStopClicked_immediatelyCancelsInFlightCommand`() = runTest {
        val json = """{"run":{"step1":"sleep 30","step2":"ping -c 1 1.1.1.1"}}"""
        every { BulkConfigParser.parse(json) } returns BulkConfig(
            outputFile = null,
            commands = linkedMapOf(
                "step1" to "sleep 30",
                "step2" to "ping -c 1 1.1.1.1",
            ),
        )

        val uri = mockk<Uri>()
        every { uri.toString() } returns "file:///data/user/0/pkg/files/stop_test.json"
        val mockContext = mockk<Context>(relaxed = true)
        every { mockContext.contentResolver.openInputStream(uri) } answers {
            ByteArrayInputStream(json.toByteArray(Charsets.UTF_8))
        }

        val step1Started = CompletableDeferred<Unit>()
        var step1Cancelled = false
        val mockRepo = mockk<BulkActionsRepository>(relaxed = true)
        coEvery { mockRepo.executeSingleCommand("step1", "sleep 30", any()) } coAnswers {
            step1Started.complete(Unit)
            try {
                delay(30_000L)
                BulkCommandSuccess("step1", "sleep 30", listOf("done"), 30_000L)
            } catch (e: CancellationException) {
                step1Cancelled = true
                throw e
            }
        }

        val vm = BulkActionsViewModel(
            context = mockContext,
            repository = mockRepo,
            ioDispatcher = testDispatcher,
        )

        val job = vm.onLoadAndRun(uri, "stop_test.json")
        testDispatcher.scheduler.runCurrent()

        assertTrue("Expected step1 to have started", step1Started.isCompleted)
        assertTrue("Expected isExecuting=true while step1 is running", vm.uiState.value.isExecuting)

        // Tap Stop during the in-flight auto_run command
        vm.onStopClicked()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue("Expected in-flight command to be cancelled immediately", step1Cancelled)
        assertTrue("Expected onLoadAndRun job to complete after Stop", job.isCompleted)
        assertFalse(vm.uiState.value.isExecuting)
        assertEquals(2, vm.uiState.value.results.size)
        assertTrue(vm.uiState.value.results[0] is BulkCommandCancelled)
        assertTrue(vm.uiState.value.results[1] is BulkCommandCancelled)
        coVerify(exactly = 0) { mockRepo.executeSingleCommand("step2", any(), any()) }
    }

    @Test
    fun `onLoadAndRun_whenAlreadyExecuting_cancelsRunningBatchAndRunsNewBatch`() = runTest {
        val json1 = """{"dns-server":"1.1.1.1","run":{"old1":"sleep 30","old2":"ping -c 1 1.1.1.1"}}"""
        val json2 = """{"dns-server":"9.9.9.9","run":{"new1":"ping -c 1 9.9.9.9"}}"""
        every { BulkConfigParser.parse(json1) } returns BulkConfig(
            outputFile = null,
            dnsServer = "1.1.1.1",
            commands = linkedMapOf(
                "old1" to "sleep 30",
                "old2" to "ping -c 1 1.1.1.1",
            ),
        )
        every { BulkConfigParser.parse(json2) } returns BulkConfig(
            outputFile = null,
            dnsServer = "9.9.9.9",
            commands = linkedMapOf("new1" to "ping -c 1 9.9.9.9"),
        )

        val uri1 = mockk<Uri>()
        val uri2 = mockk<Uri>()
        every { uri1.toString() } returns "file:///batch1.json"
        every { uri2.toString() } returns "file:///batch2.json"

        val mockContext = mockk<Context>(relaxed = true)
        every { mockContext.contentResolver.openInputStream(uri1) } answers {
            ByteArrayInputStream(json1.toByteArray(Charsets.UTF_8))
        }
        every { mockContext.contentResolver.openInputStream(uri2) } answers {
            ByteArrayInputStream(json2.toByteArray(Charsets.UTF_8))
        }

        val old1Started = CompletableDeferred<Unit>()
        var old1Cancelled = false
        val mockRepo = mockk<BulkActionsRepository>(relaxed = true)
        coEvery { mockRepo.executeSingleCommand("old1", "sleep 30", any()) } coAnswers {
            old1Started.complete(Unit)
            try {
                delay(30_000L)
                BulkCommandSuccess("old1", "sleep 30", listOf("done"), 30_000L)
            } catch (e: CancellationException) {
                old1Cancelled = true
                throw e
            }
        }
        coEvery { mockRepo.executeSingleCommand("new1", "ping -c 1 9.9.9.9", any()) } returns
            BulkCommandSuccess("new1", "ping -c 1 9.9.9.9", listOf("1 received"), 12L)

        val vm = BulkActionsViewModel(
            context = mockContext,
            repository = mockRepo,
            ioDispatcher = testDispatcher,
        )

        val job1 = vm.onLoadAndRun(uri1, "batch1.json")
        testDispatcher.scheduler.runCurrent()
        assertTrue("Expected batch 1 to be running", old1Started.isCompleted)

        // Warm intent arrives while batch 1 is still executing
        val job2 = vm.onLoadAndRun(uri2, "batch2.json")
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue("Expected batch 1 command to be cancelled", old1Cancelled)
        assertTrue("Expected batch 1 job to finish", job1.isCompleted)
        assertTrue("Expected batch 2 job to finish", job2.isCompleted)
        coVerify(exactly = 0) { mockRepo.executeSingleCommand("old2", any(), any()) }
        coVerify(exactly = 1) { mockRepo.executeSingleCommand("new1", "ping -c 1 9.9.9.9", any()) }

        // Batch 1 cleanup must complete before Batch 2 configures its DNS server
        verifyOrder {
            mockRepo.setupDnsServer("1.1.1.1")
            mockRepo.clearDnsServer()
            mockRepo.setupDnsServer("9.9.9.9")
            mockRepo.clearDnsServer()
        }

        val state = vm.uiState.value
        assertFalse(state.isExecuting)
        assertEquals("batch2.json", state.configFileName)
        assertEquals("file:///batch2.json", state.configUri)
        assertEquals(1, state.results.size)
        assertEquals("new1", state.results[0].commandName)
        assertTrue(state.results[0] is BulkCommandSuccess)
    }

    @Test
    fun `onLoadAndRun_whenStoppedBeforeCoroutineRuns_doesNotExecuteCommands`() = runTest {
        val json = """{"run":{"step1":"ping -c 1 1.1.1.1"}}"""
        every { BulkConfigParser.parse(json) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("step1" to "ping -c 1 1.1.1.1"),
        )
        val uri = mockk<Uri>()
        every { uri.toString() } returns "file:///early_stop.json"
        val mockContext = mockk<Context>(relaxed = true)
        every { mockContext.contentResolver.openInputStream(uri) } answers {
            ByteArrayInputStream(json.toByteArray(Charsets.UTF_8))
        }
        val mockRepo = mockk<BulkActionsRepository>(relaxed = true)
        val vm = BulkActionsViewModel(
            context = mockContext,
            repository = mockRepo,
            ioDispatcher = testDispatcher,
        )

        val job = vm.onLoadAndRun(uri, "early_stop.json")
        vm.onStopClicked()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(job.isCompleted)
        assertFalse(vm.uiState.value.isExecuting)
        coVerify(exactly = 0) { mockRepo.executeSingleCommand(any(), any(), any()) }
    }

    @Test
    fun `onFileSelected_whenAlreadyExecuting_cancelsRunningBatchAndLoadsNewConfig`() = runTest {
        val json1 = """{"run":{"slow":"sleep 30"}}"""
        val json2 = """{"run":{"loaded_cmd":"dig example.com"}}"""
        every { BulkConfigParser.parse(json1) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("slow" to "sleep 30"),
        )
        every { BulkConfigParser.parse(json2) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("loaded_cmd" to "dig example.com"),
        )

        val uri1 = mockk<Uri>()
        val uri2 = mockk<Uri>()
        every { uri1.toString() } returns "file:///running.json"
        every { uri2.toString() } returns "file:///load_only.json"
        val mockContext = mockk<Context>(relaxed = true)
        every { mockContext.contentResolver.openInputStream(uri1) } answers {
            ByteArrayInputStream(json1.toByteArray(Charsets.UTF_8))
        }
        every { mockContext.contentResolver.openInputStream(uri2) } answers {
            ByteArrayInputStream(json2.toByteArray(Charsets.UTF_8))
        }

        val slowStarted = CompletableDeferred<Unit>()
        var slowCancelled = false
        val mockRepo = mockk<BulkActionsRepository>(relaxed = true)
        coEvery { mockRepo.executeSingleCommand("slow", "sleep 30", any()) } coAnswers {
            slowStarted.complete(Unit)
            try {
                delay(30_000L)
                BulkCommandSuccess("slow", "sleep 30", listOf("done"), 30_000L)
            } catch (e: CancellationException) {
                slowCancelled = true
                throw e
            }
        }

        val vm = BulkActionsViewModel(
            context = mockContext,
            repository = mockRepo,
            ioDispatcher = testDispatcher,
        )

        vm.onLoadAndRun(uri1, "running.json")
        testDispatcher.scheduler.runCurrent()
        assertTrue(slowStarted.isCompleted)

        // Warm load-only intent (auto_run = false) arrives while batch 1 is running
        vm.onFileSelected(uri2, "load_only.json")
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue("Expected running batch to be cancelled", slowCancelled)
        val state = vm.uiState.value
        assertFalse(state.isExecuting)
        assertTrue(state.configLoaded)
        assertEquals("load_only.json", state.configFileName)
        assertTrue(state.results.isEmpty())
        coVerify(exactly = 0) { mockRepo.executeSingleCommand("loaded_cmd", any(), any()) }
    }

    @Test
    fun `handleIntentLaunch_respectsAutoRunFlag`() = runTest {
        val runJson = """{"run":{"c_run":"ping -c 1 1.1.1.1"}}"""
        val loadJson = """{"run":{"c_load":"dig example.com"}}"""
        every { BulkConfigParser.parse(runJson) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("c_run" to "ping -c 1 1.1.1.1"),
        )
        every { BulkConfigParser.parse(loadJson) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("c_load" to "dig example.com"),
        )

        val runUri = mockk<Uri>()
        val loadUri = mockk<Uri>()
        every { runUri.toString() } returns "file:///data/run.json"
        every { runUri.lastPathSegment } returns "run.json"
        every { loadUri.toString() } returns "file:///data/load.json"
        every { loadUri.lastPathSegment } returns "load.json"

        mockkStatic(Uri::class)
        try {
            every { Uri.parse("file:///data/run.json") } returns runUri
            every { Uri.parse("file:///data/load.json") } returns loadUri

            val mockContext = mockk<Context>(relaxed = true)
            every { mockContext.contentResolver.openInputStream(runUri) } answers {
                ByteArrayInputStream(runJson.toByteArray(Charsets.UTF_8))
            }
            every { mockContext.contentResolver.openInputStream(loadUri) } answers {
                ByteArrayInputStream(loadJson.toByteArray(Charsets.UTF_8))
            }
            val mockRepo = mockk<BulkActionsRepository>(relaxed = true)
            coEvery { mockRepo.executeSingleCommand("c_run", "ping -c 1 1.1.1.1", any()) } returns
                BulkCommandSuccess("c_run", "ping -c 1 1.1.1.1", listOf("ok"), 5L)

            val vm = BulkActionsViewModel(
                context = mockContext,
                repository = mockRepo,
                ioDispatcher = testDispatcher,
            )

            // autoRun = false -> loads only, does not execute
            vm.handleIntentLaunch(BulkIntentLaunch(1L, "file:///data/load.json", autoRun = false))
            testDispatcher.scheduler.advanceUntilIdle()
            assertTrue(vm.uiState.value.configLoaded)
            assertEquals("load.json", vm.uiState.value.configFileName)
            assertTrue(vm.uiState.value.results.isEmpty())
            coVerify(exactly = 0) { mockRepo.executeSingleCommand("c_load", any(), any()) }

            // autoRun = true -> loads and runs immediately
            vm.handleIntentLaunch(BulkIntentLaunch(2L, "file:///data/run.json", autoRun = true))
            testDispatcher.scheduler.advanceUntilIdle()
            assertTrue(vm.uiState.value.configLoaded)
            assertEquals("run.json", vm.uiState.value.configFileName)
            assertEquals(1, vm.uiState.value.results.size)
            coVerify(exactly = 1) { mockRepo.executeSingleCommand("c_run", "ping -c 1 1.1.1.1", any()) }
        } finally {
            unmockkStatic(Uri::class)
        }
    }

    @Test
    fun `onRunClicked_whenStoppedImmediately_doesNotSetErrorValidationMessage`() = runTest {
        val validJson = """{"run":{"c1":"sleep 30"}}"""
        every { BulkConfigParser.parse(validJson) } returns BulkConfig(
            outputFile = null,
            commands = mapOf("c1" to "sleep 30"),
        )
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockRepo.configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsJson = validJson))
        val mockBulkRepo = mockk<BulkActionsRepository>(relaxed = true)
        val vm = BulkActionsViewModel(
            context = mockk(relaxed = true),
            repository = mockBulkRepo,
            managedConfigRepository = mockRepo,
            ioDispatcher = testDispatcher,
        )
        vm.setLoadMdmChecked(true)
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onRunClicked()
        vm.onStopClicked()
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.isExecuting)
        assertNull(vm.uiState.value.validationMessage)
    }
}
