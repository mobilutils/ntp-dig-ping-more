package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetConfiguration
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetController
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetUiState
import io.github.mobilutils.ntp_dig_ping_more.settings.HistorySettingsSync
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.collectKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** A single entry in the query history list. */
data class NtpHistoryEntry(
    val timestamp: String,   // "yyyy/MM/dd HH:mm:ss"
    val server: String,
    val port: Int,
    val success: Boolean,
    val isIpv6: Boolean = false,
    val forceIpv4: Boolean = false,
)

/**
 * Represents the complete UI state for the NTP checker screen.
 */
data class NtpUiState(
    /** Text field contents. */
    val serverAddress: String = "pool.ntp.org",
    /** NTP port (default 123). */
    val port: String = "123",
    /** Whether a network request is currently in progress. */
    val isLoading: Boolean = false,
    /** The result of the last check, or null if no check has been run yet. */
    val result: NtpResult? = null,
    /** Whether the displayed [result] effectively ran over IPv6. */
    val resultIsIpv6: Boolean = false,
    /** Whether the displayed [result] ran with strict IPv4 resolution forced on an FQDN. */
    val resultIsForcedIpv4: Boolean = false,
    /** Up to 5 most recent distinct (server, port, isIpv6, forceIpv4) queries, newest first. */
    val history: List<NtpHistoryEntry> = emptyList(),
)

/**
 * ViewModel for the NTP checker.
 *
 * Survives configuration changes (rotation, etc.) and automatically cancels
 * any in-flight coroutine when [onCleared] is called.
 *
 * History is loaded from [NtpHistoryStore] on construction and saved after
 * every query, making it survive app kill and device reboots.
 */
class SimpleNtpViewModel(
    private val repository: NtpRepository = NtpRepository(),
    private val historyStore: NtpHistoryStore,
    private val settingsRepository: SettingsRepository,
    private val managedConfigRepository: ManagedConfigRepository? = null,
    private val presetRepository: PresetRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NtpUiState())
    val uiState: StateFlow<NtpUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<UiText> = _snackbarEvents.asSharedFlow()

    /** Reference to the currently running check job so we can cancel it. */
    private var checkJob: Job? = null

    val presetController: ToolPresetController = ToolPresetController(
        feature = PresetFeature.NTP,
        presetRepository = presetRepository,
        scope = viewModelScope,
        currentConfigProvider = ::currentPresetConfiguration,
        applyConfig = ::applyPresetConfig,
        notifyUser = { _snackbarEvents.tryEmit(it) },
    )
    val presetUiState: StateFlow<ToolPresetUiState> = presetController.uiState

    init {
        // Restore persisted history as soon as the ViewModel is created.
        viewModelScope.launch {
            historyStore.historyFlow.collect { savedHistory ->
                _uiState.update { it.copy(history = savedHistory) }
            }
        }
        // Apply MDM defaults if a ManagedConfigRepository is available (without overriding active presets).
        managedConfigRepository?.let { repo ->
            viewModelScope.launch {
                presetRepository?.awaitReadyForMdmDefaults()
                repo.collectKey(viewModelScope, { it.ntpServer }) { newServer ->
                    val validated = HostValidator.validateTargetHost(newServer).getOrElse { err ->
                        io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.w(
                            io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.MDM,
                            "Ignoring invalid MDM ntp_default_server: ${err.message}",
                        )
                        return@collectKey
                    }
                    if (!presetController.hasActiveSelection) {
                        _uiState.update { current ->
                            if (validated != current.serverAddress) current.copy(serverAddress = validated) else current
                        }
                    }
                }
                repo.collectKey(viewModelScope, { it.ntpPort }) { newPort ->
                    if (!presetController.hasActiveSelection) {
                        _uiState.update { current ->
                            if (newPort != current.port) current.copy(port = newPort) else current
                        }
                    }
                }
            }
        }
    }

    fun currentPresetConfiguration(): PresetConfiguration =
        NtpPresetConfig(
            server = _uiState.value.serverAddress.trim(),
            port = _uiState.value.port.toIntOrNull()?.takeIf { it in 1..65535 } ?: 123,
        )

    private fun applyPresetConfig(config: PresetConfiguration) {
        if (config !is NtpPresetConfig) return
        _uiState.update {
            it.copy(
                serverAddress = config.server,
                port = config.port.toString(),
                result = null,
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        managedConfigRepository?.unregister()
    }

    /** Called whenever the user edits the server address text field. */
    fun onServerAddressChange(newValue: String) {
        _uiState.value = _uiState.value.copy(serverAddress = newValue, result = null)
        presetController.onFormChanged()
    }

    /**
     * Applies optional route navigation arguments (`?target={target}&autoRun={autoRun}`)
     * after initial preset/MDM hydration completes.
     */
    fun applyNavigationTarget(target: String?, autoRun: Boolean) {
        val clean = target?.trim()?.takeIf { it.isNotEmpty() }
        if (clean == null && !autoRun) return
        viewModelScope.launch {
            presetController.awaitInitialHydration()
            presetRepository?.awaitReadyForMdmDefaults()
            yield()
            if (clean != null) {
                val split = NtpTargetSplitter.split(clean, _uiState.value.port)
                if (split.host.isNotEmpty()) {
                    onServerAddressChange(split.host)
                }
                if (split.port != _uiState.value.port) {
                    onPortChange(split.port)
                }
            }
            if (autoRun) {
                checkReachability()
            }
        }
    }

    /** Called whenever the user edits the port text field. */
    fun onPortChange(newValue: String) {
        // Accept only digits and cap at 5 chars (max port 65535).
        val filtered = newValue.filter { it.isDigit() }.take(5)
        _uiState.value = _uiState.value.copy(port = filtered, result = null)
        presetController.onFormChanged()
    }

    /**
     * Starts an NTP reachability check against the current [NtpUiState.serverAddress].
     *
     * If a check is already running it is cancelled before the new one starts.
     */
    fun checkReachability() {
        checkReachability(replayEntry = null)
    }

    private fun checkReachability(replayEntry: NtpHistoryEntry?) {
        val rawHost = _uiState.value.serverAddress
        if (rawHost.isBlank()) return
        val host = HostValidator.validateTargetHost(rawHost).getOrElse { err ->
            val hv = err as? HostValidationException
            val msg = err.message ?: "Invalid host"
            io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.e(
                io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.NTP,
                "NTP rejected invalid host: $msg",
            )
            checkJob?.cancel()
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                result = NtpResult.Error(msg, hv?.let(HostValidator::toUiText)),
                resultIsIpv6 = false,
                resultIsForcedIpv4 = false,
            )
            return
        }
        val port = _uiState.value.port.toIntOrNull()?.takeIf { it in 1..65535 } ?: 123

        // Cancel any previous in-flight request.
        checkJob?.cancel()

        _uiState.value = _uiState.value.copy(
            isLoading = true,
            result = null,
            resultIsIpv6 = false,
            resultIsForcedIpv4 = false,
        )

        checkJob = viewModelScope.launch {
            if (replayEntry != null) {
                HistorySettingsSync.syncForReplay(
                    settingsRepository = settingsRepository,
                    hostOrUrl = replayEntry.server,
                    wantIpv6 = replayEntry.isIpv6,
                    wantForceIpv4 = replayEntry.forceIpv4,
                )?.let { _snackbarEvents.tryEmit(it) }
            }

            val timeoutMs = SettingsRepository.resolveTimeoutMs(settingsRepository)
            val globalFamily = SettingsRepository.resolveDnsAddressFamily(settingsRepository)
            val targetFamily = if (replayEntry != null) {
                globalFamily
            } else {
                presetController.effectiveAddressFamily(globalFamily)
            }
            val effectiveIpv6 = DnsResolutionHelper.isEffectiveIpv6(host, targetFamily)
            val effectiveForcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, targetFamily)
            val result = try {
                withTimeout(timeoutMs) {
                    withContext(DnsTimeoutBudget(timeoutMs)) {
                        repository.query(host, port, targetFamily, timeoutMs)
                    }
                }
            } catch (_: TimeoutCancellationException) {
                NtpResult.Timeout(host)
            }

            // Record history AFTER the result is known so we can stamp success/failure.
            val timestamp = LocalDateTime.now()
                .format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))
            val newEntry = NtpHistoryEntry(
                timestamp = timestamp,
                server = host,
                port = port,
                success = result is NtpResult.Success,
                isIpv6 = effectiveIpv6,
                forceIpv4 = effectiveForcedIpv4,
            )
            val updatedHistory = (listOf(newEntry) + _uiState.value.history
                .filter {
                    it.server != host ||
                        it.port != port ||
                        it.isIpv6 != effectiveIpv6 ||
                        it.forceIpv4 != effectiveForcedIpv4
                })
                .take(5)

            _uiState.value = _uiState.value.copy(
                isLoading = false,
                result = result,
                resultIsIpv6 = effectiveIpv6,
                resultIsForcedIpv4 = effectiveForcedIpv4,
                history = updatedHistory,
            )

            // Persist the updated history.
            historyStore.save(updatedHistory)
        }
    }

    /** Cancels any in-flight NTP check without recording a history entry. */
    fun cancelCheck() {
        checkJob?.cancel()
        checkJob = null
        _uiState.update { it.copy(isLoading = false) }
    }

    /** Clears all persisted NTP query history entries. */
    fun clearHistory() {
        _uiState.update { it.copy(history = emptyList()) }
        viewModelScope.launch { historyStore.save(emptyList()) }
    }

    /** Populates server/port fields from a history entry, syncs global IPv6 if needed, and runs a check. */
    fun selectHistoryEntry(entry: NtpHistoryEntry) {
        _uiState.value = _uiState.value.copy(
            serverAddress = entry.server,
            port = entry.port.toString(),
            result = null,
        )
        presetController.onFormChanged()
        checkReachability(replayEntry = entry)
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    companion object {
        /** Creates a factory that supplies [NtpHistoryStore] via [context]. */
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    return SimpleNtpViewModel(
                        repository = NtpRepository(container.hostResolver),
                        historyStore = container.historyStores.ntp,
                        settingsRepository = container.settingsRepository,
                        managedConfigRepository = container.managedConfigRepository,
                        presetRepository = container.presetRepository,
                    ) as T
                }
            }
    }
}
