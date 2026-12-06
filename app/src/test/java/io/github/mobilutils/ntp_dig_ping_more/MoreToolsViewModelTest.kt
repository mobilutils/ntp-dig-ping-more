package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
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
}
