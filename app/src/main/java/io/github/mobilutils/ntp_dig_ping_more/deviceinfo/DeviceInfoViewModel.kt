package io.github.mobilutils.ntp_dig_ping_more.deviceinfo

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel for the Device Info screen.
 *
 * Exposes a lifecycle-aware [StateFlow<DeviceInfoState>] that the Composable UI collects via
 * `collectAsStateWithLifecycle()`.
 * Handles:
 *   - Off-main-thread device info fetch on init and permission/refresh changes
 *   - 1-second periodic updates for time/battery fields driven by [SharingStarted.WhileSubscribed]
 *     (halting within 5 seconds of backgrounding)
 *   - Permission state tracking
 */
class DeviceInfoViewModel(
    private val repository: SystemInfoRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private data class PeriodicSnapshot(
        val deviceTime: String,
        val timeSinceReboot: String,
        val batteryLevel: Int?,
        val isCharging: Boolean?,
    )

    private val _baseState = MutableStateFlow<DeviceInfoState>(DeviceInfoState.Loading)

    /** Whether all required permissions have been granted. */
    private var permissionsGranted = true

    private var loadJob: Job? = null

    private val periodicTicker = flow {
        refreshPeriodicFields()
        emit(Unit)
        while (currentCoroutineContext().isActive) {
            delay(PERIODIC_UPDATE_INTERVAL_MS)
            refreshPeriodicFields()
            emit(Unit)
        }
    }

    val uiState: StateFlow<DeviceInfoState> = combine(_baseState, periodicTicker) { state, _ ->
        state
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = DeviceInfoState.Loading,
    )

    init {
        loadDeviceInfo()
    }

    /**
     * Called by the UI layer when permission results are known.
     * Refuses never block the screen: device info is always loaded, with inline
     * comments shown in place of telephony values when [granted] is false.
     */
    fun onPermissionsResult(granted: Boolean) {
        permissionsGranted = granted
        loadDeviceInfo()
    }

    /**
     * Loads all device information once via the repository on [ioDispatcher]
     * to avoid blocking the main thread.
     */
    private fun loadDeviceInfo() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                _baseState.value = DeviceInfoState.Loading
                val grantedSnapshot = permissionsGranted
                val deviceInfo = withContext(ioDispatcher) {
                    repository.getDeviceInfo()
                }
                _baseState.value = DeviceInfoState.Success(
                    deviceInfo = deviceInfo,
                    permissionState = if (grantedSnapshot)
                        PermissionState.Granted
                    else
                        PermissionState.Denied,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _baseState.value = DeviceInfoState.Error(
                    message = "Failed to gather device information: ${e.localizedMessage}"
                )
            }
        }
    }

    /**
     * Refreshes time-sensitive and battery fields on [ioDispatcher] without performing
     * a full repository reload.
     */
    private suspend fun refreshPeriodicFields() {
        if (_baseState.value !is DeviceInfoState.Success) return
        val snapshot = withContext(ioDispatcher) {
            PeriodicSnapshot(
                deviceTime = repository.getCurrentDeviceTime(),
                timeSinceReboot = repository.getTimeSinceReboot(),
                batteryLevel = repository.getBatteryLevel(),
                isCharging = repository.isCharging(),
            )
        }
        val latestState = _baseState.value
        if (latestState is DeviceInfoState.Success) {
            val currentInfo = latestState.deviceInfo
            if (currentInfo.deviceTime != snapshot.deviceTime ||
                currentInfo.timeSinceReboot != snapshot.timeSinceReboot ||
                currentInfo.batteryLevel != snapshot.batteryLevel ||
                currentInfo.isCharging != snapshot.isCharging
            ) {
                val updatedInfo = currentInfo.copy(
                    deviceTime = snapshot.deviceTime,
                    timeSinceReboot = snapshot.timeSinceReboot,
                    batteryLevel = snapshot.batteryLevel,
                    isCharging = snapshot.isCharging,
                )
                _baseState.value = latestState.copy(deviceInfo = updatedInfo)
            }
        }
    }

    /**
     * Factory for creating [DeviceInfoViewModel] with a [SystemInfoRepository].
     */
    companion object {
        internal const val PERIODIC_UPDATE_INTERVAL_MS = 1_000L
        internal const val STOP_TIMEOUT_MS = 5_000L

        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    DeviceInfoViewModel(
                        repository = SystemInfoRepository(context.applicationContext)
                    ) as T
            }
    }
}
