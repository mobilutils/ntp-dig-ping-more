package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetConfiguration
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetController
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetUiState
import io.github.mobilutils.ntp_dig_ping_more.presets.TraceroutePresetConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.HistorySettingsSync
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import io.github.mobilutils.ntp_dig_ping_more.navigation.ToolsSearchIndex
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * UI state for the Traceroute screen.
 */
data class TracerouteUiState(
    val host: String = "",
    val maxHopsInput: String = "",
    val isRunning: Boolean = false,
    val outputLines: List<String> = emptyList(),
    val history: List<TracerouteHistoryEntry> = emptyList(),
    /** Whether the current/last traceroute effectively targeted IPv6. */
    val isIpv6: Boolean = false,
    /** Whether the current/last traceroute forced IPv4 A-record resolution on an FQDN. */
    val isForcedIpv4: Boolean = false,
    /** Header line resolved by the UI so it can be localised. */
    val headerLine: UiText? = null,
    /** Set when a custom DNS server resolved the FQDN before probing hops. */
    val dnsTraceLine: UiText? = null,
    /** Set when the run timed out; resolved to a string by the UI layer. */
    val timeoutMessage: UiText? = null,
    /** Set when DNS / IPv6 pre-resolution fails before probing hops; rendered in error red. */
    val errorMessage: UiText? = null,
) {
    val isMaxHopsInvalid: Boolean
        get() {
            val trimmed = maxHopsInput.trim()
            if (trimmed.isEmpty()) return false
            val parsed = trimmed.toIntOrNull()
            return parsed == null || parsed !in TraceroutePresetConfig.MIN_MAX_HOPS..TraceroutePresetConfig.MAX_MAX_HOPS
        }
}

/**
 * ViewModel for the Traceroute screen.
 *
 * Since Android devices typically don't have a `traceroute` binary, this
 * implements traceroute by probing with `ping -c 1 -t <TTL> -W 2 <host>`
 * for TTL = 1, 2, … up to 30.  For each TTL:
 *
 *  - An intermediate router receiving a packet with TTL=1 sends back an
 *    ICMP "Time to live exceeded" — ping prints "From <router-ip> … Time to
 *    live exceeded".  We capture that IP as the hop.
 *  - If the destination itself replies, we've reached the end.
 *  - If neither, the hop timed out ("* * *").
 *
 * Status logic:
 *  - ALL_SUCCESS → destination reached (at least one hop replied)
 *  - PARTIAL     → some hops replied but destination not reached / stopped early
 *  - ALL_FAILED  → no hop replied at all
 */
class TracerouteViewModel(
    private val historyStore: TracerouteHistoryStore,
    private val settingsRepository: SettingsRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val hostResolver: HostResolver = AndroidHostResolver(),
    private val presetRepository: PresetRepository? = null,
    private val tracerouteRepository: TracerouteRepository = TracerouteRepository(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(TracerouteUiState())
    val uiState: StateFlow<TracerouteUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<UiText> = _snackbarEvents.asSharedFlow()

    private var traceJob: Job? = null
    private var activeRunIpv6: Boolean = false
    private var activeRunForcedIpv4: Boolean = false
    private var activeRunMaxHops: Int = TraceroutePresetConfig.DEFAULT_MAX_HOPS

    val presetController: ToolPresetController = ToolPresetController(
        feature = PresetFeature.TRACEROUTE,
        presetRepository = presetRepository,
        scope = viewModelScope,
        currentConfigProvider = ::currentPresetConfiguration,
        applyConfig = ::applyPresetConfig,
        notifyUser = { _snackbarEvents.tryEmit(it) },
    )
    val presetUiState: StateFlow<ToolPresetUiState> = presetController.uiState

    // Hop probing delegates to tracerouteRepository

    init {
        viewModelScope.launch {
            historyStore.historyFlow.collect { saved ->
                _uiState.value = _uiState.value.copy(history = saved.take(5))
            }
        }
    }

    private fun parseMaxHopsForPreset(): Int? {
        val trimmed = _uiState.value.maxHopsInput.trim()
        if (trimmed.isEmpty()) return null
        val parsed = trimmed.toIntOrNull() ?: return -1
        return if (parsed == TraceroutePresetConfig.DEFAULT_MAX_HOPS) null else parsed
    }

    fun currentPresetConfiguration(): PresetConfiguration =
        TraceroutePresetConfig(
            target = _uiState.value.host.trim(),
            maxHops = parseMaxHopsForPreset(),
        )

    private fun applyPresetConfig(config: PresetConfiguration) {
        if (config !is TraceroutePresetConfig) return
        _uiState.value = _uiState.value.copy(
            host = config.target,
            maxHopsInput = config.normalizedMaxHops()?.toString() ?: "",
        )
    }

    fun onHostChange(value: String) {
        _uiState.value = _uiState.value.copy(host = value)
        presetController.onFormChanged()
    }

    fun applyNavigationTarget(target: String?, autoRun: Boolean) {
        val clean = target?.trim()?.takeIf { it.isNotEmpty() }
        if (clean == null && !autoRun) return
        viewModelScope.launch {
            presetController.awaitInitialHydration()
            yield()
            if (clean != null) {
                val host = ToolsSearchIndex.detectTarget(clean)?.host ?: clean
                onHostChange(host)
            }
            if (autoRun) {
                startTraceroute()
            }
        }
    }

    fun onMaxHopsChange(value: String) {
        if (value.all { it.isDigit() } && value.length <= 3) {
            _uiState.value = _uiState.value.copy(maxHopsInput = value)
            presetController.onFormChanged()
        }
    }

    fun startTraceroute() {
        startTraceroute(replayEntry = null)
    }

    private fun startTraceroute(replayEntry: TracerouteHistoryEntry?) {
        val rawHost = _uiState.value.host
        if (rawHost.isBlank() || _uiState.value.isRunning) return
        val host = HostValidator.validateTargetHost(rawHost).getOrElse { err ->
            val hv = err as? HostValidationException
            val msg = err.message ?: "Invalid host"
            AppLogger.e(LogCategory.TRACEROUTE, "Traceroute rejected invalid host: $msg")
            _uiState.value = _uiState.value.copy(
                isRunning = false,
                outputLines = emptyList(),
                headerLine = null,
                dnsTraceLine = null,
                timeoutMessage = null,
                errorMessage = hv?.let(HostValidator::toUiText) ?: UiText.Plain(msg),
            )
            return
        }

        val effectiveMaxHops = if (replayEntry != null) {
            replayEntry.maxHops.coerceIn(
                TraceroutePresetConfig.MIN_MAX_HOPS,
                TraceroutePresetConfig.MAX_MAX_HOPS,
            )
        } else {
            val trimmedHops = _uiState.value.maxHopsInput.trim()
            if (trimmedHops.isEmpty()) {
                TraceroutePresetConfig.DEFAULT_MAX_HOPS
            } else {
                val parsed = trimmedHops.toIntOrNull()
                if (parsed == null || parsed !in TraceroutePresetConfig.MIN_MAX_HOPS..TraceroutePresetConfig.MAX_MAX_HOPS) {
                    _uiState.value = _uiState.value.copy(
                        outputLines = emptyList(),
                        headerLine = null,
                        timeoutMessage = null,
                        errorMessage = UiText.Res(R.string.traceroute_error_invalid_max_hops),
                    )
                    return
                }
                parsed
            }
        }

        activeRunIpv6 = replayEntry?.isIpv6 ?: DnsResolutionHelper.isEffectiveIpv6(host, false)
        activeRunForcedIpv4 = replayEntry?.forceIpv4 ?: false
        activeRunMaxHops = effectiveMaxHops
        _uiState.value = _uiState.value.copy(
            isRunning   = true,
            outputLines = emptyList(),
            isIpv6      = activeRunIpv6,
            isForcedIpv4 = activeRunForcedIpv4,
            headerLine  = null,
            dnsTraceLine = null,
            timeoutMessage = null,
            errorMessage = null,
        )

        traceJob = viewModelScope.launch {
            if (replayEntry != null) {
                HistorySettingsSync.syncForReplay(
                    settingsRepository = settingsRepository,
                    hostOrUrl = replayEntry.host,
                    wantIpv6 = replayEntry.isIpv6,
                    wantForceIpv4 = replayEntry.forceIpv4,
                )?.let { _snackbarEvents.tryEmit(it) }
            }

            // Signal the header line via UiText so the UI can localise it.
            _uiState.value = _uiState.value.copy(
                headerLine = UiText.Res(R.string.traceroute_header_line, listOf(host, effectiveMaxHops)),
            )

            val timeoutMs = settingsRepository.timeoutSecondsFlow.first() * 1000L
            val globalFamily = SettingsRepository.resolveDnsAddressFamily(settingsRepository)
            val targetFamily = if (replayEntry != null) {
                globalFamily
            } else {
                presetController.effectiveAddressFamily(globalFamily)
            }
            val effectiveIpv6 = DnsResolutionHelper.isEffectiveIpv6(host, targetFamily)
            val effectiveForcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, targetFamily)
            activeRunIpv6 = effectiveIpv6
            activeRunForcedIpv4 = effectiveForcedIpv4
            _uiState.value = _uiState.value.copy(
                isIpv6 = effectiveIpv6,
                isForcedIpv4 = effectiveForcedIpv4,
            )

            val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
            val activeDnsServer = hostResolver.safeActiveDnsServer()
            val resolvedTarget: InetAddress? = if (targetFamily != DnsAddressFamily.SYSTEM || literalAddr != null || activeDnsServer != null) {
                try {
                    withContext(ioDispatcher + DnsTimeoutBudget(timeoutMs)) {
                        hostResolver.resolve(host, targetFamily)
                    }
                } catch (e: NoIpv6NetworkException) {
                    val msg = e.message ?: "Device has no routable IPv6 address"
                    AppLogger.e(LogCategory.TRACEROUTE, "Traceroute $host failed: $msg")
                    appendLine(msg)
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        errorMessage = UiText.Res(R.string.error_no_device_ipv6),
                    )
                    saveHistory(host, TracerouteStatus.ALL_FAILED, effectiveIpv6, effectiveForcedIpv4, effectiveMaxHops)
                    return@launch
                } catch (e: NoIpv4NetworkException) {
                    val msg = e.message ?: "Device has no routable IPv4 address"
                    AppLogger.e(LogCategory.TRACEROUTE, "Traceroute $host failed: $msg")
                    appendLine(msg)
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        errorMessage = UiText.Res(R.string.error_no_device_ipv4),
                    )
                    saveHistory(host, TracerouteStatus.ALL_FAILED, effectiveIpv6, effectiveForcedIpv4, effectiveMaxHops)
                    return@launch
                } catch (e: NoAaaaRecordException) {
                    val msg = e.message ?: "No AAAA record found for \"${e.host}\""
                    AppLogger.e(LogCategory.TRACEROUTE, "Traceroute $host failed: $msg")
                    appendLine(msg)
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        errorMessage = UiText.Res(R.string.error_no_aaaa_record, listOf(e.host)),
                    )
                    saveHistory(host, TracerouteStatus.ALL_FAILED, effectiveIpv6, effectiveForcedIpv4, effectiveMaxHops)
                    return@launch
                } catch (e: NoARecordException) {
                    val msg = e.message ?: "No A record found for \"${e.host}\""
                    AppLogger.e(LogCategory.TRACEROUTE, "Traceroute $host failed: $msg")
                    appendLine(msg)
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        errorMessage = UiText.Res(R.string.error_no_a_record, listOf(e.host)),
                    )
                    saveHistory(host, TracerouteStatus.ALL_FAILED, effectiveIpv6, effectiveForcedIpv4, effectiveMaxHops)
                    return@launch
                } catch (e: CustomDnsResolutionException) {
                    val msg = e.message ?: "Cannot resolve \"$host\""
                    AppLogger.e(LogCategory.TRACEROUTE, "Traceroute $host failed: $msg")
                    appendLine(msg)
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        errorMessage = UiText.Plain(msg),
                    )
                    saveHistory(host, TracerouteStatus.ALL_FAILED, effectiveIpv6, effectiveForcedIpv4, effectiveMaxHops)
                    return@launch
                } catch (e: UnknownHostException) {
                    AppLogger.e(LogCategory.TRACEROUTE, "Traceroute $host failed: Cannot resolve \"$host\"")
                    appendLine(e.message ?: "Cannot resolve \"$host\"")
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        errorMessage = UiText.Res(R.string.ntp_error_dns_failure, listOf(host)),
                    )
                    saveHistory(host, TracerouteStatus.ALL_FAILED, effectiveIpv6, effectiveForcedIpv4, effectiveMaxHops)
                    return@launch
                }
            } else {
                null
            }
            val pingTarget = resolvedTarget?.hostAddress ?: host
            val isIpv6Target = resolvedTarget is Inet6Address
            if (resolvedTarget?.hostAddress != null && resolvedTarget.hostAddress != host) {
                _uiState.value = _uiState.value.copy(
                    headerLine = UiText.Res(R.string.traceroute_header_line, listOf("$host (${resolvedTarget.hostAddress})", effectiveMaxHops)),
                    dnsTraceLine = if (activeDnsServer != null && literalAddr == null) {
                        UiText.Res(
                            R.string.dns_trace_resolved_via,
                            listOf(host, resolvedTarget.hostAddress!!, activeDnsServer.formatTrace()),
                        )
                    } else {
                        null
                    },
                )
            }

            var reachableHops = 0
            var destinationReached = false

            try {
                withTimeout(timeoutMs) {
                    for (ttl in 1..effectiveMaxHops) {
                        if (!isActive) break

                        val hopResult = withContext(ioDispatcher) {
                            tracerouteRepository.probeHop(pingTarget, ttl, isIpv6Target)
                        }
                        appendLine(hopResult.displayLine)

                        if (hopResult.isReachable) reachableHops++
                        if (hopResult.isDestination) {
                            destinationReached = true
                            break
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                AppLogger.w(LogCategory.TRACEROUTE, "Traceroute $host timed out after ${timeoutMs / 1000}s")
                _uiState.value = _uiState.value.copy(
                    timeoutMessage = UiText.Res(
                        R.string.traceroute_timeout_marker,
                        listOf(timeoutMs / 1000),
                    ),
                )
            }

            val status = when {
                reachableHops == 0 -> TracerouteStatus.ALL_FAILED
                destinationReached -> TracerouteStatus.ALL_SUCCESS
                else               -> TracerouteStatus.PARTIAL
            }

            val wasRunning = _uiState.value.isRunning
            _uiState.value = _uiState.value.copy(isRunning = false)
            if (wasRunning) {
                AppLogger.i(LogCategory.TRACEROUTE, "Traceroute $host finished ($status, reachableHops=$reachableHops)")
                saveHistory(host, status, effectiveIpv6, effectiveForcedIpv4, effectiveMaxHops)
            }
        }
    }

    fun stopTraceroute() {
        traceJob?.cancel()
        val lines    = _uiState.value.outputLines
        val hopLines = lines.filter { it.trimStart().firstOrNull()?.isDigit() == true }
        val timeouts = hopLines.count { "* * *" in it }
        val replied  = hopLines.size - timeouts
        val status = when {
            replied == 0  -> TracerouteStatus.ALL_FAILED
            timeouts == 0 -> TracerouteStatus.ALL_SUCCESS
            else          -> TracerouteStatus.PARTIAL
        }
        val isIpv6 = activeRunIpv6
        val forceIpv4 = activeRunForcedIpv4
        val maxHops = activeRunMaxHops
        _uiState.value = _uiState.value.copy(isRunning = false)
        viewModelScope.launch { saveHistory(_uiState.value.host.trim(), status, isIpv6, forceIpv4, maxHops) }
    }

    /** Clears all persisted Traceroute query history entries. */
    fun clearHistory() {
        _uiState.value = _uiState.value.copy(history = emptyList())
        viewModelScope.launch { historyStore.save(emptyList()) }
    }

    fun selectHistoryEntry(entry: TracerouteHistoryEntry) {
        if (_uiState.value.isRunning) stopTraceroute()
        _uiState.value = _uiState.value.copy(
            host = entry.host,
            maxHopsInput = entry.maxHops.takeIf { it != TraceroutePresetConfig.DEFAULT_MAX_HOPS }?.toString() ?: "",
        )
        presetController.onFormChanged()
        startTraceroute(replayEntry = entry)
    }

    // ── Hop probing ───────────────────────────────────────────────────────────

    internal data class HopResult(
        val displayLine: String,
        val isReachable: Boolean,
        val isDestination: Boolean,
    )

    internal var probeHopOverride: ((host: String, ttl: Int) -> HopResult)? = null
        set(value) {
            field = value
            tracerouteRepository.probeHopOverride = value?.let { override ->
                { host, ttl ->
                    val r = override(host, ttl)
                    TracerouteRepository.HopResult(
                        displayLine = r.displayLine,
                        isReachable = r.isReachable,
                        isDestination = r.isDestination,
                    )
                }
            }
        }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun appendLine(line: String) {
        _uiState.value = _uiState.value.copy(
            outputLines = _uiState.value.outputLines + line,
        )
    }

    private suspend fun saveHistory(
        host: String,
        status: TracerouteStatus,
        isIpv6: Boolean,
        forceIpv4: Boolean = false,
        maxHops: Int = TraceroutePresetConfig.DEFAULT_MAX_HOPS,
    ) {
        if (host.isBlank()) return
        val timestamp = LocalDateTime.now()
            .format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))
        val newEntry = TracerouteHistoryEntry(
            timestamp = timestamp,
            host      = host,
            status    = status,
            isIpv6    = isIpv6,
            forceIpv4 = forceIpv4,
            maxHops   = maxHops,
        )
        val updatedHistory = (listOf(newEntry) + _uiState.value.history
            .filter {
                it.host != host ||
                    it.isIpv6 != isIpv6 ||
                    it.forceIpv4 != forceIpv4 ||
                    it.maxHops != maxHops
            })
            .take(5)
        _uiState.value = _uiState.value.copy(history = updatedHistory)
        historyStore.save(updatedHistory)
    }

    override fun onCleared() {
        super.onCleared()
        traceJob?.cancel()
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    return TracerouteViewModel(
                        historyStore = container.historyStores.traceroute,
                        settingsRepository = container.settingsRepository,
                        hostResolver = container.hostResolver,
                        presetRepository = container.presetRepository,
                    ) as T
                }
            }
    }
}
