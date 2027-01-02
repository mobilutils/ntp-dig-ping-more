package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.presets.PingPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetConfiguration
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetController
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetUiState
import io.github.mobilutils.ntp_dig_ping_more.settings.HistorySettingsSync
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.collectKey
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import io.github.mobilutils.ntp_dig_ping_more.navigation.ToolsSearchIndex
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextMdmLocks
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Live statistics derived incrementally from ping output lines.
 *
 * All fields are reset at the start of each new ping run.
 */
data class PingStats(
    /** Number of packets sent (based on highest icmp_seq seen). */
    val sent: Int = 0,
    /** Number of reply packets received (lines containing "bytes from"). */
    val received: Int = 0,
    /** Packet-loss percentage (0–100). */
    val lossPercent: Float = 0f,
    /** Minimum round-trip time in milliseconds, or null if no replies yet. */
    val minMs: Float? = null,
    /** Running average RTT in milliseconds, or null if no replies yet. */
    val avgMs: Float? = null,
    /** Maximum round-trip time in milliseconds, or null if no replies yet. */
    val maxMs: Float? = null,
)

/**
 * Typed error categories for Ping failures so the UI can surface targeted 1-tap fixes.
 */
enum class PingErrorKind {
    DNS_FAILURE,
    NO_AAAA_RECORD,
    NO_A_RECORD,
    NO_IPV6_NETWORK,
    NO_IPV4_NETWORK,
    TIMEOUT,
    INVALID_HOST,
}

/**
 * UI state for the Ping screen.
 */
data class PingUiState(
    /** Text field content. */
    val host: String = "",
    /** Validated target host for the current or most recent ping run. */
    val activeHost: String = "",
    /** Whether a ping is currently running. */
    val isRunning: Boolean = false,
    /** Accumulated output lines from the ping process. */
    val outputLines: List<String> = emptyList(),
    /** Up to 5 most recent distinct host pings, newest first. */
    val history: List<PingHistoryEntry> = emptyList(),
    /** Live statistics updated on every incoming ping line. */
    val stats: PingStats = PingStats(),
    /** Resolved IP from pre-resolution or the `PING host (ip)` header line. */
    val resolvedIp: String? = null,
    /** Active custom DNS server trace label when used for the current/last run. */
    val customDnsServer: String? = null,
    /** Whether the current/last ping run effectively targeted IPv6. */
    val isIpv6: Boolean = false,
    /** Whether the current/last ping run forced IPv4 A-record resolution on an FQDN. */
    val isForcedIpv4: Boolean = false,
    /** Set when a custom DNS server resolved the FQDN before launching ping. */
    val dnsTraceLine: UiText? = null,
    /** Set when the run timed out; resolved to a string by the UI layer. */
    val timeoutMessage: UiText? = null,
    /** Set when DNS / IPv6 pre-resolution fails before spawning ping; rendered in error red. */
    val errorMessage: UiText? = null,
    /** Typed classification of the error/timeout for actionable fix buttons. */
    val errorKind: PingErrorKind? = null,
    /** True when IT/MDM locks the global DNS address-family toggle. */
    val isDnsFamilyMdmLocked: Boolean = false,
    /** Monotonic run counter incremented on each ping start (drives auto-scroll & view reset). */
    val lastRunId: Int = 0,
)

/**
 * ViewModel for the Ping screen.
 *
 * Launches `ping` as a native subprocess and streams its stdout line-by-line
 * into [PingUiState.outputLines].  The process can be stopped at any time via
 * [stopPing], which also saves the run to the history.
 *
 * Status logic (from collected output lines):
 *  - ALL_SUCCESS  → every sent packet got a reply (received == sent > 0)
 *  - PARTIAL      → at least one reply, but some were lost (received < sent)
 *  - ALL_FAILED   → no reply received at all
 *
 * "sent" is estimated from the highest icmp_seq= number seen.
 * "received" is the count of "bytes from" reply lines.
 */
class PingViewModel(
    private val historyStore: PingHistoryStore,
    private val settingsRepository: SettingsRepository,
    private val managedConfigRepository: ManagedConfigRepository? = null,
    private val hostResolver: HostResolver = AndroidHostResolver(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val presetRepository: PresetRepository? = null,
    private val pingRepository: PingRepository = PingRepository(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(PingUiState())
    val uiState: StateFlow<PingUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<UiText> = _snackbarEvents.asSharedFlow()

    private var pingJob: Job? = null
    private var pingProcess: Process? = null
    private var activeRunIpv6: Boolean = false
    private var activeRunForcedIpv4: Boolean = false

    val presetController: ToolPresetController = ToolPresetController(
        feature = PresetFeature.PING,
        presetRepository = presetRepository,
        scope = viewModelScope,
        currentConfigProvider = ::currentPresetConfiguration,
        applyConfig = ::applyPresetConfig,
        notifyUser = { _snackbarEvents.tryEmit(it) },
    )
    val presetUiState: StateFlow<ToolPresetUiState> = presetController.uiState

    // Track active ping subprocess for immediate teardown on stop/clear


    init {
        viewModelScope.launch {
            historyStore.historyFlow.collect { saved ->
                _uiState.update { it.copy(history = saved) }
            }
        }
        // Apply MDM default host (overridable — user can still change it), without overriding active presets.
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
                repo.collectKey(viewModelScope, { it.pingHost }) { newHost ->
                    val validated = HostValidator.validateTargetHost(newHost).getOrElse { err ->
                        AppLogger.w(
                            LogCategory.MDM,
                            "Ignoring invalid MDM ping_default_host: ${err.message}",
                        )
                        return@collectKey
                    }
                    if (!presetController.hasActiveSelection) {
                        _uiState.update { current ->
                            if (validated != current.host) current.copy(host = validated) else current
                        }
                    }
                }
            }
        }
    }

    fun currentPresetConfiguration(): PresetConfiguration =
        PingPresetConfig(host = _uiState.value.host.trim())

    private fun applyPresetConfig(config: PresetConfiguration) {
        if (config !is PingPresetConfig) return
        _uiState.update { it.copy(host = config.host) }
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
            presetRepository?.awaitReadyForMdmDefaults()
            yield()
            if (clean != null) {
                val host = ToolsSearchIndex.detectTarget(clean)?.host ?: clean
                onHostChange(host)
            }
            if (autoRun) {
                startPing()
            }
        }
    }

    /**
     * Switches the global DNS address-family preference back to Auto (System) and retries
     * the current host. Respects IT/MDM locks.
     */
    fun switchToAutoDnsAndRetry() {
        if (_uiState.value.isRunning) return
        if (_uiState.value.isDnsFamilyMdmLocked) {
            _snackbarEvents.tryEmit(UiText.Res(R.string.ctx_sheet_mdm_locked_detail))
            return
        }
        viewModelScope.launch {
            settingsRepository.updateIpv6DnsResolution(false)
            settingsRepository.updateIpv4DnsResolution(false)
            startPing()
        }
    }

    /** Starts pinging [PingUiState.host]. No-op if already running. */
    fun startPing() {
        startPing(replayEntry = null)
    }

    private fun startPing(replayEntry: PingHistoryEntry?) {
        val rawHost = _uiState.value.host
        if (rawHost.isBlank() || _uiState.value.isRunning) return
        val nextRunId = _uiState.value.lastRunId + 1
        val host = HostValidator.validateTargetHost(rawHost).getOrElse { err ->
            val hv = err as? HostValidationException
            val msg = err.message ?: "Invalid host"
            AppLogger.e(LogCategory.PING, "Ping rejected invalid host: $msg")
            _uiState.value = _uiState.value.copy(
                activeHost = rawHost.trim(),
                isRunning = false,
                outputLines = emptyList(),
                stats = PingStats(),
                resolvedIp = null,
                customDnsServer = null,
                dnsTraceLine = null,
                timeoutMessage = null,
                errorMessage = hv?.let(HostValidator::toUiText) ?: UiText.Plain(msg),
                errorKind = PingErrorKind.INVALID_HOST,
                lastRunId = nextRunId,
            )
            return
        }

        activeRunIpv6 = replayEntry?.isIpv6 ?: DnsResolutionHelper.isEffectiveIpv6(host, false)
        activeRunForcedIpv4 = replayEntry?.forceIpv4 ?: false
        _uiState.value = _uiState.value.copy(
            activeHost = host,
            isRunning = true,
            outputLines = emptyList(),
            stats = PingStats(),
            resolvedIp = null,
            customDnsServer = null,
            isIpv6 = activeRunIpv6,
            isForcedIpv4 = activeRunForcedIpv4,
            dnsTraceLine = null,
            timeoutMessage = null,
            errorMessage = null,
            errorKind = null,
            lastRunId = nextRunId,
        )

        pingJob = viewModelScope.launch {
            var preResolutionFailed = false
            if (replayEntry != null) {
                HistorySettingsSync.syncForReplay(
                    settingsRepository = settingsRepository,
                    hostOrUrl = replayEntry.host,
                    wantIpv6 = replayEntry.isIpv6,
                    wantForceIpv4 = replayEntry.forceIpv4,
                )?.let { _snackbarEvents.tryEmit(it) }
            }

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
            try {
                withTimeout(timeoutMs) {
                    val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
                    val activeDnsServer = hostResolver.safeActiveDnsServer()
                    val resolvedTarget: InetAddress? = if (targetFamily != DnsAddressFamily.SYSTEM || literalAddr != null || activeDnsServer != null) {
                        withContext(ioDispatcher + DnsTimeoutBudget(timeoutMs)) {
                            hostResolver.resolve(host, targetFamily)
                        }
                    } else {
                        null
                    }
                    val resolvedIpFromLookup = resolvedTarget?.hostAddress?.takeIf { it.isNotBlank() }
                        ?: if (literalAddr != null) host else null
                    val dnsTraceServer = if (activeDnsServer != null && literalAddr == null && resolvedTarget?.hostAddress != null) {
                        activeDnsServer.formatTrace()
                    } else {
                        null
                    }
                    if (resolvedIpFromLookup != null || dnsTraceServer != null) {
                        _uiState.update { current ->
                            current.copy(
                                resolvedIp = resolvedIpFromLookup ?: current.resolvedIp,
                                customDnsServer = dnsTraceServer ?: current.customDnsServer,
                                dnsTraceLine = if (dnsTraceServer != null && resolvedTarget?.hostAddress != null) {
                                    UiText.Res(
                                        R.string.dns_trace_resolved_via,
                                        listOf(host, resolvedTarget.hostAddress!!, dnsTraceServer),
                                    )
                                } else {
                                    current.dnsTraceLine
                                },
                            )
                        }
                    }
                    val pingTarget = HostValidator.requireValidTargetHost(resolvedTarget?.hostAddress ?: host)
                    val isIpv6Target = resolvedTarget is Inet6Address

                    pingRepository.runPing(
                        target = pingTarget,
                        isIpv6Target = isIpv6Target,
                        count = 100,
                        perPacketTimeoutSec = 0,
                        ioDispatcher = ioDispatcher,
                        onProcessStarted = { process -> pingProcess = process },
                        onLine = { trimmed ->
                            withContext(Dispatchers.Main) {
                                _uiState.update { current ->
                                    val newStats = updateStats(trimmed, current.stats)
                                    val headerIp = current.resolvedIp ?: pingRepository.extractResolvedIp(trimmed)
                                    current.copy(
                                        outputLines = current.outputLines + trimmed,
                                        stats = newStats,
                                        resolvedIp = headerIp,
                                    )
                                }
                            }
                        },
                    )
                }
            } catch (e: NoIpv6NetworkException) {
                preResolutionFailed = true
                val msg = e.message ?: "Device has no routable IPv6 address"
                AppLogger.e(LogCategory.PING, "Ping $host failed: $msg")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(msg),
                    errorMessage = UiText.Res(R.string.error_no_device_ipv6),
                    errorKind = PingErrorKind.NO_IPV6_NETWORK,
                )
            } catch (e: NoIpv4NetworkException) {
                preResolutionFailed = true
                val msg = e.message ?: "Device has no routable IPv4 address"
                AppLogger.e(LogCategory.PING, "Ping $host failed: $msg")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(msg),
                    errorMessage = UiText.Res(R.string.error_no_device_ipv4),
                    errorKind = PingErrorKind.NO_IPV4_NETWORK,
                )
            } catch (e: NoAaaaRecordException) {
                preResolutionFailed = true
                val msg = e.message ?: "No AAAA record found for \"${e.host}\""
                AppLogger.e(LogCategory.PING, "Ping $host failed: $msg")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(msg),
                    errorMessage = UiText.Res(R.string.error_no_aaaa_record, listOf(e.host)),
                    errorKind = PingErrorKind.NO_AAAA_RECORD,
                )
            } catch (e: NoARecordException) {
                preResolutionFailed = true
                val msg = e.message ?: "No A record found for \"${e.host}\""
                AppLogger.e(LogCategory.PING, "Ping $host failed: $msg")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(msg),
                    errorMessage = UiText.Res(R.string.error_no_a_record, listOf(e.host)),
                    errorKind = PingErrorKind.NO_A_RECORD,
                )
            } catch (e: CustomDnsResolutionException) {
                preResolutionFailed = true
                val msg = e.message ?: "Cannot resolve \"$host\""
                AppLogger.e(LogCategory.PING, "Ping $host failed: $msg")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(msg),
                    errorMessage = UiText.Plain(msg),
                    errorKind = PingErrorKind.DNS_FAILURE,
                )
            } catch (e: UnknownHostException) {
                preResolutionFailed = true
                AppLogger.e(LogCategory.PING, "Ping $host failed: Cannot resolve \"$host\"")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(e.message ?: "Cannot resolve \"$host\""),
                    errorMessage = UiText.Res(R.string.ntp_error_dns_failure, listOf(host)),
                    errorKind = PingErrorKind.DNS_FAILURE,
                )
            } catch (_: TimeoutCancellationException) {
                AppLogger.w(LogCategory.PING, "Ping $host timed out after ${timeoutMs / 1000}s")
                // Signal timeout via UiText so the UI layer can localise the marker.
                _uiState.value = _uiState.value.copy(
                    timeoutMessage = UiText.Res(
                        R.string.ping_timeout_marker,
                        listOf(timeoutMs / 1000),
                    ),
                    errorKind = PingErrorKind.TIMEOUT,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Interrupted or I/O error – treat as stopped
            } finally {
                pingProcess?.destroyForcibly()
                pingProcess = null

                val wasRunning = _uiState.value.isRunning
                val currentLines = _uiState.value.outputLines
                val status = computeStatus(currentLines)
                val inferredDnsFailure = !preResolutionFailed &&
                    _uiState.value.errorMessage == null &&
                    _uiState.value.timeoutMessage == null &&
                    _uiState.value.stats.received == 0 &&
                    isNativePingDnsFailure(currentLines)
                _uiState.value = _uiState.value.copy(
                    isRunning = false,
                    errorMessage = if (inferredDnsFailure) {
                        UiText.Res(R.string.ntp_error_dns_failure, listOf(host))
                    } else {
                        _uiState.value.errorMessage
                    },
                    errorKind = if (inferredDnsFailure) {
                        PingErrorKind.DNS_FAILURE
                    } else {
                        _uiState.value.errorKind
                    },
                )

                if (wasRunning) {
                    if (!preResolutionFailed) {
                        val s = _uiState.value.stats
                        AppLogger.i(
                            LogCategory.PING,
                            "Ping $host finished ($status, sent=${s.sent}, recv=${s.received}, loss=${s.lossPercent.toInt()}%)",
                        )
                    }
                    saveHistory(host, status, activeRunIpv6, activeRunForcedIpv4)
                }
            }
        }
    }

    /** Stops the currently running ping and saves a history entry. */
    fun stopPing() {
        pingProcess?.destroyForcibly()
        pingJob?.cancel()
        pingProcess = null

        val host = _uiState.value.host.trim()
        val status = computeStatus(_uiState.value.outputLines)
        val isIpv6 = activeRunIpv6
        val forceIpv4 = activeRunForcedIpv4

        _uiState.value = _uiState.value.copy(isRunning = false)
        viewModelScope.launch { saveHistory(host, status, isIpv6, forceIpv4) }
    }

    /** Clears all persisted Ping query history entries. */
    fun clearHistory() {
        _uiState.update { it.copy(history = emptyList()) }
        viewModelScope.launch { historyStore.save(emptyList()) }
    }

    /** Populates the host field from a history entry, syncs global IPv6 if needed, and starts a ping. */
    fun selectHistoryEntry(entry: PingHistoryEntry) {
        if (_uiState.value.isRunning) stopPing()
        _uiState.value = _uiState.value.copy(host = entry.host)
        presetController.onFormChanged()
        startPing(replayEntry = entry)
    }

    /**
     * Derives a [PingStatus] from the collected output lines.
     *
     * - sent  = highest icmp_seq number seen across all lines (proxy for packets sent)
     * - received = number of lines containing "bytes from" (each successful reply)
     *
     * ✅ ALL_SUCCESS  : received == sent > 0
     * 🤷 PARTIAL      : 0 < received < sent
     * ❌ ALL_FAILED   : received == 0
     */
    private fun computeStatus(lines: List<String>): PingStatus =
        pingRepository.computeStatus(lines)

    /**
     * Incrementally updates [PingStats] given a single new output [line].
     */
    internal fun updateStats(line: String, current: PingStats): PingStats =
        pingRepository.updateStats(line, current)

    private fun isNativePingDnsFailure(lines: List<String>): Boolean = lines.any { line ->
        val lower = line.lowercase()
        lower.contains("unknown host") ||
            lower.contains("temporary failure in name resolution") ||
            lower.contains("name or service not known") ||
            lower.contains("bad address")
    }

    private suspend fun saveHistory(
        host: String,
        status: PingStatus,
        isIpv6: Boolean,
        forceIpv4: Boolean = false,
    ) {
        if (host.isBlank()) return
        val timestamp = LocalDateTime.now()
            .format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))
        val newEntry = PingHistoryEntry(
            timestamp = timestamp,
            host = host,
            status = status,
            isIpv6 = isIpv6,
            forceIpv4 = forceIpv4,
        )
        val updatedHistory = (listOf(newEntry) + _uiState.value.history
            .filter { it.host != host || it.isIpv6 != isIpv6 || it.forceIpv4 != forceIpv4 })
            .take(5)
        _uiState.value = _uiState.value.copy(history = updatedHistory)
        historyStore.save(updatedHistory)
    }

    override fun onCleared() {
        super.onCleared()
        pingProcess?.destroyForcibly()
        managedConfigRepository?.unregister()
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    return PingViewModel(
                        historyStore = container.historyStores.ping,
                        settingsRepository = container.settingsRepository,
                        managedConfigRepository = container.managedConfigRepository,
                        hostResolver = container.hostResolver,
                        presetRepository = container.presetRepository,
                    ) as T
                }
            }
    }
}
