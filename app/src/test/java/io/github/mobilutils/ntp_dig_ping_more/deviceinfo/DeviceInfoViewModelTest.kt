package io.github.mobilutils.ntp_dig_ping_more.deviceinfo

import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [DeviceInfoViewModel] using MockK.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeviceInfoViewModelTest {

    private lateinit var repository: SystemInfoRepository

    private val sampleDeviceInfo = DeviceInfo(
        deviceName = "Samsung Galaxy S21",
        imeiList = emptyList(),
        imeiFallback = "Restricted by Android 10+",
        serialNumber = "Restricted by Android 10+",
        iccid = "Restricted by Android 10+",
        deviceTime = "2024-01-15 10:30:00",
        ipv4Address = "192.168.1.100",
        ipv6Address = "2001:db8::1",
        subnetMask = "255.255.255.0",
        defaultGateway = "192.168.1.1",
        ntpServer = "time.android.com",
        dnsServers = listOf("8.8.8.8", "8.8.4.4"),
        carrierName = "T-Mobile",
        wifiSSID = "MyWiFiNetwork",
        timeSinceReboot = "2h 15m 30s",
        timeSinceScreenOff = "Not exposed by OS",
        mdmStatus = "None",
        isAppManaged = false,
        androidVersion = "14",
        apiLevel = 34,
        batteryLevel = 85,
        isCharging = false,
        batteryHealth = "Good",
        totalRam = "8.0 GB",
        availableRam = "3.2 GB",
        usedRam = "4.8 GB",
        totalStorage = "128.0 GB",
        availableStorage = "64.5 GB",
        usedStorage = "63.5 GB",
        cpuAbi = listOf("arm64-v8a", "armeabi-v7a"),
        activeNetworkType = "WiFi",
    )

    @Before
    fun setup() {
        repository = mockk()
        every { repository.getDeviceInfo() } returns sampleDeviceInfo
        every { repository.getCurrentDeviceTime() } returns "2024-01-15 10:30:00"
        every { repository.getTimeSinceReboot() } returns "2h 15m 30s"
        every { repository.getBatteryLevel() } returns 85
        every { repository.isCharging() } returns false
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.createSubscribedViewModel(): Pair<DeviceInfoViewModel, kotlinx.coroutines.Job> {
        val mainDispatcher = StandardTestDispatcher(testScheduler)
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(mainDispatcher)
        val vm = DeviceInfoViewModel(repository = repository, ioDispatcher = ioDispatcher)
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect()
        }
        return vm to collector
    }

    @Test
    fun `initial state is Loading before IO dispatcher executes`() = runTest {
        val mainDispatcher = StandardTestDispatcher(testScheduler)
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(mainDispatcher)

        val vm = DeviceInfoViewModel(repository = repository, ioDispatcher = ioDispatcher)
        assertTrue(vm.uiState.value is DeviceInfoState.Loading)
    }

    @Test
    fun `loadDeviceInfo executes on ioDispatcher without artificial 300ms delay`() = runTest {
        val mainDispatcher = UnconfinedTestDispatcher(testScheduler)
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(mainDispatcher)

        val vm = DeviceInfoViewModel(repository = repository, ioDispatcher = ioDispatcher)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect()
        }

        // Main ran immediately, but ioDispatcher hasn't run yet -> getDeviceInfo() must NOT have run on Main!
        verify(exactly = 0) { repository.getDeviceInfo() }
        assertTrue(vm.uiState.value is DeviceInfoState.Loading)

        // Running current tasks at t = 0ms (without advancing 300ms!) completes getDeviceInfo() on ioDispatcher
        runCurrent()
        assertEquals(0L, testScheduler.currentTime)
        verify(exactly = 1) { repository.getDeviceInfo() }
        assertTrue(vm.uiState.value is DeviceInfoState.Success)
    }

    @Test
    fun `loadDeviceInfo transitions to Success state`() = runTest {
        val (viewModel, _) = createSubscribedViewModel()

        viewModel.onPermissionsResult(true)
        runCurrent()

        val state = viewModel.uiState.value
        assertTrue(state is DeviceInfoState.Success)

        val successState = state as DeviceInfoState.Success
        assertEquals(sampleDeviceInfo, successState.deviceInfo)
        assertTrue(successState.permissionState is PermissionState.Granted)
    }

    @Test
    fun `loadDeviceInfo handles exceptions`() = runTest {
        val (viewModel, _) = createSubscribedViewModel()
        runCurrent()

        every { repository.getDeviceInfo() } throws RuntimeException("Test error")

        viewModel.onPermissionsResult(true)
        runCurrent()

        val state = viewModel.uiState.value
        assertTrue(state is DeviceInfoState.Error)

        val errorState = state as DeviceInfoState.Error
        assertTrue(errorState.message.contains("Failed to gather device information"))
    }

    @Test
    fun `onPermissionsResult with granted sets Success state`() = runTest {
        val (viewModel, _) = createSubscribedViewModel()

        viewModel.onPermissionsResult(true)
        runCurrent()

        val state = viewModel.uiState.value
        assertTrue(state is DeviceInfoState.Success)

        val successState = state as DeviceInfoState.Success
        assertTrue(successState.permissionState is PermissionState.Granted)
    }

    @Test
    fun `onPermissionsResult with denied still loads Success state with Denied permission`() = runTest {
        val (viewModel, _) = createSubscribedViewModel()
        runCurrent()

        val deniedInfo = sampleDeviceInfo.copy(
            imeiList = emptyList(),
            imeiFallback = "Phone permission denied",
            carrierName = "Phone permission denied",
            serialNumber = "Phone permission denied",
            iccid = "Phone permission denied",
        )
        every { repository.getDeviceInfo() } returns deniedInfo

        viewModel.onPermissionsResult(false)
        runCurrent()

        val state = viewModel.uiState.value
        assertTrue(state is DeviceInfoState.Success)

        val successState = state as DeviceInfoState.Success
        assertTrue(successState.permissionState is PermissionState.Denied)
        assertEquals("Phone permission denied", successState.deviceInfo.carrierName)
        assertEquals("Phone permission denied", successState.deviceInfo.imeiFallback)
        assertEquals("Phone permission denied", successState.deviceInfo.serialNumber)
        assertEquals("Phone permission denied", successState.deviceInfo.iccid)
        assertEquals("Samsung Galaxy S21", successState.deviceInfo.deviceName)
    }

    @Test
    fun `periodic updates refresh time and battery every 1s while subscribed and halt within 5s of unsubscribing`() =
        runTest {
            val (viewModel, collector) = createSubscribedViewModel()
            runCurrent()
            assertTrue(viewModel.uiState.value is DeviceInfoState.Success)

            every { repository.getCurrentDeviceTime() } returns "2024-01-15 10:30:01"
            every { repository.getTimeSinceReboot() } returns "2h 15m 31s"
            every { repository.getBatteryLevel() } returns 84
            every { repository.isCharging() } returns true

            advanceTimeBy(1_000L)
            runCurrent()

            val updated = (viewModel.uiState.value as DeviceInfoState.Success).deviceInfo
            assertEquals("2024-01-15 10:30:01", updated.deviceTime)
            assertEquals("2h 15m 31s", updated.timeSinceReboot)
            assertEquals(84, updated.batteryLevel)
            assertEquals(true, updated.isCharging)

            // Simulate app backgrounding (collectAsStateWithLifecycle stops collecting)
            collector.cancel()
            runCurrent()

            // Advance through the 5_000ms WhileSubscribed stopTimeoutMillis window
            advanceTimeBy(5_000L)
            runCurrent()

            clearMocks(repository, answers = false, recordedCalls = true)

            // Advancing another 10 seconds in background must perform ZERO periodic polling calls
            advanceTimeBy(10_000L)
            runCurrent()
            verify(exactly = 0) { repository.getCurrentDeviceTime() }
            verify(exactly = 0) { repository.getTimeSinceReboot() }
            verify(exactly = 0) { repository.getBatteryLevel() }
            verify(exactly = 0) { repository.isCharging() }
        }

    @Test
    fun `periodic updates remain eligible when phone permission is denied`() = runTest {
        val (viewModel, _) = createSubscribedViewModel()
        viewModel.onPermissionsResult(false)
        runCurrent()

        val state = viewModel.uiState.value
        assertTrue(state is DeviceInfoState.Success)
        assertTrue((state as DeviceInfoState.Success).permissionState is PermissionState.Denied)
    }

    @Test
    fun `loadDeviceInfo reflects permission state transition from denied to granted`() = runTest {
        val (viewModel, _) = createSubscribedViewModel()
        viewModel.onPermissionsResult(false)
        runCurrent()
        val deniedState = viewModel.uiState.value as DeviceInfoState.Success
        assertTrue(deniedState.permissionState is PermissionState.Denied)

        viewModel.onPermissionsResult(true)
        runCurrent()

        val grantedState = viewModel.uiState.value as DeviceInfoState.Success
        assertTrue(grantedState.permissionState is PermissionState.Granted)
    }

    @Test
    fun `onPermissionsResult triggers full device info reload when permission changes`() = runTest {
        val (viewModel, _) = createSubscribedViewModel()
        val deniedInfo = sampleDeviceInfo.copy(carrierName = "Phone permission denied")
        every { repository.getDeviceInfo() } returns deniedInfo

        viewModel.onPermissionsResult(false)
        runCurrent()
        val deniedState = viewModel.uiState.value as DeviceInfoState.Success
        assertEquals("Phone permission denied", deniedState.deviceInfo.carrierName)

        every { repository.getDeviceInfo() } returns sampleDeviceInfo
        viewModel.onPermissionsResult(true)
        runCurrent()

        val successState = viewModel.uiState.value as DeviceInfoState.Success
        assertTrue(successState.permissionState is PermissionState.Granted)
        assertEquals("T-Mobile", successState.deviceInfo.carrierName)
    }

    @Test
    fun `DeviceInfo contains all expected fields`() = runTest {
        val (viewModel, _) = createSubscribedViewModel()
        viewModel.onPermissionsResult(true)
        runCurrent()

        val state = viewModel.uiState.value as DeviceInfoState.Success
        val info = state.deviceInfo

        assertEquals("Samsung Galaxy S21", info.deviceName)
        assertEquals("Restricted by Android 10+", info.imeiFallback)
        assertEquals("192.168.1.100", info.ipv4Address)
        assertEquals("2001:db8::1", info.ipv6Address)
        assertEquals("255.255.255.0", info.subnetMask)
        assertEquals("192.168.1.1", info.defaultGateway)
        assertEquals("time.android.com", info.ntpServer)
        assertEquals(listOf("8.8.8.8", "8.8.4.4"), info.dnsServers)
        assertEquals("T-Mobile", info.carrierName)
        assertEquals("MyWiFiNetwork", info.wifiSSID)
        assertEquals("14", info.androidVersion)
        assertEquals(34, info.apiLevel)
        assertEquals(85, info.batteryLevel)
        assertEquals(false, info.isCharging)
        assertEquals("Good", info.batteryHealth)
    }

    @Test
    fun `repository exception during load shows error message`() = runTest {
        val (viewModel, _) = createSubscribedViewModel()
        runCurrent()

        every { repository.getDeviceInfo() } throws SecurityException("Permission denied")

        viewModel.onPermissionsResult(true)
        runCurrent()

        val state = viewModel.uiState.value
        assertTrue(state is DeviceInfoState.Error)

        val errorState = state as DeviceInfoState.Error
        assertTrue(
            errorState.message.contains("SecurityException") ||
                errorState.message.contains("Failed to gather")
        )
    }

    @Test
    fun `ViewModel initializes with device info load automatically`() = runTest {
        val (viewModel, _) = createSubscribedViewModel()
        runCurrent()

        assertTrue(viewModel.uiState.value is DeviceInfoState.Success)
    }
}
