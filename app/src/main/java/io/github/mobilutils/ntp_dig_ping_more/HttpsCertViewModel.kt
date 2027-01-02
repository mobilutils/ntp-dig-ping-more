package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.presets.HttpsCertPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetConfiguration
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetController
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetUiState
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

// ─────────────────────────────────────────────────────────────────────────────
// UI state
// ─────────────────────────────────────────────────────────────────────────────

sealed class HttpsCertUiState {
    /** Initial state — no lookup has been attempted. */
    data object Idle : HttpsCertUiState()

    /** A TLS handshake is in progress. */
    data object Loading : HttpsCertUiState()

    /** Handshake succeeded and the chain is fully trusted. */
    data class Success(
        val info: CertificateInfo,
        val isProxyfied: Boolean = false,
        val isIpv6: Boolean = false,
        val isForcedIpv4: Boolean = false,
    ) : HttpsCertUiState()

    /**
     * The certificate was extracted but the chain has a trust issue (expired
     * or untrusted CA). The cert data is still shown with a warning banner.
     */
    data class PartialSuccess(
        val chain: List<CertificateInfo>,
        val warningMessage: UiText,
        val isProxyfied: Boolean = false,
        val isIpv6: Boolean = false,
        val isForcedIpv4: Boolean = false,
    ) : HttpsCertUiState()

    /** A hard failure — no certificate data to display. */
    data class Error(
        val message: UiText,
        val isProxyfied: Boolean = false,
        val isIpv6: Boolean = false,
        val isForcedIpv4: Boolean = false,
    ) : HttpsCertUiState()
}

// ─────────────────────────────────────────────────────────────────────────────
// ViewModel
// ─────────────────────────────────────────────────────────────────────────────

/**
 * ViewModel for the HTTPS Certificate Inspector screen.
 *
 * Survives configuration changes; any in-flight request is automatically
 * cancelled when [onCleared] is called.
 */
class HttpsCertViewModel(
    private val repository:    HttpsCertRepository,
    private val historyStore:  HttpsCertHistoryStore,
    private val managedConfigRepository: ManagedConfigRepository? = null,
    private val settingsRepository: io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository? = null,
    private val proxyResolver: ProxyResolver? = null,
    private val presetRepository: PresetRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow<HttpsCertUiState>(HttpsCertUiState.Idle)
    val uiState: StateFlow<HttpsCertUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<UiText> = _snackbarEvents.asSharedFlow()

    private val _history = MutableStateFlow<List<HttpsCertHistoryEntry>>(emptyList())
    val history: StateFlow<List<HttpsCertHistoryEntry>> = _history.asStateFlow()

    private var fetchJob: Job? = null

    // ── Input fields (kept in the VM so they survive rotation) ───────────────

    private val _host = MutableStateFlow("google.com")
    val host: StateFlow<String> = _host.asStateFlow()

    private val _port = MutableStateFlow("443")
    val port: StateFlow<String> = _port.asStateFlow()

    val presetController: ToolPresetController = ToolPresetController(
        feature = PresetFeature.HTTPS_CERT,
        presetRepository = presetRepository,
        scope = viewModelScope,
        currentConfigProvider = ::currentPresetConfiguration,
        applyConfig = ::applyPresetConfig,
        notifyUser = { _snackbarEvents.tryEmit(it) },
    )
    val presetUiState: StateFlow<ToolPresetUiState> = presetController.uiState

    init {
        // Load persisted history on first creation
        viewModelScope.launch {
            historyStore.historyFlow.collect { saved ->
                _history.value = saved
            }
        }
        // Apply MDM defaults (overridable — user can still change host/port), without overriding active presets.
        managedConfigRepository?.let { repo ->
            viewModelScope.launch {
                presetRepository?.awaitReadyForMdmDefaults()
                repo.collectKey(viewModelScope, { it.httpsCertHost }) { newHost ->
                    val validated = HostValidator.validateTargetHost(newHost).getOrElse { err ->
                        io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.w(
                            io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.MDM,
                            "Ignoring invalid MDM https_cert_default_host: ${err.message}",
                        )
                        return@collectKey
                    }
                    if (!presetController.hasActiveSelection && _host.value != validated) {
                        _host.value = validated
                    }
                }
                repo.collectKey(viewModelScope, { it.httpsCertPort }) { newPort ->
                    if (!presetController.hasActiveSelection && _port.value != newPort) {
                        _port.value = newPort
                    }
                }
            }
        }
    }

    fun currentPresetConfiguration(): PresetConfiguration =
        HttpsCertPresetConfig(
            host = _host.value.trim(),
            port = _port.value.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 443,
        )

    private fun applyPresetConfig(config: PresetConfiguration) {
        if (config !is HttpsCertPresetConfig) return
        _host.value = config.host
        _port.value = config.port.toString()
        if (_uiState.value !is HttpsCertUiState.Idle) reset()
    }

    override fun onCleared() {
        super.onCleared()
        managedConfigRepository?.unregister()
    }

    fun onHostChange(value: String) {
        _host.value = value
        // Clear results when the user edits the input
        if (_uiState.value !is HttpsCertUiState.Idle) reset()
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
                val split = HttpsCertTargetSplitter.split(clean, _port.value)
                if (split.host.isNotEmpty()) {
                    onHostChange(split.host)
                }
                if (split.port != _port.value) {
                    onPortChange(split.port)
                }
            }
            if (autoRun) {
                fetchCert()
            }
        }
    }

    fun onPortChange(value: String) {
        // Accept only digits, max 5 chars
        if (value.all { it.isDigit() } && value.length <= 5) {
            _port.value = value
            if (_uiState.value !is HttpsCertUiState.Idle) reset()
            presetController.onFormChanged()
        }
    }

    /**
     * Launches a certificate fetch for the current [host] / [port] values.
     * Any previously running fetch is cancelled first.
     */
    fun fetchCert() {
        fetchCert(replayEntry = null)
    }

    private fun fetchCert(replayEntry: HttpsCertHistoryEntry?) {
        val rawHost = _host.value
        val p = _port.value.trim().toIntOrNull()

        if (rawHost.isBlank()) return
        val h = HostValidator.validateTargetHost(rawHost).getOrElse { err ->
            val hv = err as? HostValidationException
            val msg = err.message ?: "Invalid host"
            io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.e(
                io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.HTTPS_CERT,
                "Cert rejected invalid host: $msg",
            )
            _uiState.value = HttpsCertUiState.Error(
                hv?.let(HostValidator::toUiText) ?: UiText.Plain(msg)
            )
            return
        }
        if (p == null || p !in 1..65535) {
            _uiState.value = HttpsCertUiState.Error(
                UiText.Res(R.string.https_cert_error_invalid_port_range)
            )
            return
        }

        fetchJob?.cancel()
        _uiState.value = HttpsCertUiState.Loading

        fetchJob = viewModelScope.launch {
            if (replayEntry != null) {
                HistorySettingsSync.syncForReplay(
                    settingsRepository = settingsRepository,
                    hostOrUrl = replayEntry.host,
                    wantIpv6 = replayEntry.isIpv6,
                    wantProxy = replayEntry.isProxyfied,
                    proxyResolver = proxyResolver,
                    proxyTargetUrl = "https://${replayEntry.host}:${replayEntry.port}",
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
            val effectiveIpv6 = DnsResolutionHelper.isEffectiveIpv6(h, targetFamily)
            val effectiveForcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(h, targetFamily)
            val result = try {
                withTimeout(timeoutMs) {
                    withContext(DnsTimeoutBudget(timeoutMs)) {
                        repository.fetchCertificate(h, p, targetFamily, timeoutMs)
                    }
                }
            } catch (_: TimeoutCancellationException) {
                HttpsCertResult.Timeout(h)
            }
            val isProxyfied = result.isProxyfied
            val newState = when (result) {
                is HttpsCertResult.Success ->
                    HttpsCertUiState.Success(
                        result.info,
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )

                is HttpsCertResult.CertExpired ->
                    HttpsCertUiState.PartialSuccess(
                        chain = result.chain,
                        warningMessage = UiText.Res(
                            R.string.https_cert_warning_expired,
                            listOf(result.reason),
                        ),
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )

                is HttpsCertResult.UntrustedChain ->
                    HttpsCertUiState.PartialSuccess(
                        chain = result.chain,
                        warningMessage = UiText.Res(
                            R.string.https_cert_warning_untrusted,
                            listOf(result.reason),
                        ),
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )

                is HttpsCertResult.NoNetwork ->
                    HttpsCertUiState.Error(
                        UiText.Res(R.string.https_cert_error_no_network),
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )

                is HttpsCertResult.HostnameUnresolved ->
                    HttpsCertUiState.Error(
                        result.detail?.let { UiText.Plain(it) } ?: UiText.Res(
                            when {
                                result.noAaaaRecord -> R.string.error_no_aaaa_record
                                result.noARecord -> R.string.error_no_a_record
                                else -> R.string.https_cert_error_hostname_unresolved
                            },
                            listOf(result.host),
                        ),
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )

                is HttpsCertResult.Timeout ->
                    HttpsCertUiState.Error(
                        UiText.Res(R.string.https_cert_error_timeout, listOf(result.host)),
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )

                is HttpsCertResult.Error ->
                    HttpsCertUiState.Error(
                        UiText.Res(R.string.common_label_error),
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )

                is HttpsCertResult.ProxyError ->
                    HttpsCertUiState.Error(
                        UiText.Plain("Proxy error: ${result.reason}"),
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )

                is HttpsCertResult.NoIpv6Network ->
                    HttpsCertUiState.Error(
                        UiText.Plain(result.message),
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )

                is HttpsCertResult.NoIpv4Network ->
                    HttpsCertUiState.Error(
                        UiText.Plain(result.message),
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )
            }

            _uiState.value = newState
            saveHistory(
                h,
                p,
                newState,
                isProxyfied = isProxyfied,
                isIpv6 = effectiveIpv6,
                forceIpv4 = effectiveForcedIpv4,
            )
        }
    }

    /** Populates the host/port fields from a history entry, syncs global settings if needed, and re-fetches. */
    fun selectHistoryEntry(entry: HttpsCertHistoryEntry) {
        _host.value = entry.host
        _port.value = entry.port.toString()
        presetController.onFormChanged()
        fetchCert(replayEntry = entry)
    }

    /** Cancels any in-flight request and returns the UI to [HttpsCertUiState.Idle]. */
    fun reset() {
        fetchJob?.cancel()
        _uiState.value = HttpsCertUiState.Idle
    }

    /** Clears all persisted HTTPS cert history entries. */
    fun clearHistory() {
        _history.value = emptyList()
        viewModelScope.launch { historyStore.save(emptyList()) }
    }

    // ── History persistence ────────────────────────────────────────────────────

    private suspend fun saveHistory(
        host: String,
        port: Int,
        state: HttpsCertUiState,
        isProxyfied: Boolean = false,
        isIpv6: Boolean = false,
        forceIpv4: Boolean = false,
    ) {
        if (host.isBlank()) return

        val (status, summary) = when (state) {
            is HttpsCertUiState.Success -> {
                val info = state.info
                val days = info.daysUntilExpiry
                val validLabel = when (info.validityStatus) {
                    CertValidityStatus.VALID          -> if (days > 365) "valid" else "valid · ${days}d"
                    CertValidityStatus.EXPIRING_SOON  -> "expiring · ${days}d"
                    CertValidityStatus.EXPIRED        -> "expired"
                }
                CertHistoryStatus.VALID to "${info.keyAlgorithm} ${info.keySize} · $validLabel"
            }
            is HttpsCertUiState.PartialSuccess -> {
                val leaf = state.chain.first()
                when (leaf.validityStatus) {
                    CertValidityStatus.EXPIRED ->
                        CertHistoryStatus.EXPIRED to "expired ${-leaf.daysUntilExpiry}d ago"
                    else ->
                        CertHistoryStatus.UNTRUSTED to "untrusted chain"
                }
            }
            is HttpsCertUiState.Error ->
                CertHistoryStatus.ERROR to "error"
            else -> return   // Idle / Loading — nothing to save
        }

        val timestamp = LocalDateTime.now()
            .format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))

        val newEntry = HttpsCertHistoryEntry(
            timestamp   = timestamp,
            host        = host,
            port        = port,
            status      = status,
            summary     = summary,
            isProxyfied = isProxyfied,
            isIpv6      = isIpv6,
            forceIpv4   = forceIpv4,
        )

        // Deduplicate by (host, port, isIpv6, forceIpv4, isProxyfied) — keep newer entry on top
        val updatedHistory = (listOf(newEntry) +
                _history.value.filter {
                    it.host != host ||
                        it.port != port ||
                        it.isIpv6 != isIpv6 ||
                        it.forceIpv4 != forceIpv4 ||
                        it.isProxyfied != isProxyfied
                })
            .take(5)

        _history.value = updatedHistory
        historyStore.save(updatedHistory)
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    return HttpsCertViewModel(
                        repository = HttpsCertRepository(container.proxyResolver, container.hostResolver),
                        historyStore = container.historyStores.httpsCert,
                        managedConfigRepository = container.managedConfigRepository,
                        settingsRepository = container.settingsRepository,
                        proxyResolver = container.proxyResolver,
                        presetRepository = container.presetRepository,
                    ) as T
                }
            }
    }
}
