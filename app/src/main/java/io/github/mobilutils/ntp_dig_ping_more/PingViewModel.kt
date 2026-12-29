package io.github.mobilutils.ntp_dig_ping_more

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
import kotlinx.coroutines.launch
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
 * UI state for the Ping screen.
 */
data class PingUiState(
    /** Text field content. */
    val host: String = "",
    /** Whether a ping is currently running. */
    val isRunning: Boolean = false,
    /** Accumulated output lines from the ping process. */
    val outputLines: List<String> = emptyList(),
    /** Up to 5 most recent distinct host pings, newest first. */
    val history: List<PingHistoryEntry> = emptyList(),
    /** Live statistics updated on every incoming ping line. */
    val stats: PingStats = PingStats(),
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

    // Regex to extract the icmp_seq number from a reply or timeout line
    private val icmpSeqRegex = Regex("""icmp_seq=(\d+)""")
    // Regex to extract the RTT (time=X.X or time<X.X) from a reply line
    private val rttRegex = Regex("""time[=<](\d+\.?\d*)""")


    init {
        viewModelScope.launch {
            historyStore.historyFlow.collect { saved ->
                _uiState.update { it.copy(history = saved) }
            }
        }
        // Apply MDM default host (overridable — user can still change it), without overriding active presets.
        managedConfigRepository?.let { repo ->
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

    /** Starts pinging [PingUiState.host]. No-op if already running. */
    fun startPing() {
        startPing(replayEntry = null)
    }

    private fun startPing(replayEntry: PingHistoryEntry?) {
        val rawHost = _uiState.value.host
        if (rawHost.isBlank() || _uiState.value.isRunning) return
        val host = HostValidator.validateTargetHost(rawHost).getOrElse { err ->
            val hv = err as? HostValidationException
            val msg = err.message ?: "Invalid host"
            AppLogger.e(LogCategory.PING, "Ping rejected invalid host: $msg")
            _uiState.value = _uiState.value.copy(
                isRunning = false,
                outputLines = emptyList(),
                stats = PingStats(),
                dnsTraceLine = null,
                timeoutMessage = null,
                errorMessage = hv?.let(HostValidator::toUiText) ?: UiText.Plain(msg),
            )
            return
        }

        activeRunIpv6 = replayEntry?.isIpv6 ?: DnsResolutionHelper.isEffectiveIpv6(host, false)
        activeRunForcedIpv4 = replayEntry?.forceIpv4 ?: false
        _uiState.value = _uiState.value.copy(
            isRunning = true,
            outputLines = emptyList(),
            stats = PingStats(),
            isIpv6 = activeRunIpv6,
            isForcedIpv4 = activeRunForcedIpv4,
            dnsTraceLine = null,
            timeoutMessage = null,
            errorMessage = null,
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
                    if (activeDnsServer != null && literalAddr == null && resolvedTarget?.hostAddress != null) {
                        _uiState.value = _uiState.value.copy(
                            dnsTraceLine = UiText.Res(
                                R.string.dns_trace_resolved_via,
                                listOf(host, resolvedTarget.hostAddress!!, activeDnsServer.formatTrace()),
                            ),
                        )
                    }
                    val pingTarget = HostValidator.requireValidTargetHost(resolvedTarget?.hostAddress ?: host)
                    val isIpv6Target = resolvedTarget is Inet6Address

                    val process = withContext(ioDispatcher) {
                        if (isIpv6Target) {
                            try {
                                ProcessBuilder("ping6", "-c", "100", "--", pingTarget)
                                    .redirectErrorStream(true)
                                    .start()
                            } catch (_: IOException) {
                                ProcessBuilder("ping", "-6", "-c", "100", "--", pingTarget)
                                    .redirectErrorStream(true)
                                    .start()
                            }
                        } else {
                            ProcessBuilder("ping", "-c", "100", "--", pingTarget)
                                .redirectErrorStream(true)
                                .start()
                        }
                    }
                    pingProcess = process

                    val reader = BufferedReader(InputStreamReader(process.inputStream))
                    withContext(ioDispatcher) {
                        var line: String? = null
                        while (isActive && reader.readLine().also { line = it } != null) {
                            val trimmed = line!!
                            withContext(Dispatchers.Main) {
                                val newStats = updateStats(trimmed, _uiState.value.stats)
                                _uiState.value = _uiState.value.copy(
                                    outputLines = _uiState.value.outputLines + trimmed,
                                    stats = newStats,
                                )
                            }
                        }
                    }
                    process.waitFor()
                }
            } catch (e: NoIpv6NetworkException) {
                preResolutionFailed = true
                val msg = e.message ?: "Device has no routable IPv6 address"
                AppLogger.e(LogCategory.PING, "Ping $host failed: $msg")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(msg),
                    errorMessage = UiText.Res(R.string.error_no_device_ipv6),
                )
            } catch (e: NoIpv4NetworkException) {
                preResolutionFailed = true
                val msg = e.message ?: "Device has no routable IPv4 address"
                AppLogger.e(LogCategory.PING, "Ping $host failed: $msg")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(msg),
                    errorMessage = UiText.Res(R.string.error_no_device_ipv4),
                )
            } catch (e: NoAaaaRecordException) {
                preResolutionFailed = true
                val msg = e.message ?: "No AAAA record found for \"${e.host}\""
                AppLogger.e(LogCategory.PING, "Ping $host failed: $msg")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(msg),
                    errorMessage = UiText.Res(R.string.error_no_aaaa_record, listOf(e.host)),
                )
            } catch (e: NoARecordException) {
                preResolutionFailed = true
                val msg = e.message ?: "No A record found for \"${e.host}\""
                AppLogger.e(LogCategory.PING, "Ping $host failed: $msg")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(msg),
                    errorMessage = UiText.Res(R.string.error_no_a_record, listOf(e.host)),
                )
            } catch (e: CustomDnsResolutionException) {
                preResolutionFailed = true
                val msg = e.message ?: "Cannot resolve \"$host\""
                AppLogger.e(LogCategory.PING, "Ping $host failed: $msg")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(msg),
                    errorMessage = UiText.Plain(msg),
                )
            } catch (e: UnknownHostException) {
                preResolutionFailed = true
                AppLogger.e(LogCategory.PING, "Ping $host failed: Cannot resolve \"$host\"")
                _uiState.value = _uiState.value.copy(
                    outputLines = listOf(e.message ?: "Cannot resolve \"$host\""),
                    errorMessage = UiText.Res(R.string.ntp_error_dns_failure, listOf(host)),
                )
            } catch (_: TimeoutCancellationException) {
                AppLogger.w(LogCategory.PING, "Ping $host timed out after ${timeoutMs / 1000}s")
                // Signal timeout via UiText so the UI layer can localise the marker.
                _uiState.value = _uiState.value.copy(
                    timeoutMessage = UiText.Res(
                        R.string.ping_timeout_marker,
                        listOf(timeoutMs / 1000),
                    ),
                )
            } catch (_: Exception) {
                // Interrupted or cancelled – treat as stopped
            } finally {
                pingProcess?.destroy()
                pingProcess = null

                val wasRunning = _uiState.value.isRunning
                val status = computeStatus(_uiState.value.outputLines)
                _uiState.value = _uiState.value.copy(isRunning = false)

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
        pingProcess?.destroy()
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
    private fun computeStatus(lines: List<String>): PingStatus {
        val received = lines.count { it.contains("bytes from") }
        // Highest icmp_seq seen — present in both reply ("bytes from") and
        // "Request timeout" lines, giving a good estimate of sent count.
        val maxSeq = lines.mapNotNull { line ->
            icmpSeqRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull() ?: 0

        // If no icmp_seq seen at all, fall back to received count as "sent"
        val sent = if (maxSeq > 0) maxSeq else received

        return when {
            received == 0        -> PingStatus.ALL_FAILED
            received >= sent     -> PingStatus.ALL_SUCCESS
            else                 -> PingStatus.PARTIAL
        }
    }

    /**
     * Incrementally updates [PingStats] given a single new output [line].
     *
     * - A reply line contains "bytes from" and optionally "time=X.X".
     * - A timeout/unreachable line contains "icmp_seq=" but NOT "bytes from".
     * - `sent` is derived from the max icmp_seq seen so far.
     * - Running average RTT is computed in O(1) without storing all values.
     */
    internal fun updateStats(line: String, current: PingStats): PingStats {
        // Check for a successful reply
        val isReply = line.contains("bytes from")
        val rtt = if (isReply) rttRegex.find(line)?.groupValues?.get(1)?.toFloatOrNull() else null

        val newReceived = if (isReply) current.received + 1 else current.received
        // Update sent count from icmp_seq, ensuring sent is never less than received (e.g. emulator icmp_seq=0)
        val seq = icmpSeqRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()
        val newSent = maxOf(current.sent, seq ?: 0, newReceived)

        val newMin = if (rtt != null) minOf(current.minMs ?: Float.MAX_VALUE, rtt) else current.minMs
        val newMax = if (rtt != null) maxOf(current.maxMs ?: Float.MIN_VALUE, rtt) else current.maxMs
        // Running mean using Double precision to avoid Float accumulation error
        val newAvg = if (rtt != null) {
            val prevAvg = current.avgMs?.toDouble() ?: 0.0
            val prevCount = current.received   // count before increment
            if (prevCount == 0) rtt else (((prevAvg * prevCount) + rtt.toDouble()) / newReceived).toFloat()
        } else current.avgMs

        val newLoss = if (newSent > 0)
            (newSent - newReceived).toFloat() / newSent.toFloat() * 100f
        else 0f

        return PingStats(
            sent        = newSent,
            received    = newReceived,
            lossPercent = newLoss,
            minMs       = newMin,
            avgMs       = newAvg,
            maxMs       = newMax,
        )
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
        pingProcess?.destroy()
        managedConfigRepository?.unregister()
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val appContext = context.applicationContext
                    val settingsRepo = SettingsRepository(appContext)
                    return PingViewModel(
                        historyStore = PingHistoryStore(appContext),
                        settingsRepository = settingsRepo,
                        managedConfigRepository = ManagedConfigRepository(appContext),
                        hostResolver = AndroidHostResolver(
                            context = appContext,
                            dnsServerProvider = { SettingsRepository.resolveDnsServerSpec(settingsRepo) },
                        ),
                        presetRepository = PresetRepository.getInstance(appContext),
                    ) as T
                }
            }
    }
}
