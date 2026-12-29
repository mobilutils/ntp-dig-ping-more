package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.presets.PortScanPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetConfiguration
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetController
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetUiState
import io.github.mobilutils.ntp_dig_ping_more.settings.HistorySettingsSync
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.collectKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume

data class PortScannerUiState(
    val host: String = "",
    val portsSpec: String = "1-1024",
    val portsSpecError: UiText? = null,
    val protocol: PortScannerProtocol = PortScannerProtocol.TCP,
    val isRunning: Boolean = false,
    val isScanFinished: Boolean = false,
    val progress: Float = 0f,
    val discoveredPorts: List<Int> = emptyList(),
    val history: List<PortScannerHistoryEntry> = emptyList(),
    val errorMessage: String? = null,
    val errorUiText: UiText? = null,
    val resolvedIp: String? = null,
    val isIpv6: Boolean = false,
    val isForcedIpv4: Boolean = false,
)

class PortScannerViewModel(
    private val historyStore: PortScannerHistoryStore,
    private val settingsRepository: SettingsRepository,
    private val managedConfigRepository: ManagedConfigRepository? = null,
    private val scanDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
    private val hostResolver: HostResolver = AndroidHostResolver(),
    private val presetRepository: PresetRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PortScannerUiState())
    val uiState: StateFlow<PortScannerUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<UiText> = _snackbarEvents.asSharedFlow()

    private var scanJob: Job? = null
    private var activeRunIpv6: Boolean = false
    private var activeRunForcedIpv4: Boolean = false

    val presetController: ToolPresetController = ToolPresetController(
        feature = PresetFeature.PORT_SCANNER,
        presetRepository = presetRepository,
        scope = viewModelScope,
        currentConfigProvider = ::currentPresetConfiguration,
        applyConfig = ::applyPresetConfig,
        notifyUser = { _snackbarEvents.tryEmit(it) },
    )
    val presetUiState: StateFlow<ToolPresetUiState> = presetController.uiState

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
                repo.collectKey(viewModelScope, { it.portScannerHost }) { newHost ->
                    val validated = HostValidator.validateTargetHost(newHost).getOrElse { err ->
                        io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.w(
                            io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.MDM,
                            "Ignoring invalid MDM port_scanner_default_host: ${err.message}",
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

    fun currentPresetConfiguration(): PresetConfiguration {
        val state = _uiState.value
        return PortScanPresetConfig(
            host = state.host.trim(),
            ports = state.portsSpec.trim(),
            protocol = state.protocol,
        )
    }

    private fun applyPresetConfig(config: PresetConfiguration) {
        if (config !is PortScanPresetConfig) return
        _uiState.update {
            it.copy(
                host = config.host,
                portsSpec = config.ports,
                portsSpecError = validatePortsSpecForUi(config.ports),
                protocol = config.protocol,
            )
        }
    }

    fun onHostChange(value: String) {
        _uiState.value = _uiState.value.copy(host = value)
        presetController.onFormChanged()
    }

    fun onPortsSpecChange(value: String) {
        val error = validatePortsSpecForUi(value)
        _uiState.value = _uiState.value.copy(
            portsSpec = value,
            portsSpecError = error,
        )
        presetController.onFormChanged()
    }

    private fun validatePortsSpecForUi(value: String): UiText? {
        if (value.isBlank()) return null
        return when (val parsed = PortSpecParser.parse(value)) {
            is PortSpecParseResult.Valid -> null
            is PortSpecParseResult.Invalid -> mapPortSpecError(parsed.error)
        }
    }

    private fun mapPortSpecError(error: PortSpecError): UiText = when (error) {
        PortSpecError.Empty -> UiText.Res(R.string.port_scanner_error_empty_segment)
        is PortSpecError.EmptySegment -> UiText.Res(R.string.port_scanner_error_empty_segment)
        is PortSpecError.InvalidToken -> UiText.Res(R.string.port_scanner_error_invalid_token, listOf(error.token))
        is PortSpecError.PortOutOfRange -> UiText.Res(R.string.port_scanner_error_out_of_range, listOf(error.port))
        is PortSpecError.ReversedRange -> UiText.Res(
            R.string.port_scanner_error_reversed_range,
            listOf(error.start, error.end),
        )
    }

    fun onProtocolChange(protocol: PortScannerProtocol) {
        _uiState.value = _uiState.value.copy(protocol = protocol)
        presetController.onFormChanged()
    }

    fun startScan() {
        startScan(replayEntry = null)
    }

    private fun startScan(replayEntry: PortScannerHistoryEntry?) {
        val rawHost = _uiState.value.host
        val rawPortsSpec = _uiState.value.portsSpec
        val protocol = _uiState.value.protocol
        if (rawHost.isBlank() || _uiState.value.isRunning) {
            return
        }
        val host = HostValidator.validateTargetHost(rawHost).getOrElse { err ->
            val hv = err as? HostValidationException
            val msg = err.message ?: "Invalid host"
            io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.e(
                io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.PORT_SCAN,
                "Port scan rejected invalid host: $msg",
            )
            _uiState.value = _uiState.value.copy(
                isRunning = false,
                isScanFinished = true,
                progress = 0f,
                discoveredPorts = emptyList(),
                errorMessage = msg,
                errorUiText = hv?.let(HostValidator::toUiText) ?: UiText.Plain(msg),
                resolvedIp = null,
            )
            return
        }

        val parsedPorts = when (val result = PortSpecParser.parse(rawPortsSpec)) {
            is PortSpecParseResult.Valid -> result
            is PortSpecParseResult.Invalid -> {
                if (rawPortsSpec.isNotBlank()) {
                    _uiState.value = _uiState.value.copy(portsSpecError = mapPortSpecError(result.error))
                }
                return
            }
        }
        val portsToScan = parsedPorts.ports
        val canonicalSpec = parsedPorts.canonicalSpec

        activeRunIpv6 = replayEntry?.isIpv6 ?: DnsResolutionHelper.isEffectiveIpv6(host, false)
        activeRunForcedIpv4 = replayEntry?.forceIpv4 ?: false
        _uiState.value = _uiState.value.copy(
            isRunning = true,
            isScanFinished = false,
            progress = 0f,
            discoveredPorts = emptyList(),
            errorMessage = null,
            errorUiText = null,
            resolvedIp = null,
            isIpv6 = activeRunIpv6,
            isForcedIpv4 = activeRunForcedIpv4,
            portsSpecError = null,
        )

        scanJob = viewModelScope.launch(scanDispatcher) {
            if (replayEntry != null) {
                HistorySettingsSync.syncForReplay(
                    settingsRepository = settingsRepository,
                    hostOrUrl = replayEntry.host,
                    wantIpv6 = replayEntry.isIpv6,
                    wantForceIpv4 = replayEntry.forceIpv4,
                )?.let { _snackbarEvents.tryEmit(it) }
            }

            val baseTimeoutMs = settingsRepository.timeoutSecondsFlow.first() * 1000L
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
            val portCount = portsToScan.size
            // Port scanning takes longer than ping/dig/ntp — calculate a minimum timeout
            // based on port count, capped at 5 minutes to avoid hanging forever.
            val estimatedScanTimeout = ((portCount + 49) / 50) * 2000L + 10000L
            val timeoutMs = maxOf(baseTimeoutMs, minOf(estimatedScanTimeout, 300_000L))
            try {
                withTimeout(timeoutMs) {
                    val resolvedAddress: InetAddress = try {
                        withContext(DnsTimeoutBudget(baseTimeoutMs)) {
                            hostResolver.resolve(host, targetFamily)
                        }
                    } catch (e: NoIpv6NetworkException) {
                        val msg = e.message ?: "Device has no routable IPv6 address"
                        AppLogger.e(LogCategory.PORT_SCAN, "PortScan $host ($canonicalSpec/$protocol) failed: $msg")
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                isRunning = false,
                                isScanFinished = true,
                                errorMessage = msg,
                                errorUiText = UiText.Res(R.string.error_no_device_ipv6),
                            )
                            saveHistory(host, canonicalSpec, protocol, effectiveIpv6, effectiveForcedIpv4)
                        }
                        return@withTimeout
                    } catch (e: NoIpv4NetworkException) {
                        val msg = e.message ?: "Device has no routable IPv4 address"
                        AppLogger.e(LogCategory.PORT_SCAN, "PortScan $host ($canonicalSpec/$protocol) failed: $msg")
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                isRunning = false,
                                isScanFinished = true,
                                errorMessage = msg,
                                errorUiText = UiText.Res(R.string.error_no_device_ipv4),
                            )
                            saveHistory(host, canonicalSpec, protocol, effectiveIpv6, effectiveForcedIpv4)
                        }
                        return@withTimeout
                    } catch (e: NoAaaaRecordException) {
                        val msg = e.message ?: "No AAAA record found for \"${e.host}\""
                        AppLogger.e(LogCategory.PORT_SCAN, "PortScan $host ($canonicalSpec/$protocol) failed: $msg")
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                isRunning = false,
                                isScanFinished = true,
                                errorMessage = msg,
                                errorUiText = UiText.Res(R.string.error_no_aaaa_record, listOf(e.host)),
                            )
                            saveHistory(host, canonicalSpec, protocol, effectiveIpv6, effectiveForcedIpv4)
                        }
                        return@withTimeout
                    } catch (e: NoARecordException) {
                        val msg = e.message ?: "No A record found for \"${e.host}\""
                        AppLogger.e(LogCategory.PORT_SCAN, "PortScan $host ($canonicalSpec/$protocol) failed: $msg")
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                isRunning = false,
                                isScanFinished = true,
                                errorMessage = msg,
                                errorUiText = UiText.Res(R.string.error_no_a_record, listOf(e.host)),
                            )
                            saveHistory(host, canonicalSpec, protocol, effectiveIpv6, effectiveForcedIpv4)
                        }
                        return@withTimeout
                    } catch (e: CustomDnsResolutionException) {
                        val msg = e.message ?: "Cannot resolve \"$host\""
                        AppLogger.e(LogCategory.PORT_SCAN, "PortScan $host ($canonicalSpec/$protocol) failed: $msg")
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                isRunning = false,
                                isScanFinished = true,
                                errorMessage = msg,
                                errorUiText = UiText.Plain(msg),
                            )
                            saveHistory(host, canonicalSpec, protocol, effectiveIpv6, effectiveForcedIpv4)
                        }
                        return@withTimeout
                    } catch (e: UnknownHostException) {
                        AppLogger.e(LogCategory.PORT_SCAN, "PortScan $host ($canonicalSpec/$protocol) failed: Cannot resolve \"$host\"")
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(
                                isRunning = false,
                                isScanFinished = true,
                                errorMessage = e.message ?: "Cannot resolve \"$host\"",
                                errorUiText = UiText.Res(R.string.ntp_error_dns_failure, listOf(host)),
                            )
                            saveHistory(host, canonicalSpec, protocol, effectiveIpv6, effectiveForcedIpv4)
                        }
                        return@withTimeout
                    }
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(resolvedIp = resolvedAddress.hostAddress)
                    }
                    val totalPorts = portsToScan.size
                    var scannedCount = 0
                    var networkUnreachableError: String? = null
                    val discovered = mutableListOf<Int>()
                    val mutex = Mutex()

                    // Limit concurrency to prevent OutOfMemory and Too Many Open Files errors
                    val concurrencyLimit = 50
                    val chunks = portsToScan.chunked(concurrencyLimit)

                    for (chunk in chunks) {
                        if (!isActive) break

                        val deferreds = chunk.map { port ->
                            async {
                                val outcome = if (protocol == PortScannerProtocol.TCP) {
                                    checkTcpPort(resolvedAddress, port)
                                } else {
                                    checkUdpPort(resolvedAddress, port)
                                }

                                mutex.withLock {
                                    scannedCount++
                                    when (outcome) {
                                        is PortProbeResult.Open -> {
                                            discovered.add(port)
                                            discovered.sort()
                                        }
                                        is PortProbeResult.NetworkUnreachable -> {
                                            if (networkUnreachableError == null) {
                                                networkUnreachableError = outcome.reason
                                            }
                                        }
                                        PortProbeResult.Closed -> Unit
                                    }

                                    val currentProgress = scannedCount.toFloat() / totalPorts
                                    withContext(Dispatchers.Main) {
                                        _uiState.value = _uiState.value.copy(
                                            progress = currentProgress,
                                            discoveredPorts = discovered.toList()
                                        )
                                    }
                                }
                            }
                        }
                        deferreds.awaitAll()
                        if (discovered.isEmpty() && networkUnreachableError != null) {
                            break
                        }
                    }

                    // Once scan completes
                    AppLogger.i(
                        LogCategory.PORT_SCAN,
                        "PortScan $host $canonicalSpec/$protocol finished: ${discovered.size} open port(s)",
                    )
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(
                            isRunning = false,
                            isScanFinished = true,
                            progress = 1f,
                            errorMessage = if (discovered.isEmpty()) networkUnreachableError else null,
                        )
                        saveHistory(host, canonicalSpec, protocol, effectiveIpv6, effectiveForcedIpv4)
                    }
                }
            } catch (_: TimeoutCancellationException) {
                AppLogger.w(LogCategory.PORT_SCAN, "PortScan $host $canonicalSpec/$protocol timed out")
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(isRunning = false, isScanFinished = true)
                    saveHistory(host, canonicalSpec, protocol, effectiveIpv6, effectiveForcedIpv4)
                }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        val isIpv6 = activeRunIpv6
        val forceIpv4 = activeRunForcedIpv4
        _uiState.value = _uiState.value.copy(isRunning = false, isScanFinished = true)
        viewModelScope.launch {
            val s = _uiState.value
            val canonical = (PortSpecParser.parse(s.portsSpec) as? PortSpecParseResult.Valid)?.canonicalSpec
                ?: s.portsSpec.trim()
            saveHistory(s.host.trim(), canonical, s.protocol, isIpv6, forceIpv4)
        }
    }

    fun selectHistoryEntry(entry: PortScannerHistoryEntry) {
        if (_uiState.value.isRunning) stopScan()
        _uiState.value = _uiState.value.copy(
            host = entry.host,
            portsSpec = entry.portsSpec,
            portsSpecError = validatePortsSpecForUi(entry.portsSpec),
            protocol = entry.protocol,
        )
        presetController.onFormChanged()
        startScan(replayEntry = entry)
    }

    private sealed class PortProbeResult {
        data object Open : PortProbeResult()
        data object Closed : PortProbeResult()
        data class NetworkUnreachable(val reason: String) : PortProbeResult()
    }

    private fun isUnreachableMessage(msg: String?): Boolean {
        val text = msg.orEmpty()
        return text.contains("ENETUNREACH", ignoreCase = true) ||
            text.contains("Network is unreachable", ignoreCase = true) ||
            text.contains("EHOSTUNREACH", ignoreCase = true) ||
            text.contains("No route to host", ignoreCase = true)
    }

    private suspend fun checkTcpPort(address: InetAddress, port: Int): PortProbeResult = withContext(scanDispatcher) {
        val socket = Socket()
        try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation {
                    runCatching { socket.close() }
                }
                try {
                    socket.connect(InetSocketAddress(address, port), 2000)
                    continuation.resume(PortProbeResult.Open)
                } catch (_: SocketTimeoutException) {
                    continuation.resume(PortProbeResult.Closed)
                } catch (e: Exception) {
                    if (isUnreachableMessage(e.message)) {
                        continuation.resume(PortProbeResult.NetworkUnreachable(e.message ?: "Network is unreachable"))
                    } else {
                        continuation.resume(PortProbeResult.Closed)
                    }
                }
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    private suspend fun checkUdpPort(address: InetAddress, port: Int): PortProbeResult = withContext(scanDispatcher) {
        var socket: DatagramSocket? = null
        try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation {
                    runCatching { socket?.close() }
                }
                try {
                    val ds = DatagramSocket().apply {
                        soTimeout = 1000 // 1 second timeout
                    }
                    socket = ds
                    val buffer = ByteArray(0)
                    val packet = DatagramPacket(buffer, buffer.size, address, port)
                    ds.send(packet)

                    val receiveData = ByteArray(1024)
                    val receivePacket = DatagramPacket(receiveData, receiveData.size)
                    ds.receive(receivePacket)
                    continuation.resume(PortProbeResult.Open) // got a response
                } catch (_: SocketTimeoutException) {
                    continuation.resume(PortProbeResult.Closed)
                } catch (e: Exception) {
                    if (isUnreachableMessage(e.message)) {
                        continuation.resume(PortProbeResult.NetworkUnreachable(e.message ?: "Network is unreachable"))
                    } else {
                        continuation.resume(PortProbeResult.Closed)
                    }
                }
            }
        } finally {
            runCatching { socket?.close() }
        }
    }

    private suspend fun saveHistory(
        host: String,
        portsSpec: String,
        protocol: PortScannerProtocol,
        isIpv6: Boolean,
        forceIpv4: Boolean = false,
    ) {
        if (host.isBlank() || portsSpec.isBlank()) return
        val timestamp = LocalDateTime.now()
            .format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))
        val newEntry = PortScannerHistoryEntry(
            timestamp = timestamp,
            host = host,
            portsSpec = portsSpec,
            protocol = protocol,
            openPortsCount = _uiState.value.discoveredPorts.size,
            isIpv6 = isIpv6,
            forceIpv4 = forceIpv4,
        )
        val updatedHistory = (listOf(newEntry) + _uiState.value.history
            .filter {
                it.host != host || it.protocol != protocol ||
                    it.portsSpec != portsSpec || it.isIpv6 != isIpv6 || it.forceIpv4 != forceIpv4
            })
            .take(5)
        _uiState.value = _uiState.value.copy(history = updatedHistory)
        historyStore.save(updatedHistory)
    }

    /** Clears all persisted Port Scanner history entries. */
    fun clearHistory() {
        _uiState.update { it.copy(history = emptyList()) }
        viewModelScope.launch { historyStore.save(emptyList()) }
    }

    override fun onCleared() {
        super.onCleared()
        scanJob?.cancel()
        managedConfigRepository?.unregister()
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val appContext = context.applicationContext
                    val settingsRepo = SettingsRepository(appContext)
                    return PortScannerViewModel(
                        historyStore = PortScannerHistoryStore(appContext),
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
