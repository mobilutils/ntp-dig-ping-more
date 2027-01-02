package io.github.mobilutils.ntp_dig_ping_more

import androidx.lifecycle.ViewModel
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class PingViewModelLifecycleTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeProcess(
        private val input: InputStream,
        private val onDestroy: (() -> Unit)? = null,
        private val exitCode: Int = 0,
    ) : Process() {
        private val alive = AtomicBoolean(true)
        private val finished = CountDownLatch(1)
        val destroyCount = AtomicInteger(0)
        val destroyForciblyCount = AtomicInteger(0)
        private val out = ByteArrayOutputStream()
        private val err = ByteArrayInputStream(ByteArray(0))

        override fun getOutputStream(): OutputStream = out
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = err

        override fun waitFor(): Int {
            if (alive.get()) {
                runCatching { finished.await(5, TimeUnit.SECONDS) }
            }
            return exitCode
        }

        override fun exitValue(): Int {
            if (alive.get()) throw IllegalThreadStateException("Process still running")
            return exitCode
        }

        override fun isAlive(): Boolean = alive.get()

        override fun destroy() {
            destroyCount.incrementAndGet()
            terminate()
        }

        override fun destroyForcibly(): Process {
            destroyForciblyCount.incrementAndGet()
            terminate()
            return this
        }

        fun completeNormally() {
            terminate()
        }

        private fun terminate() {
            if (alive.compareAndSet(true, false)) {
                onDestroy?.invoke()
                runCatching { input.close() }
                finished.countDown()
            }
        }
    }

    private fun fakeSettingsRepository(timeoutSeconds: Int = 5): SettingsRepository =
        mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(timeoutSeconds)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(false)
            coEvery { it.ipv4DnsResolutionFlow } returns flowOf(false)
            coEvery { it.dnsServerEnabledFlow } returns flowOf(false)
            coEvery { it.dnsServerFlow } returns flowOf("")
        }

    private fun fakeHistoryStore(): PingHistoryStore =
        mockk<PingHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }

    private fun invokeOnCleared(vm: PingViewModel) {
        ViewModel::class.java.getDeclaredMethod("onCleared")
            .apply { isAccessible = true }
            .invoke(vm)
    }

    private fun waitUntil(timeoutMs: Long = 3_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10L)
        }
        assertTrue("Condition not met within ${timeoutMs}ms", condition())
    }

    private fun awaitLatchWithPump(
        latch: CountDownLatch,
        timeoutMs: Long = 3_000L,
        pump: () -> Unit,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            pump()
            if (latch.await(10L, TimeUnit.MILLISECONDS)) return
        }
        assertTrue("Process should have started within ${timeoutMs}ms", latch.count == 0L)
    }

    @Test
    fun `startPing streams fake subprocess output into state and stats then saves history`() = runTest {
        val output = listOf(
            "PING 8.8.8.8 (8.8.8.8) 56(84) bytes of data.",
            "64 bytes from 8.8.8.8: icmp_seq=1 ttl=116 time=12.0 ms",
            "64 bytes from 8.8.8.8: icmp_seq=2 ttl=116 time=20.0 ms",
            "64 bytes from 8.8.8.8: icmp_seq=3 ttl=116 time=16.0 ms",
        ).joinToString("\n", postfix = "\n")

        var capturedArgs: List<String>? = null
        val savedHistory = slot<List<PingHistoryEntry>>()
        val historyStore = fakeHistoryStore().also {
            coEvery { it.save(capture(savedHistory)) } returns Unit
        }
        val repo = PingRepository(
            processStarter = { args ->
                capturedArgs = args
                FakeProcess(ByteArrayInputStream(output.toByteArray(Charsets.UTF_8))).also {
                    it.completeNormally()
                }
            },
        )

        val vm = PingViewModel(
            historyStore = historyStore,
            settingsRepository = fakeSettingsRepository(),
            ioDispatcher = testDispatcher,
            pingRepository = repo,
        )
        advanceUntilIdle()

        vm.onHostChange("8.8.8.8")
        vm.startPing()
        advanceUntilIdle()

        assertEquals(listOf("ping", "-c", "100", "--", "8.8.8.8"), capturedArgs)
        val state = vm.uiState.value
        assertFalse(state.isRunning)
        assertEquals(4, state.outputLines.size)
        assertEquals(3, state.stats.sent)
        assertEquals(3, state.stats.received)
        assertEquals(0f, state.stats.lossPercent, 0.01f)
        assertEquals(12.0f, state.stats.minMs!!, 0.01f)
        assertEquals(16.0f, state.stats.avgMs!!, 0.01f)
        assertEquals(20.0f, state.stats.maxMs!!, 0.01f)
        assertTrue(savedHistory.isCaptured)
        assertEquals("8.8.8.8", savedHistory.captured.first().host)
        assertEquals(PingStatus.ALL_SUCCESS, savedHistory.captured.first().status)
    }

    @Test
    fun `stopPing forcibly destroys running process and saves history`() = runTest {
        val pipeOut = PipedOutputStream()
        val pipeIn = PipedInputStream(pipeOut)
        val started = CountDownLatch(1)
        var fakeProc: FakeProcess? = null
        val historyStore = fakeHistoryStore()

        val repo = PingRepository(
            processStarter = {
                FakeProcess(
                    input = pipeIn,
                    onDestroy = { runCatching { pipeOut.close() } },
                ).also {
                    fakeProc = it
                    started.countDown()
                }
            },
        )

        val vm = PingViewModel(
            historyStore = historyStore,
            settingsRepository = fakeSettingsRepository(),
            ioDispatcher = Dispatchers.IO,
            pingRepository = repo,
        )
        advanceUntilIdle()

        vm.onHostChange("1.1.1.1")
        vm.startPing()
        awaitLatchWithPump(started) { runCurrent() }
        // Emit one line so status is computed from real streamed output
        pipeOut.write("64 bytes from 1.1.1.1: icmp_seq=1 ttl=59 time=8.5 ms\n".toByteArray(Charsets.UTF_8))
        pipeOut.flush()
        waitUntil {
            runCurrent()
            vm.uiState.value.outputLines.isNotEmpty()
        }
        assertTrue(vm.uiState.value.isRunning)

        vm.stopPing()
        runCurrent()
        waitUntil { !fakeProc!!.isAlive }
        runCurrent()

        val proc = fakeProc!!
        assertTrue("Expected destroyForcibly() on stopPing", proc.destroyForciblyCount.get() >= 1)
        assertFalse(proc.isAlive)
        assertFalse(vm.uiState.value.isRunning)
        assertEquals("1.1.1.1", vm.uiState.value.history.first().host)
        coVerify(atLeast = 1) { historyStore.save(match { it.firstOrNull()?.host == "1.1.1.1" }) }
    }

    @Test
    fun `timeout sets timeoutMessage and forcibly destroys hung process`() = runTest {
        val pipeOut = PipedOutputStream()
        val pipeIn = PipedInputStream(pipeOut)
        val started = CountDownLatch(1)
        var fakeProc: FakeProcess? = null
        val historyStore = fakeHistoryStore()

        val repo = PingRepository(
            processStarter = {
                FakeProcess(
                    input = pipeIn,
                    onDestroy = { runCatching { pipeOut.close() } },
                ).also {
                    fakeProc = it
                    started.countDown()
                }
            },
        )

        val vm = PingViewModel(
            historyStore = historyStore,
            settingsRepository = fakeSettingsRepository(timeoutSeconds = 2),
            ioDispatcher = Dispatchers.IO,
            pingRepository = repo,
        )
        advanceUntilIdle()

        vm.onHostChange("9.9.9.9")
        vm.startPing()
        awaitLatchWithPump(started) { runCurrent() }
        // Give reader coroutine a moment to block inside readLine()
        Thread.sleep(50L)

        advanceTimeBy(2_100L)
        runCurrent()
        waitUntil {
            runCurrent()
            !vm.uiState.value.isRunning && vm.uiState.value.timeoutMessage != null
        }

        val proc = fakeProc!!
        assertTrue("Expected destroyForcibly() on timeout", proc.destroyForciblyCount.get() >= 1)
        assertFalse(proc.isAlive)
        val timeoutMsg = vm.uiState.value.timeoutMessage
        assertNotNull(timeoutMsg)
        assertTrue(timeoutMsg is UiText.Res)
        assertEquals(R.string.ping_timeout_marker, (timeoutMsg as UiText.Res).resId)
        assertEquals(listOf(2L), timeoutMsg.formatArgs)
    }

    @Test
    fun `onCleared forcibly destroys in-flight process and unregisters MDM repository`() = runTest {
        val pipeOut = PipedOutputStream()
        val pipeIn = PipedInputStream(pipeOut)
        val started = CountDownLatch(1)
        var fakeProc: FakeProcess? = null
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(ManagedConfig())
        }

        val repo = PingRepository(
            processStarter = {
                FakeProcess(
                    input = pipeIn,
                    onDestroy = { runCatching { pipeOut.close() } },
                ).also {
                    fakeProc = it
                    started.countDown()
                }
            },
        )

        val vm = PingViewModel(
            historyStore = fakeHistoryStore(),
            settingsRepository = fakeSettingsRepository(),
            managedConfigRepository = mdmRepo,
            ioDispatcher = Dispatchers.IO,
            pingRepository = repo,
        )
        advanceUntilIdle()

        vm.onHostChange("8.8.4.4")
        vm.startPing()
        awaitLatchWithPump(started) { runCurrent() }
        waitUntil {
            runCurrent()
            // Wait until PingViewModel.onProcessStarted has recorded pingProcess
            val field = PingViewModel::class.java.getDeclaredField("pingProcess").apply {
                isAccessible = true
            }
            field.get(vm) != null
        }

        try {
            invokeOnCleared(vm)

            val proc = fakeProc!!
            assertTrue("Expected destroyForcibly() on onCleared", proc.destroyForciblyCount.get() >= 1)
            assertFalse(proc.isAlive)
            verify(exactly = 1) { mdmRepo.unregister() }
        } finally {
            // Cancel the viewModel coroutine job so no IO worker resumes after Dispatchers.resetMain()
            vm.stopPing()
            runCurrent()
            runCatching { pipeOut.close() }
            runCatching { pipeIn.close() }
        }
    }

    @Test
    fun `startPing handles process startup IOException cleanly and clears isRunning`() = runTest {
        val repo = PingRepository(
            processStarter = { throw IOException("ping binary missing") },
        )
        val vm = PingViewModel(
            historyStore = fakeHistoryStore(),
            settingsRepository = fakeSettingsRepository(),
            ioDispatcher = testDispatcher,
            pingRepository = repo,
        )
        advanceUntilIdle()

        vm.onHostChange("10.0.0.1")
        vm.startPing()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isRunning)
        assertTrue(vm.uiState.value.outputLines.isEmpty())
    }

    @Test
    fun `startPing extracts resolvedIp from ping header line and increments lastRunId`() = runTest {
        val output = listOf(
            "PING example.com (93.184.216.34) 56(84) bytes of data.",
            "64 bytes from 93.184.216.34: icmp_seq=1 ttl=56 time=11.4 ms",
        ).joinToString("\n", postfix = "\n")

        val repo = PingRepository(
            processStarter = {
                FakeProcess(ByteArrayInputStream(output.toByteArray(Charsets.UTF_8))).also {
                    it.completeNormally()
                }
            },
        )
        val vm = PingViewModel(
            historyStore = fakeHistoryStore(),
            settingsRepository = fakeSettingsRepository(),
            ioDispatcher = testDispatcher,
            pingRepository = repo,
        )
        advanceUntilIdle()

        assertEquals(0, vm.uiState.value.lastRunId)
        vm.onHostChange("example.com")
        vm.startPing()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals("example.com", state.activeHost)
        assertEquals("93.184.216.34", state.resolvedIp)
        assertEquals(1, state.lastRunId)
        assertEquals(null, state.errorKind)
    }

    @Test
    fun `applyNavigationTarget extracts host from URL and auto-runs when requested`() = runTest {
        val output = listOf(
            "PING example.org (93.184.215.14) 56(84) bytes of data.",
            "64 bytes from 93.184.215.14: icmp_seq=1 ttl=56 time=18.2 ms",
        ).joinToString("\n", postfix = "\n")

        var capturedArgs: List<String>? = null
        val repo = PingRepository(
            processStarter = { args ->
                capturedArgs = args
                FakeProcess(ByteArrayInputStream(output.toByteArray(Charsets.UTF_8))).also {
                    it.completeNormally()
                }
            },
        )
        val vm = PingViewModel(
            historyStore = fakeHistoryStore(),
            settingsRepository = fakeSettingsRepository(),
            ioDispatcher = testDispatcher,
            pingRepository = repo,
        )
        advanceUntilIdle()

        // Without autoRun: only updates host
        vm.applyNavigationTarget("https://example.org:8443/status?check=1", autoRun = false)
        advanceUntilIdle()
        assertEquals("example.org", vm.uiState.value.host)
        assertEquals(null, capturedArgs)
        assertEquals(0, vm.uiState.value.lastRunId)

        // With autoRun: extracts host and runs ping
        vm.applyNavigationTarget("https://example.org/health", autoRun = true)
        advanceUntilIdle()
        assertEquals("example.org", vm.uiState.value.host)
        assertEquals(listOf("ping", "-c", "100", "--", "example.org"), capturedArgs)
        assertEquals("93.184.215.14", vm.uiState.value.resolvedIp)
        assertEquals(1, vm.uiState.value.lastRunId)
    }
}
