package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.presets.DigPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetConfiguration
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetController
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetUiState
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
import io.github.mobilutils.ntp_dig_ping_more.navigation.ToolsSearchIndex
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.withTimeout
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Source of the effective DNS resolver used by DIG.
 */
enum class DigServerSource {
    /** User or preset explicitly specified a DNS server different from global App Settings. */
    OVERRIDE,
    /** Following the active global Custom DNS from App Settings. */
    CUSTOM_DNS,
    /** Falling back to the built-in default resolver (`8.8.8.8`). */
    DEFAULT,
}

/**
 * Typed one-tap recovery actions surfaced on non-success DIG verdict cards.
 */
sealed class DigQuickFix {
    /** Offered on `NoMatchingRecords` when queried types exclude `A` or `AAAA`. */
    object QueryDefaultTypesAndRerun : DigQuickFix()

    /** Offered on resolver error / timeout when a per-query server override is active. */
    data class UseAppSettingsDnsAndRerun(
        val fallbackServer: String,
        val isCustomGlobalDns: Boolean,
    ) : DigQuickFix()
}

/**
 * UI state for the DIG test screen.
 */
data class DigUiState(
    val dnsServer: String = "",
    val globalDnsServer: String = "",
    val fqdn: String = "",
    val selectedRecordTypes: Set<DigRecordType> = DigRecordType.DEFAULT_SELECTION.toSet(),
    val isLoading: Boolean = false,
    val result: DigResult? = null,
    /** Up to 5 most recent distinct queries, newest first. */
    val history: List<DigHistoryEntry> = emptyList(),
    /** Monotonic counter incremented on each completed run for auto-scroll and view reset. */
    val lastRunId: Int = 0,
    val lastQueriedFqdn: String = "",
    val lastQueriedTypes: List<DigRecordType> = DigRecordType.DEFAULT_SELECTION,
    val lastServerSource: DigServerSource = DigServerSource.DEFAULT,
    val lastQueryTimedOut: Boolean = false,
) {
    /** Effective DNS server that will be queried with the current form state. */
    val effectiveServer: String
        get() = dnsServer.trim().ifEmpty { globalDnsServer.trim().ifEmpty { DEFAULT_DNS_SERVER } }

    /** Effective source of [effectiveServer]. */
    val serverSource: DigServerSource
        get() {
            val typed = dnsServer.trim()
            val global = globalDnsServer.trim()
            return when {
                typed.isNotEmpty() && typed != global -> DigServerSource.OVERRIDE
                global.isNotEmpty() -> DigServerSource.CUSTOM_DNS
                else -> DigServerSource.DEFAULT
            }
        }

    /** English canonical label for [serverSource] (UI resolves localized resources). */
    val serverSourceLabel: String
        get() = when (serverSource) {
            DigServerSource.OVERRIDE -> "Override"
            DigServerSource.CUSTOM_DNS -> "Custom DNS"
            DigServerSource.DEFAULT -> "Default"
        }

    /** Contextual one-tap fix action for the current non-success [result], if applicable. */
    val quickFix: DigQuickFix?
        get() = when (val res = result) {
            is DigResult.NoMatchingRecords -> {
                val includesBothDefaults =
                    DigRecordType.A in res.queriedTypes && DigRecordType.AAAA in res.queriedTypes
                if (!includesBothDefaults) DigQuickFix.QueryDefaultTypesAndRerun else null
            }
            is DigResult.DnsServerError -> {
                if (serverSource == DigServerSource.OVERRIDE) {
                    val global = globalDnsServer.trim()
                    DigQuickFix.UseAppSettingsDnsAndRerun(
                        fallbackServer = global.ifEmpty { DEFAULT_DNS_SERVER },
                        isCustomGlobalDns = global.isNotEmpty(),
                    )
                } else {
                    null
                }
            }
            is DigResult.Error -> {
                if (lastQueryTimedOut && serverSource == DigServerSource.OVERRIDE) {
                    val global = globalDnsServer.trim()
                    DigQuickFix.UseAppSettingsDnsAndRerun(
                        fallbackServer = global.ifEmpty { DEFAULT_DNS_SERVER },
                        isCustomGlobalDns = global.isNotEmpty(),
                    )
                } else {
                    null
                }
            }
            else -> null
        }

    companion object {
        const val DEFAULT_DNS_SERVER = "8.8.8.8"
    }
}

/**
 * ViewModel for the DIG test screen.
 */
class DigViewModel(
    private val repository: DigRepository = DigRepository(),
    private val historyStore: DigHistoryStore,
    private val settingsRepository: SettingsRepository,
    private val managedConfigRepository: ManagedConfigRepository? = null,
    private val presetRepository: PresetRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DigUiState())
    val uiState: StateFlow<DigUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<UiText> = _snackbarEvents.asSharedFlow()

    private val _anyTipEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val anyTipEvents: SharedFlow<UiText> = _anyTipEvents.asSharedFlow()

    private var queryJob: Job? = null
    private var hasUserEditedServer: Boolean = false
    private var hasMdmDigServer: Boolean = false

    val presetController: ToolPresetController = ToolPresetController(
        feature = PresetFeature.DIG,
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
        viewModelScope.launch {
            runCatching {
                settingsRepository.effectiveDnsServerFlow.collect { rawGlobal ->
                    val global = rawGlobal.trim()
                    _uiState.update { current ->
                        val shouldPrefill = !hasUserEditedServer &&
                            !hasMdmDigServer &&
                            !presetController.hasActiveSelection
                        current.copy(
                            globalDnsServer = global,
                            dnsServer = if (shouldPrefill) global else current.dnsServer,
                        )
                    }
                }
            }
        }
        // Apply MDM defaults (overridable — user can still change these fields), without overriding active presets.
        managedConfigRepository?.let { repo ->
            viewModelScope.launch {
                presetRepository?.awaitReadyForMdmDefaults()
                repo.collectKey(viewModelScope, { it.digServer }) { newServer ->
                    val validated = HostValidator.validateDnsServerHost(newServer).getOrElse { err ->
                        io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.w(
                            io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.MDM,
                            "Ignoring invalid MDM dig_default_server: ${err.message}",
                        )
                        return@collectKey
                    }
                    hasMdmDigServer = true
                    if (!presetController.hasActiveSelection) {
                        _uiState.update { current ->
                            if (validated != current.dnsServer) current.copy(dnsServer = validated) else current
                        }
                    }
                }
                repo.collectKey(viewModelScope, { it.digFqdn }) { newFqdn ->
                    val validated = HostValidator.validateTargetHost(newFqdn).getOrElse { err ->
                        io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.w(
                            io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.MDM,
                            "Ignoring invalid MDM dig_default_fqdn: ${err.message}",
                        )
                        return@collectKey
                    }
                    if (!presetController.hasActiveSelection) {
                        _uiState.update { current ->
                            if (validated != current.fqdn) current.copy(fqdn = validated) else current
                        }
                    }
                }
            }
        }
    }

    fun currentPresetConfiguration(): PresetConfiguration =
        DigPresetConfig(
            server = _uiState.value.dnsServer.trim(),
            fqdn = _uiState.value.fqdn.trim(),
            recordTypes = DigRecordType.canonicalOrder(_uiState.value.selectedRecordTypes),
        )

    private fun applyPresetConfig(config: PresetConfiguration) {
        if (config !is DigPresetConfig) return
        hasUserEditedServer = false
        _uiState.update {
            it.copy(
                dnsServer = config.server,
                fqdn = config.fqdn,
                selectedRecordTypes = DigRecordType.canonicalOrder(config.recordTypes).toSet(),
                result = null,
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        managedConfigRepository?.unregister()
    }

    fun onDnsServerChange(value: String) {
        hasUserEditedServer = true
        _uiState.update { it.copy(dnsServer = value, result = null, lastQueryTimedOut = false) }
        presetController.onFormChanged()
    }

    /**
     * Clears any per-query DNS server override so queries follow App Settings Custom DNS
     * (or the default resolver when Custom DNS is disabled).
     */
    fun selectAppSettingsDns() {
        hasUserEditedServer = false
        _uiState.update { it.copy(dnsServer = "", result = null, lastQueryTimedOut = false) }
        presetController.onFormChanged()
    }

    fun onResetDnsServer() {
        val global = _uiState.value.globalDnsServer
        val current = _uiState.value.dnsServer.trim()
        if (global.isNotBlank() && current != global) {
            hasUserEditedServer = false
            _uiState.update { it.copy(dnsServer = global, result = null, lastQueryTimedOut = false) }
        } else {
            hasUserEditedServer = true
            _uiState.update { it.copy(dnsServer = "", result = null, lastQueryTimedOut = false) }
        }
        presetController.onFormChanged()
    }

    fun onFqdnChange(value: String) {
        _uiState.update { it.copy(fqdn = value, result = null, lastQueryTimedOut = false) }
        presetController.onFormChanged()
    }

    fun applyNavigationTarget(target: String?, autoRun: Boolean = false) {
        val clean = target?.trim()?.takeIf { it.isNotEmpty() }
        if (clean == null && !autoRun) return
        viewModelScope.launch {
            presetController.awaitInitialHydration()
            presetRepository?.awaitReadyForMdmDefaults()
            yield()
            if (clean != null) {
                val fqdn = normalizeNavigationTarget(clean)
                val activePresetFqdn = (presetUiState.value.selectedPreset?.configuration as? DigPresetConfig)
                    ?.fqdn
                    ?.trim()
                if (activePresetFqdn != null && !activePresetFqdn.equals(fqdn, ignoreCase = true)) {
                    presetController.unselectPreset()
                }
                onFqdnChange(fqdn)
            }
            if (autoRun) {
                runDigQuery()
            }
        }
    }

    /**
     * Resets the per-query DNS server override to follow App Settings DNS (`dnsServer = ""`)
     * and immediately re-runs the current query.
     */
    fun resetServerAndRerun() {
        hasUserEditedServer = false
        _uiState.update { it.copy(dnsServer = "", result = null, lastQueryTimedOut = false) }
        presetController.onFormChanged()
        runDigQuery()
    }

    /**
     * Switches record types back to `A + AAAA` and immediately re-runs the current query.
     */
    fun queryDefaultTypesAndRerun() {
        _uiState.update {
            it.copy(
                selectedRecordTypes = DigRecordType.DEFAULT_SELECTION.toSet(),
                result = null,
                lastQueryTimedOut = false,
            )
        }
        presetController.onFormChanged()
        runDigQuery()
    }

    /** Executes the active [DigUiState.quickFix], if any. */
    fun applyQuickFix() {
        when (_uiState.value.quickFix) {
            is DigQuickFix.QueryDefaultTypesAndRerun -> queryDefaultTypesAndRerun()
            is DigQuickFix.UseAppSettingsDnsAndRerun -> resetServerAndRerun()
            null -> Unit
        }
    }

    fun onRecordTypeToggle(type: DigRecordType) {
        val current = _uiState.value.selectedRecordTypes
        val updated = if (type in current) {
            // Keep at least one record type selected
            if (current.size <= 1) return
            current - type
        } else {
            if (type == DigRecordType.ANY) {
                _anyTipEvents.tryEmit(UiText.Res(R.string.dig_tip_any_rfc8482))
            }
            current + type
        }
        _uiState.update { it.copy(selectedRecordTypes = updated, result = null, lastQueryTimedOut = false) }
        presetController.onFormChanged()
    }

    /**
     * Launches a DNS resolution for the current [DigUiState.fqdn] through
     * [DigUiState.dnsServer].  Cancels any in-flight query first.
     */
    fun runDigQuery() {
        val rawServer = _uiState.value.dnsServer
        val rawFqdn = _uiState.value.fqdn
        if (rawFqdn.isBlank()) return
        val recordTypes = DigRecordType.canonicalOrder(_uiState.value.selectedRecordTypes)
        val fqdn = HostValidator.validateTargetHost(rawFqdn).getOrElse { err ->
            val hv = err as? HostValidationException
            val msg = err.message ?: "Invalid FQDN"
            io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.e(
                io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.DNS,
                "DIG rejected invalid FQDN: $msg",
            )
            queryJob?.cancel()
            _uiState.update { current ->
                current.copy(
                    isLoading = false,
                    result = DigResult.Error(msg, hv?.let(HostValidator::toUiText)),
                    lastRunId = current.lastRunId + 1,
                    lastQueriedFqdn = rawFqdn.trim(),
                    lastQueriedTypes = recordTypes,
                    lastServerSource = current.serverSource,
                    lastQueryTimedOut = false,
                )
            }
            return
        }
        val typedServer = if (rawServer.isBlank()) {
            ""
        } else {
            HostValidator.validateDnsServerHost(rawServer).getOrElse { err ->
                val hv = err as? HostValidationException
                val msg = err.message ?: "Invalid DNS server"
                io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.e(
                    io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.DNS,
                    "DIG rejected invalid DNS server: $msg",
                )
                queryJob?.cancel()
                _uiState.update { current ->
                    current.copy(
                        isLoading = false,
                        result = DigResult.Error(msg, hv?.let(HostValidator::toUiText)),
                        lastRunId = current.lastRunId + 1,
                        lastQueriedFqdn = fqdn,
                        lastQueriedTypes = recordTypes,
                        lastServerSource = current.serverSource,
                        lastQueryTimedOut = false,
                    )
                }
                return
            }
        }

        queryJob?.cancel()
        _uiState.update { it.copy(isLoading = true, result = null, lastQueryTimedOut = false) }

        queryJob = viewModelScope.launch {
            val timeoutMs = SettingsRepository.resolveTimeoutMs(settingsRepository)
            val globalDns = _uiState.value.globalDnsServer.trim().ifEmpty {
                runCatching { settingsRepository.effectiveDnsServerFlow.first().trim() }.getOrDefault("")
            }
            val effectiveServer = typedServer.ifBlank { globalDns.ifBlank { DigUiState.DEFAULT_DNS_SERVER } }
            val runServerSource = when {
                typedServer.isNotEmpty() && typedServer != globalDns -> DigServerSource.OVERRIDE
                globalDns.isNotEmpty() -> DigServerSource.CUSTOM_DNS
                else -> DigServerSource.DEFAULT
            }
            val usedGlobalSettings = globalDns.isNotEmpty() &&
                effectiveServer == globalDns &&
                DnsServerSpec.parse(globalDns, DnsServerSource.APP_SETTINGS) != null
            val source = if (usedGlobalSettings) DnsServerSource.APP_SETTINGS else null
            val serverToPass = if (source != null) effectiveServer else typedServer
            var timedOut = false
            val result = try {
                withTimeout(timeoutMs) {
                    repository.resolve(serverToPass, fqdn, recordTypes, source, timeoutMs)
                }
            } catch (_: TimeoutCancellationException) {
                timedOut = true
                DigResult.Error("Operation timed out", UiText.Res(R.string.dig_error_timeout))
            }
            _uiState.update { current ->
                current.copy(
                    isLoading = false,
                    result = result,
                    lastRunId = current.lastRunId + 1,
                    lastQueriedFqdn = fqdn,
                    lastQueriedTypes = recordTypes,
                    lastServerSource = runServerSource,
                    lastQueryTimedOut = timedOut,
                )
            }
            saveHistory(typedServer.ifBlank { globalDns }, fqdn, recordTypes, result)
        }
    }

    /** Cancels any in-flight DIG query without recording a history entry. */
    fun cancelQuery() {
        queryJob?.cancel()
        queryJob = null
        _uiState.update { it.copy(isLoading = false) }
    }

    /** Clears all persisted DIG query history entries. */
    fun clearHistory() {
        _uiState.update { it.copy(history = emptyList()) }
        viewModelScope.launch { historyStore.save(emptyList()) }
    }

    /** Populates the dns server, fqdn, and record types from a history entry and immediately runs a query. */
    fun selectHistoryEntry(entry: DigHistoryEntry) {
        hasUserEditedServer = true
        _uiState.value = _uiState.value.copy(
            dnsServer           = entry.dnsServer,
            fqdn                = entry.fqdn,
            selectedRecordTypes = DigRecordType.canonicalOrder(entry.recordTypes).toSet(),
        )
        presetController.onFormChanged()
        runDigQuery()
    }

    private suspend fun saveHistory(
        server: String,
        fqdn: String,
        recordTypes: List<DigRecordType>,
        result: DigResult,
    ) {
        if (fqdn.isBlank()) return
        val canonicalTypes = DigRecordType.canonicalOrder(recordTypes)
        val status = if (result is DigResult.Success) DigStatus.SUCCESS else DigStatus.FAILED
        val timestamp = LocalDateTime.now()
            .format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))
        val newEntry = DigHistoryEntry(
            timestamp   = timestamp,
            dnsServer   = server,
            fqdn        = fqdn,
            status      = status,
            recordTypes = canonicalTypes,
        )
        // Deduplicate by (dnsServer, fqdn, recordTypes) — keep only the latest
        val updatedHistory = (listOf(newEntry) + _uiState.value.history
            .filter {
                it.dnsServer != server ||
                    it.fqdn != fqdn ||
                    DigRecordType.canonicalOrder(it.recordTypes) != canonicalTypes
            })
            .take(5)
        _uiState.value = _uiState.value.copy(history = updatedHistory)
        historyStore.save(updatedHistory)
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    companion object {
        /**
         * Normalizes a pasted URL, `host:port`, or trailing-dot domain into a clean DIG FQDN.
         */
        internal fun normalizeNavigationTarget(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val detected = ToolsSearchIndex.detectTarget(trimmed)
                ?: ToolsSearchIndex.detectTarget(trimmed.removeSuffix("."))
            if (detected != null) {
                return detected.host.removeSuffix(".")
            }
            val withoutScheme = trimmed
                .replace(Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://"), "")
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
            val hostPart = if (withoutScheme.startsWith("[")) {
                withoutScheme.substringAfter('[').substringBefore(']')
            } else if (withoutScheme.count { it == ':' } == 1) {
                withoutScheme.substringBefore(':')
            } else {
                withoutScheme
            }
            return hostPart.trim().removeSuffix(".")
        }

        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    return DigViewModel(
                        repository = DigRepository(),
                        historyStore = container.historyStores.dig,
                        settingsRepository = container.settingsRepository,
                        managedConfigRepository = container.managedConfigRepository,
                        presetRepository = container.presetRepository,
                    ) as T
                }
            }
    }
}
