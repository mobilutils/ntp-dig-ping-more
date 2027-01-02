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
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextMdmLocks
import io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictTone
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
import kotlin.math.abs

/** Display-only verdict thresholds for NTP clock offset classification. */
object NtpVerdictThresholds {
    const val IN_SYNC_MS = 50L
    const val MINOR_DRIFT_MS = 500L
    const val KERBEROS_ALERT_MS = 300_000L // ±5 minutes
}

/**
 * RFC 5905 sign convention (`offset = ((T2 - T1) + (T3 - T4)) / 2`):
 * negative offset means the device clock is **ahead** of the server;
 * positive offset means the device clock is **behind** the server.
 */
enum class NtpOffsetDirection {
    AHEAD,
    BEHIND,
    SYNCED,
}

enum class NtpDriftTier {
    IN_SYNC,
    MINOR_DRIFT,
    DRIFT,
    KERBEROS_ALERT,
}

enum class NtpResultTab {
    PACKET,
    EXCHANGE,
    RAW,
}

data class NtpVerdictClassification(
    val direction: NtpOffsetDirection,
    val tier: NtpDriftTier,
    val absOffsetMs: Long,
    val isUnsynchronized: Boolean,
    val hasLeapAlarm: Boolean,
    val isKissOfDeath: Boolean,
) {
    val cardTone: VerdictTone
        get() = when {
            tier == NtpDriftTier.KERBEROS_ALERT -> VerdictTone.ERROR
            isUnsynchronized || hasLeapAlarm || isKissOfDeath -> VerdictTone.WARNING
            else -> VerdictTone.SUCCESS
        }
}

fun classifyNtpOffsetDirection(offsetMs: Long): NtpOffsetDirection = when {
    offsetMs < 0L -> NtpOffsetDirection.AHEAD
    offsetMs > 0L -> NtpOffsetDirection.BEHIND
    else -> NtpOffsetDirection.SYNCED
}

fun classifyNtpDriftTier(offsetMs: Long): NtpDriftTier {
    val absMs = if (offsetMs == Long.MIN_VALUE) Long.MAX_VALUE else abs(offsetMs)
    return when {
        absMs >= NtpVerdictThresholds.KERBEROS_ALERT_MS -> NtpDriftTier.KERBEROS_ALERT
        absMs <= NtpVerdictThresholds.IN_SYNC_MS -> NtpDriftTier.IN_SYNC
        absMs <= NtpVerdictThresholds.MINOR_DRIFT_MS -> NtpDriftTier.MINOR_DRIFT
        else -> NtpDriftTier.DRIFT
    }
}

fun classifyNtpSuccess(result: NtpResult.Success): NtpVerdictClassification {
    val absMs = if (result.offsetMs == Long.MIN_VALUE) Long.MAX_VALUE else abs(result.offsetMs)
    val details = result.packetDetails
    return NtpVerdictClassification(
        direction = classifyNtpOffsetDirection(result.offsetMs),
        tier = classifyNtpDriftTier(result.offsetMs),
        absOffsetMs = absMs,
        isUnsynchronized = details != null && details.stratum >= 16,
        hasLeapAlarm = details != null && details.leapIndicator == 3,
        isKissOfDeath = details != null && details.stratum == 0 && details.referenceIdString.isNotBlank(),
    )
}

/** Formats the raw diagnostic output block matching Bulk `ntp` style. */
fun buildNtpRawOutput(
    command: String,
    host: String,
    port: Int,
    timeoutSec: Int,
    dnsLabel: String,
    result: NtpResult,
): String = buildString {
    appendLine("$ $command")
    when (result) {
        is NtpResult.Success -> {
            val ip = result.resolvedIp?.takeIf { it.isNotBlank() }
            if (ip != null) {
                appendLine("Resolved $host -> $ip via $dnsLabel")
            }
            appendLine("Sending NTP request (UDP $port) · timeout $timeoutSec s")
            appendLine(
                "NTP $host:$port${ip?.let { " ($it)" }.orEmpty()} offset=${result.offsetMs}ms delay=${result.delayMs}ms",
            )
            appendLine("status:           Reachable")
            appendLine("server_time:      ${result.serverTime}")
            appendLine("clock_offset_ms:  ${result.offsetMs}")
            appendLine("rtt_ms:           ${result.delayMs}")
            if (ip != null) appendLine("resolved_ip:      $ip")
            result.packetDetails?.let { d ->
                appendLine("stratum:          ${d.stratum}")
                if (d.referenceIdString.isNotBlank()) {
                    appendLine("ref_id:           ${d.referenceIdString}")
                }
                appendLine("leap_indicator:   ${d.leapIndicator}")
                appendLine("version:          NTPv${d.version}")
                appendLine("mode:             ${d.modeName}")
                appendLine("poll_interval_s:  ${d.pollIntervalSec}")
                appendLine("precision_exp:    ${d.precisionExp}")
                appendLine("root_delay_ms:    ${"%.2f".format(java.util.Locale.US, d.rootDelayMs)}")
                appendLine("root_disp_ms:     ${"%.2f".format(java.util.Locale.US, d.rootDispersionMs)}")
            }
        }
        is NtpResult.Timeout -> {
            appendLine("Sending NTP request (UDP $port) · timeout $timeoutSec s")
            appendLine("NTP $host:$port timed out")
        }
        is NtpResult.DnsFailure -> {
            appendLine("Resolver: $dnsLabel")
            val msg = result.detail ?: when {
                result.noAaaaRecord -> "No AAAA record found for \"${result.host}\""
                result.noARecord -> "No A record found for \"${result.host}\""
                else -> "Cannot resolve \"${result.host}\""
            }
            appendLine("NTP $host:$port failed: $msg")
        }
        is NtpResult.NoNetwork -> {
            appendLine("NTP no network: Network is unreachable")
        }
        is NtpResult.Error -> {
            appendLine("NTP $host:$port error: ${result.message}")
        }
    }
}.trimEnd()

private fun toAddressFamily(ipv6Enabled: Boolean, ipv4Enabled: Boolean): DnsAddressFamily = when {
    ipv6Enabled -> DnsAddressFamily.IPV6_ONLY
    ipv4Enabled -> DnsAddressFamily.IPV4_ONLY
    else -> DnsAddressFamily.SYSTEM
}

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
    /** Target host captured when [result] was executed. */
    val resultHost: String = "",
    /** UDP port captured when [result] was executed. */
    val resultPort: Int = 123,
    /** Timeout in seconds captured when [result] was executed. */
    val resultTimeoutSec: Int = 5,
    /** Effective custom DNS server captured when [result] was executed (blank = system DNS). */
    val resultDnsServer: String = "",
    /** Effective DNS address family captured when [result] was executed. */
    val resultAddressFamily: DnsAddressFamily = DnsAddressFamily.SYSTEM,
    /** Whether the displayed [result] effectively ran over IPv6. */
    val resultIsIpv6: Boolean = false,
    /** Whether the displayed [result] ran with strict IPv4 resolution forced on an FQDN. */
    val resultIsForcedIpv4: Boolean = false,
    /** Current global timeout setting in seconds for live preview. */
    val configuredTimeoutSec: Int = 5,
    /** Current global custom DNS server for live preview (blank = system DNS). */
    val configuredCustomDns: String = "",
    /** Current global DNS address family for live preview. */
    val configuredAddressFamily: DnsAddressFamily = DnsAddressFamily.SYSTEM,
    /** Whether DNS address family is locked by MDM. */
    val isDnsFamilyMdmLocked: Boolean = false,
    /** Monotonically increasing counter bumped on each completed run for auto-scroll & tab reset. */
    val lastRunId: Int = 0,
    /** Up to 5 most recent distinct (server, port, isIpv6, forceIpv4) queries, newest first. */
    val history: List<NtpHistoryEntry> = emptyList(),
) {
    /** Validated UDP port in `1..65535`, falling back to RFC 5905 default `123`. */
    val effectivePort: Int
        get() = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: 123

    /** Live Bulk-compatible pseudo-command preview matching `BulkDnsNtpRunner` syntax. */
    val pseudoCommand: String
        get() = formatNtpCommand(
            host = serverAddress.trim(),
            port = effectivePort,
            family = configuredAddressFamily,
            customDns = configuredCustomDns.ifBlank { null },
            timeoutSec = configuredTimeoutSec,
        )
}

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

    private var ipv6EnabledSetting: Boolean = false
    private var ipv4EnabledSetting: Boolean = false

    init {
        // Restore persisted history as soon as the ViewModel is created.
        viewModelScope.launch {
            historyStore.historyFlow.collect { savedHistory ->
                _uiState.update { it.copy(history = savedHistory) }
            }
        }
        // Keep live command preview synced with global network settings.
        viewModelScope.launch {
            runCatching {
                settingsRepository.timeoutSecondsFlow.collect { seconds ->
                    _uiState.update { it.copy(configuredTimeoutSec = seconds.coerceAtLeast(1)) }
                }
            }
        }
        viewModelScope.launch {
            runCatching {
                settingsRepository.effectiveDnsServerFlow.collect { dns ->
                    _uiState.update { it.copy(configuredCustomDns = dns.trim()) }
                }
            }
        }
        viewModelScope.launch {
            runCatching {
                settingsRepository.ipv6DnsResolutionFlow.collect { ipv6 ->
                    ipv6EnabledSetting = ipv6
                    _uiState.update {
                        it.copy(
                            configuredAddressFamily = toAddressFamily(
                                ipv6Enabled = ipv6EnabledSetting,
                                ipv4Enabled = ipv4EnabledSetting,
                            ),
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            runCatching {
                settingsRepository.ipv4DnsResolutionFlow.collect { ipv4 ->
                    ipv4EnabledSetting = ipv4
                    _uiState.update {
                        it.copy(
                            configuredAddressFamily = toAddressFamily(
                                ipv6Enabled = ipv6EnabledSetting,
                                ipv4Enabled = ipv4EnabledSetting,
                            ),
                        )
                    }
                }
            }
        }
        // Apply MDM defaults if a ManagedConfigRepository is available (without overriding active presets).
        managedConfigRepository?.let { repo ->
            viewModelScope.launch {
                repo.configFlow.collect { config ->
                    _uiState.update {
                        it.copy(isDnsFamilyMdmLocked = ContextMdmLocks.from(config).dnsFamilyLocked)
                    }
                }
            }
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
            port = _uiState.value.effectivePort,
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

    /** Called whenever the user edits or pastes into the server address text field. */
    fun onServerAddressChange(newValue: String) {
        val trimmed = newValue.trim()
        val looksLikeSplittable = trimmed.startsWith("ntp://", ignoreCase = true) ||
            (trimmed.startsWith("[") && trimmed.contains("]")) ||
            (trimmed.count { it == ':' } == 1 &&
                trimmed.substringAfter(':').isNotEmpty() &&
                trimmed.substringAfter(':').all { it.isDigit() })
        val currentPort = _uiState.value.port
        val (nextHost, nextPort) = if (looksLikeSplittable) {
            val split = NtpTargetSplitter.split(trimmed, currentPort)
            val cleanPort = split.port.filter { it.isDigit() }.take(5).ifEmpty { currentPort }
            split.host to cleanPort
        } else {
            newValue to currentPort
        }
        _uiState.update {
            it.copy(
                serverAddress = nextHost,
                port = nextPort,
                result = null,
            )
        }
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
                val cleanPort = split.port.filter { it.isDigit() }.take(5)
                if (cleanPort.isNotEmpty() && cleanPort != _uiState.value.port) {
                    onPortChange(cleanPort)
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
        _uiState.update { it.copy(port = filtered, result = null) }
        presetController.onFormChanged()
    }

    /** One-tap failure recovery: resets UDP port to default `123` and retries immediately. */
    fun resetPortToDefaultAndRetry() {
        _uiState.update { it.copy(port = "123", result = null) }
        presetController.onFormChanged()
        checkReachability()
    }

    /** One-tap failure recovery: switches global DNS address family and retries immediately. */
    fun switchDnsFamilyAndRetry(targetFamily: DnsAddressFamily) {
        if (_uiState.value.isDnsFamilyMdmLocked) return
        viewModelScope.launch {
            when (targetFamily) {
                DnsAddressFamily.IPV4_ONLY -> {
                    settingsRepository.updateIpv4DnsResolution(true)
                    settingsRepository.updateIpv6DnsResolution(false)
                }
                DnsAddressFamily.IPV6_ONLY -> {
                    settingsRepository.updateIpv6DnsResolution(true)
                    settingsRepository.updateIpv4DnsResolution(false)
                }
                DnsAddressFamily.SYSTEM -> {
                    settingsRepository.updateIpv4DnsResolution(false)
                    settingsRepository.updateIpv6DnsResolution(false)
                }
            }
            ipv4EnabledSetting = targetFamily == DnsAddressFamily.IPV4_ONLY
            ipv6EnabledSetting = targetFamily == DnsAddressFamily.IPV6_ONLY
            _uiState.update { it.copy(configuredAddressFamily = targetFamily) }
            checkReachability()
        }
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
            _uiState.update { current ->
                current.copy(
                    isLoading = false,
                    result = NtpResult.Error(msg, hv?.let(HostValidator::toUiText)),
                    resultHost = rawHost.trim(),
                    resultPort = current.effectivePort,
                    resultIsIpv6 = false,
                    resultIsForcedIpv4 = false,
                    lastRunId = current.lastRunId + 1,
                )
            }
            return
        }
        val port = _uiState.value.effectivePort

        // Cancel any previous in-flight request.
        checkJob?.cancel()

        _uiState.update {
            it.copy(
                isLoading = true,
                result = null,
                resultHost = host,
                resultPort = port,
                resultIsIpv6 = false,
                resultIsForcedIpv4 = false,
            )
        }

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
            val timeoutSec = (timeoutMs / 1000L).toInt().coerceAtLeast(1)
            val effectiveDns = runCatching {
                settingsRepository.effectiveDnsServerFlow.first().trim()
            }.getOrDefault("")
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

            _uiState.update { current ->
                current.copy(
                    isLoading = false,
                    result = result,
                    resultHost = host,
                    resultPort = port,
                    resultTimeoutSec = timeoutSec,
                    resultDnsServer = effectiveDns,
                    resultAddressFamily = targetFamily,
                    resultIsIpv6 = effectiveIpv6,
                    resultIsForcedIpv4 = effectiveForcedIpv4,
                    lastRunId = current.lastRunId + 1,
                    history = updatedHistory,
                )
            }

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
