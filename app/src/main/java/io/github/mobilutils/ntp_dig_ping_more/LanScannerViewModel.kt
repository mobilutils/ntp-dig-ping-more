package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class LanScannerUiState(
    /** Subnet information retrieved from the system. */
    val subnetInfo: SubnetInfo? = null,
    /** Custom start IP address for scanning. */
    val startIp: String = "",
    /** Custom end IP address for scanning. */
    val endIp: String = "",
    /** Whether a scan is currently running. */
    val isScanning: Boolean = false,
    /** Real-time progress percentage (0.0 to 1.0). */
    val progress: Float = 0f,
    /** The number of IPs checked so far. */
    val ipsChecked: Int = 0,
    /** The total number of IPs to check in the current scan. */
    val totalIpsToCheck: Int = 0,
    /** List of active devices found so far in the current scan. */
    val activeDevices: List<LanDevice> = emptyList(),
    /** History of previous scans. */
    val history: List<LanScannerHistoryEntry> = emptyList(),
    /** Last error message, if any. */
    val errorMsg: UiText? = null,
    /** Localized non-fatal scan notice (e.g., timeout with partial results). */
    val errorUiText: UiText? = null,
    /** Non-fatal warning when custom DNS PTR lookups fail during a scan. */
    val dnsWarning: UiText? = null,
)

class LanScannerViewModel(
    private val repository: LanScannerRepository,
    private val historyStore: LanScannerHistoryStore,
    private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LanScannerUiState())
    val uiState: StateFlow<LanScannerUiState> = _uiState.asStateFlow()

    private var scanJob: Job? = null

    init {
        // Load initial subnet network details
        refreshSubnetInfo()

        // Load scan history (cap at 10 entries to protect against mock bypass)
        viewModelScope.launch {
            historyStore.historyFlow.collect { savedHistory ->
                _uiState.value = _uiState.value.copy(history = savedHistory.take(10))
            }
        }
    }

    /**
     * Re-check local network interface details
     */
    fun refreshSubnetInfo() {
        val info = repository.getLocalSubnetInfo()
        _uiState.value = _uiState.value.copy(
            subnetInfo = info,
            startIp = info?.let { repository.longToIp(it.baseIp + 1) } ?: "",
            endIp = info?.let { repository.longToIp(it.baseIp + it.numHosts) } ?: "",
            errorMsg = if (info == null) UiText.Res(R.string.lan_scanner_msg_no_network) else null,
            errorUiText = null,
        )
    }

    fun onStartIpChange(value: String) {
        _uiState.value = _uiState.value.copy(startIp = value)
    }

    fun onEndIpChange(value: String) {
        _uiState.value = _uiState.value.copy(endIp = value)
    }

    /**
     * Applies optional `?subnet={subnet}&autoRun={autoRun}` navigation arguments.
     * Supports `"startIp - endIp"`, `"startIp-endIp"`, IPv4 CIDR `"a.b.c.d/prefix"` (`16..30`),
     * or a single IPv4 literal.
     */
    fun applyNavigationSubnet(subnet: String?, autoRun: Boolean) {
        val clean = subnet?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            if (clean.contains('-')) {
                val parts = clean.split('-', limit = 2).map { it.trim() }
                if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) {
                    onStartIpChange(parts[0])
                    onEndIpChange(parts[1])
                }
            } else if (clean.contains('/')) {
                val parts = clean.split('/', limit = 2).map { it.trim() }
                val prefix = parts.getOrNull(1)?.toIntOrNull()
                val ipLong = runCatching { repository.ipToLong(parts[0]) }.getOrNull()
                if (ipLong != null && prefix != null && prefix in 16..30) {
                    val hostBits = 32 - prefix
                    val mask = (0xFFFFFFFFL shl hostBits) and 0xFFFFFFFFL
                    val baseIp = ipLong and mask
                    val numHosts = ((1L shl hostBits) - 2L).coerceAtLeast(1L)
                    onStartIpChange(repository.longToIp(baseIp + 1L))
                    onEndIpChange(repository.longToIp(baseIp + numHosts))
                }
            } else if (runCatching { repository.ipToLong(clean) }.isSuccess) {
                onStartIpChange(clean)
                onEndIpChange(clean)
            }
        }
        if (autoRun) {
            startScan(isFullScan = false)
        }
    }

    fun startScan(isFullScan: Boolean) {
        val startStr = _uiState.value.startIp.trim()
        val endStr = _uiState.value.endIp.trim()
        
        val startLong = try { repository.ipToLong(startStr) } catch (e: Exception) { null }
        val endLong = try { repository.ipToLong(endStr) } catch (e: Exception) { null }

        if (startLong == null || endLong == null || startLong > endLong || endLong - startLong > 65535) {
            _uiState.value = _uiState.value.copy(errorMsg = UiText.Res(R.string.lan_scanner_msg_invalid_ip_range))
            return
        }

        val subnetInfo = repository.getLocalSubnetInfo()
        _uiState.value = _uiState.value.copy(subnetInfo = subnetInfo, errorMsg = null, errorUiText = null)

        if (_uiState.value.isScanning) stopScan()

        // 1. Generate IPs to check
        val ipsToScan = if (isFullScan) {
            (startLong..endLong).map { repository.longToIp(it) }
        } else {
            listOf(
                startLong,
                startLong + 5,
                startLong + 10,
                startLong + 50,
                startLong + 100,
                endLong - 1,
                endLong
            ).filter { it in startLong..endLong }.distinct().map { repository.longToIp(it) }
        }

        _uiState.value = _uiState.value.copy(
            isScanning = true,
            progress = 0f,
            ipsChecked = 0,
            totalIpsToCheck = ipsToScan.size,
            activeDevices = emptyList(),
            dnsWarning = null,
        )

        scanJob = viewModelScope.launch(ioDispatcher) {
            val baseTimeoutMs = SettingsRepository.resolveTimeoutMs(settingsRepository)
            // LAN scan runs ping (-W 1) + optional PTR lookup in batches of concurrencyLimit = 20;
            // scale outer deadline by batch count (49s for /24) capped at 5 minutes.
            val estimatedScanTimeout = ((ipsToScan.size + 19) / 20) * 3_000L + 10_000L
            val timeoutMs = maxOf(baseTimeoutMs, minOf(estimatedScanTimeout, 300_000L))
            val customDns = SettingsRepository.resolveDnsServerSpec(settingsRepository)
            val routerIp = subnetInfo?.let { repository.longToIp(it.baseIp + 1) }

            try {
                withTimeout(timeoutMs) {
                    LanScannerRepository.scanIps(
                        repository = repository,
                        ips = ipsToScan,
                        routerIp = routerIp,
                        dnsServer = customDns,
                        timeoutMs = baseTimeoutMs,
                        concurrencyLimit = 20,
                        ioDispatcher = ioDispatcher,
                        onPtrWarning = { e ->
                            if (customDns != null) {
                                val warningMsg = e.message ?: e.reason
                                AppLogger.w(LogCategory.LAN_SCAN, "LAN scan PTR failed: $warningMsg")
                                withContext(Dispatchers.Main) {
                                    _uiState.value = _uiState.value.copy(
                                        dnsWarning = UiText.Res(
                                            R.string.lan_scanner_custom_dns_ptr_warning,
                                            listOf(customDns.formatFailureSource(), e.reason),
                                        ),
                                    )
                                }
                            }
                        },
                        onDeviceFound = { device ->
                            withContext(Dispatchers.Main) {
                                val currentList = _uiState.value.activeDevices.toMutableList()
                                if (currentList.none { it.ip == device.ip }) {
                                    currentList.add(device)
                                    currentList.sortBy { d ->
                                        runCatching { repository.ipToLong(d.ip) }.getOrDefault(Long.MAX_VALUE)
                                    }
                                    _uiState.value = _uiState.value.copy(activeDevices = currentList)
                                }
                            }
                        },
                        onProgress = { done, total ->
                            withContext(Dispatchers.Main) {
                                _uiState.value = _uiState.value.copy(
                                    ipsChecked = done,
                                    progress = done.toFloat() / total,
                                )
                            }
                        },
                    )

                    // Cleanup when fully complete or canceled
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(isScanning = false)
                        AppLogger.i(
                            LogCategory.LAN_SCAN,
                            "LAN scan $startStr-$endStr finished: ${_uiState.value.activeDevices.size} host(s) found",
                        )
                        saveHistory(isFullScan)
                    }
                }
            } catch (_: TimeoutCancellationException) {
                AppLogger.w(LogCategory.LAN_SCAN, "LAN scan $startStr-$endStr timed out")
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        isScanning = false,
                        errorUiText = UiText.Res(R.string.lan_scanner_msg_scan_timed_out),
                    )
                    saveHistory(isFullScan)
                }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        _uiState.value = _uiState.value.copy(isScanning = false)
        // If we stopped midway, we can still record partial history
        if (_uiState.value.ipsChecked > 0) {
            viewModelScope.launch {
                saveHistory(isFullScan = _uiState.value.totalIpsToCheck > 10)
            }
        }
    }

    private suspend fun saveHistory(isFullScan: Boolean) {
        val activeCount = _uiState.value.activeDevices.size
        val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))
        val scanTypeStr = if (isFullScan) "Full Scan" else "Quick Scan"
        val rangeStr = "${_uiState.value.startIp} - ${_uiState.value.endIp}"

        val newEntry = LanScannerHistoryEntry(
            timestamp = timestamp,
            type = scanTypeStr,
            subnet = rangeStr,
            activeHostsCount = activeCount
        )

        val updatedHistory = (listOf(newEntry) + _uiState.value.history).take(10)
        _uiState.value = _uiState.value.copy(history = updatedHistory)
        historyStore.save(updatedHistory)
    }

    /** Clears all persisted LAN Scanner history entries. */
    fun clearHistory() {
        _uiState.value = _uiState.value.copy(history = emptyList())
        viewModelScope.launch { historyStore.save(emptyList()) }
    }

    override fun onCleared() {
        super.onCleared()
        scanJob?.cancel()
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    return LanScannerViewModel(
                        repository = LanScannerRepository(container.appContext),
                        historyStore = container.historyStores.lanScanner,
                        settingsRepository = container.settingsRepository,
                    ) as T
                }
            }
    }
}
