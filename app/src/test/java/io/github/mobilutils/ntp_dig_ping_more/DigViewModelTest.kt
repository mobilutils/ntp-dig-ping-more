package io.github.mobilutils.ntp_dig_ping_more

import androidx.lifecycle.ViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [DigViewModel] using MockK.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DigViewModelTest {

    private fun fakeSettingsRepository(): SettingsRepository = mockk<SettingsRepository>(relaxed = true).also {
        coEvery { it.timeoutSecondsFlow } returns flowOf(5)
    }

    private fun createViewModel(
        repository: DigRepository = mockk(relaxed = true),
        historyStore: DigHistoryStore = mockk(relaxed = true),
    ): DigViewModel {
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }
        coEvery { repository.resolve(any(), any(), any(), any(), any()) } returns DigResult.NoNetwork
        return DigViewModel(repository, historyStore, fakeSettingsRepository())
    }

    @Test
    fun `initial state has default values`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = createViewModel()
        val state = viewModel.uiState.value

        assertEquals("", state.dnsServer)
        assertEquals("", state.fqdn)
        assertFalse(state.isLoading)
        assertEquals(null, state.result)
        assertTrue(state.history.isEmpty())
    }

    @Test
    fun `onDnsServerChange updates dns server and clears result`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = createViewModel()
        viewModel.onDnsServerChange("8.8.8.8")

        val state = viewModel.uiState.value
        assertEquals("8.8.8.8", state.dnsServer)
        assertEquals(null, state.result)
    }

    @Test
    fun `onFqdnChange updates fqdn and clears result`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = createViewModel()
        viewModel.onFqdnChange("example.com")

        val state = viewModel.uiState.value
        assertEquals("example.com", state.fqdn)
        assertEquals(null, state.result)
    }

    @Test
    fun `runDigQuery with blank fqdn does nothing`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }
        coEvery { repository.resolve(any(), any(), any(), any(), any()) } returns DigResult.NoNetwork

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onFqdnChange("")
        viewModel.runDigQuery()

        assertFalse(viewModel.uiState.value.isLoading)
        coVerify(exactly = 0) { repository.resolve(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `runDigQuery sets loading and calls repository`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onDnsServerChange("8.8.8.8")
        viewModel.onFqdnChange("example.com")

        val digResult = DigResult.Success(
            questionSection = "example.com. IN A",
            records = listOf("example.com.  300  IN  A  93.184.216.34"),
            dnsServer = "8.8.8.8"
        )

        coEvery { repository.resolve("8.8.8.8", "example.com", DigRecordType.DEFAULT_SELECTION, null, 5_000L) } returns digResult

        viewModel.runDigQuery()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertTrue(state.result is DigResult.Success)

        coVerify { repository.resolve("8.8.8.8", "example.com", DigRecordType.DEFAULT_SELECTION, null, 5_000L) }
    }

    @Test
    fun `runDigQuery handles NxDomain`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onFqdnChange("nonexistent.invalid")

        coEvery { repository.resolve(any(), any(), any(), any(), any()) } returns
            DigResult.NxDomain("nonexistent.invalid")

        viewModel.runDigQuery()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.result is DigResult.NxDomain)
    }

    @Test
    fun `runDigQuery handles DnsServerError`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onDnsServerChange("bad.server")
        viewModel.onFqdnChange("example.com")

        coEvery { repository.resolve("bad.server", "example.com", DigRecordType.DEFAULT_SELECTION, null, 5_000L) } returns
            DigResult.DnsServerError("Connection refused")

        viewModel.runDigQuery()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.result is DigResult.DnsServerError)
    }

    @Test
    fun `runDigQuery handles NoNetwork`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onFqdnChange("example.com")

        coEvery { repository.resolve(any(), any(), any(), any(), any()) } returns DigResult.NoNetwork

        viewModel.runDigQuery()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.result is DigResult.NoNetwork)
    }

    @Test
    fun `runDigQuery saves history on completion`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onDnsServerChange("8.8.8.8")
        viewModel.onFqdnChange("example.com")

        coEvery { repository.resolve(any(), any(), any(), any(), any()) } returns
            DigResult.Success(
                questionSection = "example.com. IN A",
                records = listOf("example.com.  300  IN  A  93.184.216.34"),
                dnsServer = "8.8.8.8"
            )

        viewModel.runDigQuery()
        advanceUntilIdle()

        coVerify { historyStore.save(any()) }
    }

    @Test
    fun `selectHistoryEntry populates fields and runs query`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        val entry = DigHistoryEntry(
            timestamp = "2024/01/15 10:30:00",
            dnsServer = "1.1.1.1",
            fqdn = "cloudflare.com",
            status = DigStatus.SUCCESS
        )

        coEvery { repository.resolve("1.1.1.1", "cloudflare.com", DigRecordType.DEFAULT_SELECTION, null, 5_000L) } returns
            DigResult.Success(
                questionSection = "cloudflare.com. IN A",
                records = listOf("cloudflare.com.  300  IN  A  104.16.132.229"),
                dnsServer = "1.1.1.1"
            )

        viewModel.selectHistoryEntry(entry)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("1.1.1.1", state.dnsServer)
        assertEquals("cloudflare.com", state.fqdn)
        assertTrue(state.result is DigResult.Success)
    }

    @Test
    fun `history is deduplicated by dnsServer and fqdn`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onDnsServerChange("8.8.8.8")
        viewModel.onFqdnChange("example.com")

        coEvery { repository.resolve(any(), any(), any(), any(), any()) } returns
            DigResult.Success(
                questionSection = "example.com. IN A",
                records = listOf("example.com.  300  IN  A  93.184.216.34"),
                dnsServer = "8.8.8.8"
            )

        // Run same query twice
        viewModel.runDigQuery()
        advanceUntilIdle()

        viewModel.runDigQuery()
        advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.history.size)
    }

    @Test
    fun `history is capped at 5 entries`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { repository.resolve(any(), any(), any(), any(), any()) } returns
            DigResult.Success(
                questionSection = "example.com. IN A",
                records = listOf("example.com.  300  IN  A  93.184.216.34"),
                dnsServer = "8.8.8.8"
            )

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())

        // Run 6 different queries
        for (i in 1..6) {
            viewModel.onDnsServerChange("8.8.8.8")
            viewModel.onFqdnChange("server${i}.example.com")
            viewModel.runDigQuery()
            advanceUntilIdle()
        }

        assertEquals(5, viewModel.uiState.value.history.size)
    }

    @Test
    fun `history status is SUCCESS for successful result`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onFqdnChange("example.com")

        coEvery { repository.resolve(any(), any(), any(), any(), any()) } returns
            DigResult.Success(
                questionSection = "example.com. IN A",
                records = listOf("example.com.  300  IN  A  93.184.216.34"),
                dnsServer = "8.8.8.8"
            )

        viewModel.runDigQuery()
        advanceUntilIdle()

        assertEquals(DigStatus.SUCCESS, viewModel.uiState.value.history[0].status)
    }

    @Test
    fun `cancelQuery stops loading without saving history`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { repository.resolve(any(), any(), any(), any(), any()) } coAnswers {
            kotlinx.coroutines.awaitCancellation()
        }

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onFqdnChange("example.com")
        viewModel.runDigQuery()
        assertTrue(viewModel.uiState.value.isLoading)

        viewModel.cancelQuery()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isLoading)
        assertNull(viewModel.uiState.value.result)
        coVerify(exactly = 0) { historyStore.save(any()) }
    }

    @Test
    fun `clearHistory empties state and persists empty list`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        val initial = listOf(DigHistoryEntry("2024/01/15 10:30:00", "8.8.8.8", "example.com", DigStatus.SUCCESS))
        coEvery { historyStore.historyFlow } returns flowOf(initial)

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.history.size)

        viewModel.clearHistory()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.history.isEmpty())
        coVerify { historyStore.save(emptyList()) }
    }

    @Test
    fun `history status is FAILED for error result`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }

        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onFqdnChange("nonexistent.invalid")

        coEvery { repository.resolve(any(), any(), any(), any(), any()) } returns
            DigResult.NxDomain("nonexistent.invalid")

        viewModel.runDigQuery()
        advanceUntilIdle()

        assertEquals(DigStatus.FAILED, viewModel.uiState.value.history[0].status)
    }

    @Test
    fun `MDM unrelated change preserves user-edited fields while targeted change applies`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val mdmFlow = MutableStateFlow(ManagedConfig(digServer = "10.0.0.53", digFqdn = "corp.local"))
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }

        val viewModel = DigViewModel(
            repository = mockk(relaxed = true),
            historyStore = historyStore,
            settingsRepository = fakeSettingsRepository(),
            managedConfigRepository = mdmRepo,
        )
        advanceUntilIdle()
        assertEquals("10.0.0.53", viewModel.uiState.value.dnsServer)
        assertEquals("corp.local", viewModel.uiState.value.fqdn)

        viewModel.onDnsServerChange("1.1.1.1")
        viewModel.onFqdnChange("example.org")

        // Unrelated MDM update preserves user edits
        mdmFlow.value = ManagedConfig(
            digServer = "10.0.0.53",
            digFqdn = "corp.local",
            appVerboseLoggingEnabled = true,
        )
        advanceUntilIdle()
        assertEquals("1.1.1.1", viewModel.uiState.value.dnsServer)
        assertEquals("example.org", viewModel.uiState.value.fqdn)

        // Updating only digServer applies dnsServer and leaves user-edited fqdn intact
        mdmFlow.value = ManagedConfig(
            digServer = "9.9.9.9",
            digFqdn = "corp.local",
            appVerboseLoggingEnabled = true,
        )
        advanceUntilIdle()
        assertEquals("9.9.9.9", viewModel.uiState.value.dnsServer)
        assertEquals("example.org", viewModel.uiState.value.fqdn)

        // Updating digFqdn applies fqdn
        mdmFlow.value = ManagedConfig(digServer = "9.9.9.9", digFqdn = "internal.corp")
        advanceUntilIdle()
        assertEquals("internal.corp", viewModel.uiState.value.fqdn)
    }

    @Test
    fun `onCleared unregisters ManagedConfigRepository`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(ManagedConfig())
        }
        val viewModel = DigViewModel(
            repository = mockk(relaxed = true),
            historyStore = historyStore,
            settingsRepository = fakeSettingsRepository(),
            managedConfigRepository = mdmRepo,
        )

        ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(viewModel)
        verify(exactly = 1) { mdmRepo.unregister() }
    }

    @Test
    fun `onRecordTypeToggle preserves min one type and emits RFC 8482 tip when ANY selected`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val viewModel = DigViewModel(mockk(relaxed = true), historyStore, fakeSettingsRepository())
        assertEquals(DigRecordType.DEFAULT_SELECTION.toSet(), viewModel.uiState.value.selectedRecordTypes)

        val emittedTips = mutableListOf<UiText>()
        val job = launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
            viewModel.anyTipEvents.collect { emittedTips.add(it) }
        }

        // Remove A -> AAAA remains; cannot remove last remaining AAAA
        viewModel.onRecordTypeToggle(DigRecordType.A)
        assertEquals(setOf(DigRecordType.AAAA), viewModel.uiState.value.selectedRecordTypes)
        viewModel.onRecordTypeToggle(DigRecordType.AAAA)
        assertEquals(setOf(DigRecordType.AAAA), viewModel.uiState.value.selectedRecordTypes)

        // Toggle ANY ON -> emits RFC 8482 tip once; toggle ANY OFF -> does not re-emit
        viewModel.onRecordTypeToggle(DigRecordType.ANY)
        assertEquals(setOf(DigRecordType.AAAA, DigRecordType.ANY), viewModel.uiState.value.selectedRecordTypes)
        assertEquals(listOf(UiText.Res(R.string.dig_tip_any_rfc8482)), emittedTips)

        viewModel.onRecordTypeToggle(DigRecordType.ANY)
        assertEquals(setOf(DigRecordType.AAAA), viewModel.uiState.value.selectedRecordTypes)
        assertEquals(1, emittedTips.size)

        job.cancel()
    }

    @Test
    fun `runDigQuery with non-default types calls 3-arg resolve and deduplicates history by recordTypes`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val existingEntry = DigHistoryEntry(
            timestamp = "2026/01/01 10:00:00",
            dnsServer = "1.1.1.1",
            fqdn = "example.com",
            status = DigStatus.SUCCESS,
            recordTypes = listOf(DigRecordType.A, DigRecordType.AAAA),
        )
        val savedHistories = mutableListOf<List<DigHistoryEntry>>()
        val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(listOf(existingEntry))
            coEvery { it.save(capture(savedHistories)) } coAnswers { }
        }
        val repository = mockk<DigRepository>(relaxed = true)
        val viewModel = DigViewModel(repository, historyStore, fakeSettingsRepository())
        advanceUntilIdle()

        viewModel.onDnsServerChange("1.1.1.1")
        viewModel.onFqdnChange("example.com")
        // Switch from A+AAAA to MX only
        viewModel.onRecordTypeToggle(DigRecordType.MX)
        viewModel.onRecordTypeToggle(DigRecordType.A)
        viewModel.onRecordTypeToggle(DigRecordType.AAAA)
        assertEquals(setOf(DigRecordType.MX), viewModel.uiState.value.selectedRecordTypes)

        coEvery { repository.resolve("1.1.1.1", "example.com", listOf(DigRecordType.MX), null, 5_000L) } returns
            DigResult.NoMatchingRecords(
                fqdn = "example.com",
                queriedTypes = listOf(DigRecordType.MX),
                dnsServer = "1.1.1.1",
            )

        viewModel.runDigQuery()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.result is DigResult.NoMatchingRecords)
        assertTrue(savedHistories.isNotEmpty())
        val latest = savedHistories.last()
        assertEquals(2, latest.size)
        assertEquals(listOf(DigRecordType.MX), latest[0].recordTypes)
        assertEquals(DigStatus.FAILED, latest[0].status)
        assertEquals(listOf(DigRecordType.A, DigRecordType.AAAA), latest[1].recordTypes)
    }

    @Test
    fun `selectHistoryEntry restores recordTypes and presetController selectPreset sets DigPresetConfig recordTypes`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val dir = java.nio.file.Files.createTempDirectory("dig_vm_preset").toFile()
        try {
            val ds = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = backgroundScope) {
                dir.resolve("sel.preferences_pb")
            }
            val presetRepo = io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository(
                store = io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore(dir.resolve("personal.json")),
                selectionStore = io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore(ds),
                ioDispatcher = testDispatcher,
            )
            val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
                coEvery { it.historyFlow } returns flowOf(emptyList())
                coEvery { it.save(any()) } coAnswers { }
            }
            val repository = mockk<DigRepository>(relaxed = true)
            coEvery { repository.resolve("9.9.9.9", "mail.example.com", listOf(DigRecordType.MX, DigRecordType.TXT), null, 5_000L) } returns
                DigResult.Success("mail.example.com. IN MX", listOf("mail.example.com. 300 IN MX 10 mx.example.com."), "9.9.9.9")

            val viewModel = DigViewModel(
                repository = repository,
                historyStore = historyStore,
                settingsRepository = fakeSettingsRepository(),
                presetRepository = presetRepo,
            )
            viewModel.selectHistoryEntry(
                DigHistoryEntry(
                    timestamp = "2026/01/01 10:00:00",
                    dnsServer = "9.9.9.9",
                    fqdn = "mail.example.com",
                    status = DigStatus.SUCCESS,
                    recordTypes = listOf(DigRecordType.MX, DigRecordType.TXT),
                )
            )
            advanceUntilIdle()

            assertEquals(setOf(DigRecordType.MX, DigRecordType.TXT), viewModel.uiState.value.selectedRecordTypes)
            assertTrue(viewModel.uiState.value.result is DigResult.Success)
            coVerify { repository.resolve("9.9.9.9", "mail.example.com", listOf(DigRecordType.MX, DigRecordType.TXT), null, 5_000L) }

            val caaPreset = presetRepo.createLocalPreset(
                name = "CAA Preset",
                feature = io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature.DIG,
                configuration = io.github.mobilutils.ntp_dig_ping_more.presets.DigPresetConfig(
                    server = "8.8.4.4",
                    fqdn = "example.org",
                    recordTypes = listOf(DigRecordType.CAA),
                ),
                selectAfterCreate = false,
            ).getOrThrow()

            viewModel.presetController.selectPreset(caaPreset)
            advanceUntilIdle()
            assertEquals("8.8.4.4", viewModel.uiState.value.dnsServer)
            assertEquals("example.org", viewModel.uiState.value.fqdn)
            assertEquals(setOf(DigRecordType.CAA), viewModel.uiState.value.selectedRecordTypes)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `global dnsServer pre-fills DIG server, supports override and reset, clears when disabled, and passes APP_SETTINGS source`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val settingsRepo = fakeSettingsRepository()
        val globalDnsFlow = MutableStateFlow("1.0.0.1")
        every { settingsRepo.effectiveDnsServerFlow } returns globalDnsFlow

        val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
            coEvery { it.save(any()) } coAnswers { }
        }
        val repository = mockk<DigRepository>(relaxed = true)
        coEvery {
            repository.resolve("1.0.0.1", "example.com", DigRecordType.DEFAULT_SELECTION, DnsServerSource.APP_SETTINGS, 5_000L)
        } returns DigResult.Success(";example.com. IN A", listOf("example.com. 60 IN A 93.184.216.34"), "1.0.0.1")

        val vm = DigViewModel(
            repository = repository,
            historyStore = historyStore,
            settingsRepository = settingsRepo,
        )
        advanceUntilIdle()

        // Pre-filled from App Settings
        assertEquals("1.0.0.1", vm.uiState.value.globalDnsServer)
        assertEquals("1.0.0.1", vm.uiState.value.dnsServer)

        vm.onFqdnChange("example.com")
        vm.runDigQuery()
        advanceUntilIdle()
        coVerify {
            repository.resolve("1.0.0.1", "example.com", DigRecordType.DEFAULT_SELECTION, DnsServerSource.APP_SETTINGS, 5_000L)
        }

        // Disabling Custom DNS clears unedited pre-fill and falls back to default resolver
        globalDnsFlow.value = ""
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.globalDnsServer)
        assertEquals("", vm.uiState.value.dnsServer)

        // Re-enabling restores pre-fill
        globalDnsFlow.value = "1.0.0.1"
        advanceUntilIdle()
        assertEquals("1.0.0.1", vm.uiState.value.dnsServer)

        // Manual override is preserved when global setting updates
        vm.onDnsServerChange("9.9.9.9")
        globalDnsFlow.value = "8.8.8.8"
        advanceUntilIdle()
        assertEquals("9.9.9.9", vm.uiState.value.dnsServer)
        assertEquals("8.8.8.8", vm.uiState.value.globalDnsServer)

        // Reset restores App Settings value first, then clears to blank on second tap
        vm.onResetDnsServer()
        assertEquals("8.8.8.8", vm.uiState.value.dnsServer)
        vm.onResetDnsServer()
        assertEquals("", vm.uiState.value.dnsServer)
    }

    @Test
    fun `runDigQuery propagates configured timeoutMs to repository`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(25)
        }
        val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
            coEvery { it.save(any()) } coAnswers { }
        }
        val repository = mockk<DigRepository>(relaxed = true)
        val capturedTimeout = io.mockk.slot<Long>()
        coEvery {
            repository.resolve("8.8.8.8", "example.com", DigRecordType.DEFAULT_SELECTION, null, capture(capturedTimeout))
        } returns DigResult.Success(";example.com. IN A", listOf("example.com. 60 IN A 93.184.216.34"), "8.8.8.8")

        val vm = DigViewModel(repository, historyStore, settingsRepo)
        vm.onDnsServerChange("8.8.8.8")
        vm.onFqdnChange("example.com")
        vm.runDigQuery()
        advanceUntilIdle()

        assertEquals(25_000L, capturedTimeout.captured)
        coVerify(exactly = 1) {
            repository.resolve("8.8.8.8", "example.com", DigRecordType.DEFAULT_SELECTION, null, 25_000L)
        }
    }

    @Test
    fun `applyNavigationTarget normalizes URLs, clears differing active preset, and respects autoRun`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val dir = java.nio.file.Files.createTempDirectory("dig_vm_nav_target").toFile()
        try {
            val ds = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = backgroundScope) {
                dir.resolve("sel.preferences_pb")
            }
            val presetRepo = io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository(
                store = io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore(dir.resolve("personal.json")),
                selectionStore = io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore(ds),
                ioDispatcher = testDispatcher,
            )
            val savedPreset = presetRepo.createLocalPreset(
                name = "Corp Preset",
                feature = io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature.DIG,
                configuration = io.github.mobilutils.ntp_dig_ping_more.presets.DigPresetConfig(
                    server = "10.1.0.53",
                    fqdn = "corp.local",
                    recordTypes = listOf(DigRecordType.A),
                ),
                selectAfterCreate = true,
            ).getOrThrow()

            val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
                coEvery { it.historyFlow } returns flowOf(emptyList())
                coEvery { it.save(any()) } coAnswers { }
            }
            val repository = mockk<DigRepository>(relaxed = true)
            coEvery {
                repository.resolve(any(), "example.com", any(), any(), any())
            } returns DigResult.Success(
                questionSection = ";example.com. IN A",
                records = listOf("example.com. 60 IN A 93.184.216.34"),
                dnsServer = "10.1.0.53",
                queryTimeMs = 18L,
            )

            val vm = DigViewModel(
                repository = repository,
                historyStore = historyStore,
                settingsRepository = fakeSettingsRepository(),
                presetRepository = presetRepo,
            )
            advanceUntilIdle()
            assertEquals(savedPreset.ref, vm.presetUiState.value.selectedPreset?.ref)

            // autoRun = false normalizes pasted URL & clears active preset without running
            vm.applyNavigationTarget("https://example.com:8443/health?ok=1", autoRun = false)
            advanceUntilIdle()
            assertEquals("example.com", vm.uiState.value.fqdn)
            assertNull(vm.presetUiState.value.selectedPreset)
            coVerify(exactly = 0) { repository.resolve(any(), any(), any(), any(), any()) }

            // autoRun = true normalizes trailing dot and runs immediately
            vm.applyNavigationTarget("example.com.", autoRun = true)
            advanceUntilIdle()
            assertEquals("example.com", vm.uiState.value.fqdn)
            assertTrue(vm.uiState.value.result is DigResult.Success)
            coVerify(exactly = 1) { repository.resolve(any(), "example.com", any(), any(), any()) }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `serverSource and effectiveServer reflect default, global Custom DNS, override, and selectAppSettingsDns`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val settingsRepo = fakeSettingsRepository()
        val globalDnsFlow = MutableStateFlow("")
        every { settingsRepo.effectiveDnsServerFlow } returns globalDnsFlow

        val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val vm = DigViewModel(mockk(relaxed = true), historyStore, settingsRepo)
        advanceUntilIdle()

        // Default when neither override nor global DNS is set
        assertEquals("8.8.8.8", vm.uiState.value.effectiveServer)
        assertEquals(DigServerSource.DEFAULT, vm.uiState.value.serverSource)
        assertEquals("Default", vm.uiState.value.serverSourceLabel)

        // Enabling global Custom DNS transitions to CUSTOM_DNS
        globalDnsFlow.value = "1.1.1.1"
        advanceUntilIdle()
        assertEquals("1.1.1.1", vm.uiState.value.effectiveServer)
        assertEquals(DigServerSource.CUSTOM_DNS, vm.uiState.value.serverSource)
        assertEquals("Custom DNS", vm.uiState.value.serverSourceLabel)

        // Explicit per-query override transitions to OVERRIDE
        vm.onDnsServerChange("9.9.9.9")
        assertEquals("9.9.9.9", vm.uiState.value.effectiveServer)
        assertEquals(DigServerSource.OVERRIDE, vm.uiState.value.serverSource)
        assertEquals("Override", vm.uiState.value.serverSourceLabel)

        // Selecting App Settings DNS resets dnsServer to blank and follows global DNS
        vm.selectAppSettingsDns()
        assertEquals("", vm.uiState.value.dnsServer)
        assertEquals("1.1.1.1", vm.uiState.value.effectiveServer)
        assertEquals(DigServerSource.CUSTOM_DNS, vm.uiState.value.serverSource)
    }

    @Test
    fun `queryDefaultTypesAndRerun fixes NoMatchingRecords when A or AAAA excluded`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
            coEvery { it.save(any()) } coAnswers { }
        }
        coEvery {
            repository.resolve(any(), "example.com", listOf(DigRecordType.CAA), any(), any())
        } returns DigResult.NoMatchingRecords(
            fqdn = "example.com",
            queriedTypes = listOf(DigRecordType.CAA),
            dnsServer = "8.8.8.8",
            queryTimeMs = 14L,
        )
        coEvery {
            repository.resolve(any(), "example.com", DigRecordType.DEFAULT_SELECTION, any(), any())
        } returns DigResult.Success(
            questionSection = ";example.com. IN A",
            records = listOf("example.com. 60 IN A 93.184.216.34"),
            dnsServer = "8.8.8.8",
            queryTimeMs = 20L,
        )

        val vm = DigViewModel(repository, historyStore, fakeSettingsRepository())
        vm.onFqdnChange("example.com")
        vm.onRecordTypeToggle(DigRecordType.CAA)
        vm.onRecordTypeToggle(DigRecordType.A)
        vm.onRecordTypeToggle(DigRecordType.AAAA)

        vm.runDigQuery()
        advanceUntilIdle()
        assertEquals(DigQuickFix.QueryDefaultTypesAndRerun, vm.uiState.value.quickFix)

        vm.queryDefaultTypesAndRerun()
        advanceUntilIdle()
        assertEquals(DigRecordType.DEFAULT_SELECTION.toSet(), vm.uiState.value.selectedRecordTypes)
        assertTrue(vm.uiState.value.result is DigResult.Success)
        assertNull(vm.uiState.value.quickFix)
        coVerify(exactly = 1) {
            repository.resolve(any(), "example.com", DigRecordType.DEFAULT_SELECTION, any(), any())
        }
    }

    @Test
    fun `resetServerAndRerun clears per-query override on DnsServerError and reruns with App Settings DNS`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val settingsRepo = fakeSettingsRepository()
        every { settingsRepo.effectiveDnsServerFlow } returns MutableStateFlow("1.1.1.1")

        val repository = mockk<DigRepository>(relaxed = true)
        val historyStore = mockk<DigHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
            coEvery { it.save(any()) } coAnswers { }
        }
        coEvery {
            repository.resolve("192.0.2.1", "example.com", DigRecordType.DEFAULT_SELECTION, null, 5_000L)
        } returns DigResult.DnsServerError("DNS server \"192.0.2.1\" did not respond within 5s")
        coEvery {
            repository.resolve("1.1.1.1", "example.com", DigRecordType.DEFAULT_SELECTION, DnsServerSource.APP_SETTINGS, 5_000L)
        } returns DigResult.Success(
            questionSection = ";example.com. IN A",
            records = listOf("example.com. 60 IN A 93.184.216.34"),
            dnsServer = "1.1.1.1",
            queryTimeMs = 19L,
        )

        val vm = DigViewModel(repository, historyStore, settingsRepo)
        advanceUntilIdle()
        vm.onFqdnChange("example.com")
        vm.onDnsServerChange("192.0.2.1")

        vm.runDigQuery()
        advanceUntilIdle()
        assertEquals(
            DigQuickFix.UseAppSettingsDnsAndRerun(fallbackServer = "1.1.1.1", isCustomGlobalDns = true),
            vm.uiState.value.quickFix,
        )

        vm.resetServerAndRerun()
        advanceUntilIdle()
        assertEquals("", vm.uiState.value.dnsServer)
        assertEquals(DigServerSource.CUSTOM_DNS, vm.uiState.value.serverSource)
        assertTrue(vm.uiState.value.result is DigResult.Success)
        coVerify(exactly = 1) {
            repository.resolve("1.1.1.1", "example.com", DigRecordType.DEFAULT_SELECTION, DnsServerSource.APP_SETTINGS, 5_000L)
        }
    }

    @Test
    fun `presentation helpers group records, build CNAME chain, pick first IP, and format verbatim raw dig output`() {
        val cnameHop = DigAnswerRecord(
            name = "www.example.com",
            ttlSeconds = 300,
            type = DigRecordType.CNAME,
            value = "example.com",
        )
        val aRec = DigAnswerRecord(
            name = "example.com",
            ttlSeconds = 60,
            type = DigRecordType.A,
            value = "93.184.216.34",
        )
        val success = DigResult.Success(
            questionSection = ";www.example.com. IN A",
            questionSections = listOf(";www.example.com. IN A", ";www.example.com. IN AAAA"),
            records = listOf(
                "www.example.com. 300 IN CNAME example.com.",
                "example.com. 60 IN A 93.184.216.34",
            ),
            dnsServer = "1.1.1.1",
            queryTimeMs = 23L,
            answers = listOf(cnameHop, aRec),
            cnameChain = listOf(cnameHop),
        )

        val groups = buildDigAnswerGroups(success, listOf(DigRecordType.A, DigRecordType.AAAA))
        assertEquals(listOf("A", "AAAA", "CNAME"), groups.map { it.typeName })
        assertEquals(1, groups[0].records.size)
        assertEquals(0, groups[1].records.size)
        assertEquals(1, groups[2].records.size)

        val chain = buildCnameDisplayChain(success)
        assertEquals(listOf(cnameHop, aRec), chain)
        assertEquals("93.184.216.34", firstResolvedIp(success))

        val raw = formatRawDigOutput(success, "www.example.com", listOf(DigRecordType.A, DigRecordType.AAAA))
        assertTrue(raw.contains(";; SERVER: 1.1.1.1"))
        assertTrue(raw.contains(";; QUESTION SECTION:"))
        assertTrue(raw.contains(";; ANSWER SECTION:"))
        assertTrue(raw.contains(";; Query time: 23 msec"))
    }
}
