package io.github.mobilutils.ntp_dig_ping_more

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.presets.PingPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.Preset
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSource
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class MoreToolsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initialState_noMdmConfig_isMdmConfiguredIsFalse`() = runTest {
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { hasMdmConfig } returns false
            every { isAppManagedFlow } returns MutableStateFlow(false)
        }

        val viewModel = MoreToolsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isMdmConfigured)
    }

    @Test
    fun `initialState_withMdmConfig_isMdmConfiguredIsTrue`() = runTest {
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }

        val viewModel = MoreToolsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isMdmConfigured)
    }

    @Test
    fun `liveUpdate_mdmConfigArrives_updatesToTrue`() = runTest {
        val flow = MutableStateFlow(false)
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { hasMdmConfig } returns false
            every { isAppManagedFlow } returns flow
        }

        val viewModel = MoreToolsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isMdmConfigured)

        flow.value = true
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isMdmConfigured)
    }

    @Test
    fun `liveUpdate_mdmConfigCleared_updatesToFalse`() = runTest {
        val flow = MutableStateFlow(true)
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns flow
        }

        val viewModel = MoreToolsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isMdmConfigured)

        flow.value = false
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isMdmConfigured)
    }

    @Test
    fun `nullRepository_defaultsToFalse`() = runTest {
        val viewModel = MoreToolsViewModel(managedConfigRepository = null)
        assertFalse(viewModel.uiState.value.isMdmConfigured)
    }

    @Test
    fun `appLogger_updatesLogEntryCountLive`() = runTest {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "moretools-vm-${System.nanoTime()}")
        tempDir.mkdirs()
        try {
            val appLogger = AppLogger(
                logFile = File(tempDir, "app-logs.log"),
                ioDispatcher = testDispatcher,
                loadExistingOnInit = false,
            )
            val viewModel = MoreToolsViewModel(managedConfigRepository = null, appLogger = appLogger)
            assertEquals(0, viewModel.uiState.value.logEntryCount)

            appLogger.i(LogCategory.APP, "started")
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(1, viewModel.uiState.value.logEntryCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `presetRepository_updatesPersonalAndManagedCountsLive`() = runTest(testDispatcher) {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "moretools-presets-${System.nanoTime()}")
        tempDir.mkdirs()
        try {
            val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) {
                File(tempDir, "sel.preferences_pb")
            }
            val presetRepo = PresetRepository(
                store = PresetStore(File(tempDir, "personal.json")),
                selectionStore = PresetSelectionStore(ds),
                ioDispatcher = testDispatcher,
            )
            presetRepo.awaitLoaded()

            val viewModel = MoreToolsViewModel(
                managedConfigRepository = null,
                appLogger = null,
                presetRepository = presetRepo,
            )
            advanceUntilIdle()
            assertEquals(0, viewModel.uiState.value.personalPresetCount)
            assertEquals(0, viewModel.uiState.value.managedPresetCount)

            val local = presetRepo.createLocalPreset(
                name = "Public DNS",
                feature = PresetFeature.PING,
                configuration = PingPresetConfig("1.1.1.1"),
            ).getOrThrow()
            presetRepo.replaceManagedPresets(
                listOf(
                    Preset(
                        id = "corp_gw",
                        name = "Corp GW",
                        feature = PresetFeature.PING,
                        source = PresetSource.MDM,
                        configuration = PingPresetConfig("10.0.0.1"),
                    ),
                    Preset(
                        id = "corp_gw_2",
                        name = "Corp GW 2",
                        feature = PresetFeature.PING,
                        source = PresetSource.MDM,
                        configuration = PingPresetConfig("10.0.0.2"),
                    ),
                )
            )
            advanceUntilIdle()
            assertEquals(1, viewModel.uiState.value.personalPresetCount)
            assertEquals(2, viewModel.uiState.value.managedPresetCount)

            presetRepo.deletePreset(local.ref).getOrThrow()
            advanceUntilIdle()
            assertEquals(0, viewModel.uiState.value.personalPresetCount)
            assertEquals(2, viewModel.uiState.value.managedPresetCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
