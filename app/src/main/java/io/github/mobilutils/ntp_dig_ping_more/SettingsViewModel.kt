package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.logging.LoggingConfig
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogPeekMode
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import io.github.mobilutils.ntp_dig_ping_more.proxy.QuickJsEngine
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguageManager
import io.github.mobilutils.ntp_dig_ping_more.settings.CustomDnsConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.collectKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

// ─────────────────────────────────────────────────────────────────────────────
// PAC source mode
// ─────────────────────────────────────────────────────────────────────────────

/** Enum of supported PAC script sources. */
enum class PacSourceMode {
    /** HTTP/HTTPS URL (existing behavior). */
    URL,

    /** Local filesystem path (private storage or absolute path). */
    FILE;

    companion object {
        /** Default source mode for new Settings screens. */
        val Default = URL
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// UI state
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Complete UI state for the Settings screen.
 *
 * @param timeoutInput     Raw text currently shown in the timeout text field.
 * @param isError          True when [timeoutInput] is out of the allowed range or non-numeric.
 * @param savedTimeout     The last successfully saved value; used to restore the
 *                         field if the user leaves it in an invalid state.
 * @param proxyEnabled     Whether proxy routing is currently active.
 * @param pacSourceMode    Current PAC source mode (URL or File).
 * @param proxyPacUrl      Text in the PAC URL/File field.
 * @param proxyPacUrlError Inline validation error for the PAC field, or null if valid.
 * @param isTestingProxy   True while a proxy connectivity test is in progress.
 * @param proxyTestResult  Human-readable result of the last test, or null if never tested.
 * @param proxyLastTested  Epoch millis of the last test, or 0 if never tested.
 * @param proxyLoggingEnabled Whether proxy PAC logging is active.
 * @param appLoggingEnabled Whether application diagnostic logging (INFO/WARN/ERROR) is active.
 * @param appVerboseLoggingEnabled Whether verbose DEBUG diagnostic logging is active.
 * @param quickLogPeekMode Controls TopAppBar Quick-Peek icon visibility.
 * @param includeLogcatOnExport Whether process logcat is appended to exported log bundles.
 * @param logEntryCount Live count of recorded entries in [AppLogger].
 * @param logFileSizeBytes Current on-disk size of `app-logs.log`.
 */
/**
 * Per-setting MDM lock flags derived from the 22 existing [ManagedConfig] fields (zero new keys).
 */
data class ManageMdmLocks(
    val dnsFamilyLocked: Boolean = false,
    val customDnsLocked: Boolean = false,
    val proxyLocked: Boolean = false,
    val bulkKeepScreenOnLocked: Boolean = false,
    val appLoggingLocked: Boolean = false,
    val verboseLoggingLocked: Boolean = false,
    val appLanguageLocked: Boolean = false,
    val activeRestrictionCount: Int = 0,
) {
    companion object {
        fun from(config: ManagedConfig): ManageMdmLocks {
            val count = listOf(
                !config.ntpServer.isNullOrBlank(),
                !config.ntpPort.isNullOrBlank(),
                !config.digServer.isNullOrBlank(),
                !config.digFqdn.isNullOrBlank(),
                !config.pingHost.isNullOrBlank(),
                !config.portScannerHost.isNullOrBlank(),
                !config.httpsCertHost.isNullOrBlank(),
                !config.httpsCertPort.isNullOrBlank(),
                config.ipv6DnsResolution != null,
                config.ipv4DnsResolution != null,
                config.dnsServerEnabled != null,
                !config.dnsServer.isNullOrBlank(),
                config.proxyEnabled != null,
                !config.proxyPacUrl.isNullOrBlank(),
                config.proxyLoggingEnabled != null,
                !config.bulkActionsJson.isNullOrBlank(),
                config.bulkActionsAutoRunSet || config.bulkActionsAutoRun,
                config.bulkActionsKeepScreenOn != null,
                config.appLoggingEnabled != null,
                config.appVerboseLoggingEnabled != null,
                !config.presetsJson.isNullOrBlank(),
                !config.appLanguage.isNullOrBlank(),
            ).count { it }
            return ManageMdmLocks(
                dnsFamilyLocked = config.ipv6DnsResolution != null || config.ipv4DnsResolution != null,
                customDnsLocked = !config.dnsServer.isNullOrBlank() || config.dnsServerEnabled != null,
                proxyLocked = !config.proxyPacUrl.isNullOrBlank() || config.proxyEnabled != null,
                bulkKeepScreenOnLocked = config.bulkActionsKeepScreenOn != null,
                appLoggingLocked = config.appLoggingEnabled != null,
                verboseLoggingLocked = config.appVerboseLoggingEnabled != null,
                appLanguageLocked = !config.appLanguage.isNullOrBlank(),
                activeRestrictionCount = count,
            )
        }
    }
}

data class SettingsUiState(
    val timeoutInput: String = SettingsKeys.DEFAULT_TIMEOUT_SECONDS.toString(),
    val isError: Boolean = false,
    val savedTimeout: Int = SettingsKeys.DEFAULT_TIMEOUT_SECONDS,
    val ipv6DnsResolution: Boolean = false,
    val hasDeviceIpv6: Boolean = true,
    val ipv4DnsResolution: Boolean = false,
    val hasDeviceIpv4: Boolean = true,
    // Custom DNS Server fields
    val dnsServerEnabled: Boolean = false,
    val dnsServerInput: String = "",
    val savedDnsServer: String = "",
    @StringRes val dnsServerError: Int? = null,
    val isTestingDns: Boolean = false,
    val dnsTestResult: DnsServerTestResult? = null,
    val dnsLastTested: Long = 0L,
     // Proxy / PAC fields
    val proxyEnabled: Boolean = false,
    val pacSourceMode: PacSourceMode = PacSourceMode.Default,
    val proxyPacUrl: String = "",
    @StringRes val proxyPacUrlError: Int? = null,
    val isTestingProxy: Boolean = false,
    val proxyTestResult: String? = null,
    val proxyLastTested: Long = 0L,
     // Proxy logging field
    val proxyLoggingEnabled: Boolean = false,
     // Diagnostics & App logging fields
    val appLoggingEnabled: Boolean = true,
    val appVerboseLoggingEnabled: Boolean = false,
    val quickLogPeekMode: QuickLogPeekMode = QuickLogPeekMode.Default,
    val includeLogcatOnExport: Boolean = true,
    val logEntryCount: Int = 0,
    val logFileSizeBytes: Long = 0L,
    // General / Language fields
    val appLanguage: AppLanguage = AppLanguage.Default,
    // Bulk Actions fields
    val bulkActionsKeepScreenOn: Boolean = false,
    // Managed configuration (MDM) state
    val hasMdmConfig: Boolean = false,
    val managedConfig: ManagedConfig = ManagedConfig(),
    val mdmLocks: ManageMdmLocks = ManageMdmLocks(),
)

// ─────────────────────────────────────────────────────────────────────────────
// ViewModel
// ─────────────────────────────────────────────────────────────────────────────

/**
 * ViewModel for the Settings screen.
 *
 * Responsibilities:
 *    - Load the persisted timeout on creation and expose it via [uiState].
 *    - Validate the user's raw text-field input (must be an integer in 1..60).
 *    - Save valid values immediately via [SettingsRepository.updateTimeout].
 *    - Revert the text field to the last known-good value on explicit [revert] call
 *      (e.g. when focus leaves an invalid field).
 *    - Manage the Proxy/PAC configuration (enable/disable, PAC URL/file, test connectivity).
 *    - Control the proxy PAC logger (enable/disable, view logs, clear logs).
 */
class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val proxyResolver: ProxyResolver,
    private val proxyPacLogger: ProxyPacLogger,
    private val appContext: Context? = null,     // for file-based PAC (copy-to-storage)
    private val managedConfigRepository: ManagedConfigRepository? = null,
    private val deviceIpv6Checker: () -> Boolean = {
        appContext?.let { DnsResolutionHelper.hasDeviceIpv6Address(it) } ?: true
    },
    private val appLogger: AppLogger? = null,
    private val deviceIpv4Checker: () -> Boolean = {
        appContext?.let { DnsResolutionHelper.hasDeviceIpv4Address(it) } ?: true
    },
    private val dnsServerTester: suspend (DnsServerSpec) -> DnsServerTestResult = { spec ->
        DnsResolutionHelper.testDnsServer(spec)
    },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pacStreamOpener: ((Uri) -> InputStream?)? = null,
    private val pacStorageDirProvider: () -> File? = { appContext?.filesDir },
    private val maxPacFileBytes: Int = ProxyResolver.MAX_PAC_SCRIPT_BYTES,
    private val clearAllHistoriesAction: (suspend () -> Unit)? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            appLanguage = appContext?.let { AppLanguageManager.readEffectiveLanguage(it) } ?: AppLanguage.Default,
        )
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

     /** Debounce job for PAC URL validation. */
    private var pacUrlDebounceJob: Job? = null

     /** Job for copying a SAF-selected PAC file off the main thread. */
    private var pacFileCopyJob: Job? = null

     /** Job for the current proxy test, so it can be cancelled if needed. */
    private var testJob: Job? = null

    /** Job for the current DNS server test, so it can be cancelled if needed. */
    private var dnsTestJob: Job? = null

    init {
         // Seed the text field from the persisted value (handles first-launch default too).
        viewModelScope.launch {
            settingsRepository.timeoutSecondsFlow.collect { persisted ->
                 // Only update if the field is not being actively edited to an invalid value
                val current = _uiState.value
                if (!current.isError) {
                     _uiState.value = current.copy(
                        timeoutInput = persisted.toString(),
                        savedTimeout = persisted,
                     )
                 } else {
                     // Just sync the known-good backing value for revert purposes
                     _uiState.value = current.copy(savedTimeout = persisted)
                 }
             }
         }

        viewModelScope.launch {
            settingsRepository.ipv6DnsResolutionFlow.collect { persisted ->
                _uiState.value = _uiState.value.copy(
                    ipv6DnsResolution = persisted,
                    ipv4DnsResolution = if (persisted) false else _uiState.value.ipv4DnsResolution,
                    hasDeviceIpv6 = deviceIpv6Checker(),
                )
            }
        }

        viewModelScope.launch {
            settingsRepository.ipv4DnsResolutionFlow.collect { persisted ->
                _uiState.value = _uiState.value.copy(
                    ipv4DnsResolution = persisted,
                    ipv6DnsResolution = if (persisted) false else _uiState.value.ipv6DnsResolution,
                    hasDeviceIpv4 = deviceIpv4Checker(),
                )
            }
        }

        viewModelScope.launch {
            settingsRepository.customDnsConfigFlow.collect { config ->
                _uiState.update { current ->
                    val serverChanged = config.server != current.savedDnsServer
                    if (current.dnsServerError == null) {
                        current.copy(
                            dnsServerEnabled = config.enabled,
                            dnsServerInput = config.server,
                            savedDnsServer = config.server,
                            dnsLastTested = config.lastTested,
                            dnsTestResult = config.lastTestResult,
                        )
                    } else {
                        current.copy(
                            dnsServerEnabled = config.enabled,
                            savedDnsServer = config.server,
                            dnsLastTested = if (serverChanged) config.lastTested else current.dnsLastTested,
                            dnsTestResult = if (serverChanged) config.lastTestResult else current.dnsTestResult,
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            settingsRepository.loggingConfigFlow.collect { loggingConfig ->
                appLogger?.applyConfig(loggingConfig)
                _uiState.value = _uiState.value.copy(
                    appLoggingEnabled = loggingConfig.enabled,
                    appVerboseLoggingEnabled = loggingConfig.verboseEnabled,
                    quickLogPeekMode = loggingConfig.quickPeekMode,
                    includeLogcatOnExport = loggingConfig.includeLogcatOnExport,
                )
            }
        }

        viewModelScope.launch {
            settingsRepository.bulkActionsKeepScreenOnFlow.collect { persisted ->
                _uiState.value = _uiState.value.copy(bulkActionsKeepScreenOn = persisted)
            }
        }

        viewModelScope.launch {
            settingsRepository.appLanguageFlow.collect { persisted ->
                _uiState.value = _uiState.value.copy(appLanguage = persisted)
            }
        }

        appLogger?.let { logger ->
            viewModelScope.launch {
                logger.entriesFlow.collect { entries ->
                    _uiState.value = _uiState.value.copy(logEntryCount = entries.size)
                }
            }
            viewModelScope.launch {
                logger.logFileSizeBytesFlow.collect { sizeBytes ->
                    _uiState.value = _uiState.value.copy(logFileSizeBytes = sizeBytes)
                }
            }
        }

         // Load persisted proxy config on creation, then apply MDM overrides on top.
        viewModelScope.launch {
            val config = settingsRepository.proxyConfigFlow.first()
            _uiState.update {
                it.copy(
                    proxyEnabled          = config.enabled,
                    proxyPacUrl           = config.pacUrl,
                    proxyLastTested       = config.lastTested,
                    proxyTestResult       = config.lastTestResult,
                    proxyLoggingEnabled  = config.loggingEnabled,
                )
            }
             // Sync logger toggle from persisted state
            proxyPacLogger.enabled = config.loggingEnabled

            // Apply MDM proxy defaults (overridable — user retains full control).
            managedConfigRepository?.let { repo ->
                repo.collectKey(this, { it.proxyEnabled }) { mdmEnabled ->
                    if (mdmEnabled != _uiState.value.proxyEnabled) {
                        _uiState.update { it.copy(proxyEnabled = mdmEnabled) }
                        saveCurrentProxyConfig()
                    }
                }
                repo.collectKey(this, { it.proxyPacUrl }) { mdmUrl ->
                    if (mdmUrl != _uiState.value.proxyPacUrl) {
                        proxyResolver.clearCache()
                        _uiState.update { it.copy(proxyPacUrl = mdmUrl, proxyPacUrlError = null) }
                        saveCurrentProxyConfig()
                    }
                }
                repo.collectKey(this, { it.proxyLoggingEnabled }) { mdmLogging ->
                    if (mdmLogging != _uiState.value.proxyLoggingEnabled) {
                        proxyPacLogger.enabled = mdmLogging
                        _uiState.update { it.copy(proxyLoggingEnabled = mdmLogging) }
                        saveCurrentProxyConfig()
                    }
                }
            }

            // Observe subsequent external changes to proxyConfigFlow (e.g. Quick-Edit sheet or tests).
            launch {
                settingsRepository.proxyConfigFlow.drop(1).collect { persisted ->
                    _uiState.update { current ->
                        val activeEdit = pacUrlDebounceJob?.isActive == true || current.proxyPacUrlError != null
                        current.copy(
                            proxyEnabled = persisted.enabled,
                            proxyPacUrl = if (activeEdit) current.proxyPacUrl else persisted.pacUrl,
                            proxyLastTested = persisted.lastTested,
                            proxyTestResult = persisted.lastTestResult,
                            proxyLoggingEnabled = persisted.loggingEnabled,
                        )
                    }
                    proxyPacLogger.enabled = persisted.loggingEnabled
                }
            }
         }

        managedConfigRepository?.let { repo ->
            viewModelScope.launch {
                repo.configFlow.collect { config ->
                    val locks = ManageMdmLocks.from(config)
                    val repoHasMdm = runCatching { repo.hasMdmConfig }.getOrDefault(false)
                    _uiState.update {
                        it.copy(
                            managedConfig = config,
                            mdmLocks = locks,
                            hasMdmConfig = config.hasAnyConfig() || repoHasMdm,
                        )
                    }
                }
            }
            viewModelScope.launch {
                try {
                    repo.isAppManagedFlow.collect { managed ->
                        _uiState.update { current ->
                            current.copy(hasMdmConfig = managed || current.managedConfig.hasAnyConfig())
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Relaxed MockK stubs in unit tests may leave isAppManagedFlow unstubbed.
                }
            }
            repo.collectKey(
                viewModelScope,
                { cfg ->
                    if (cfg.ipv6DnsResolution == null && cfg.ipv4DnsResolution == null) null
                    else cfg.ipv6DnsResolution to cfg.ipv4DnsResolution
                },
            ) { (rawMdmIpv6, rawMdmIpv4) ->
                val mdmIpv6 = rawMdmIpv6
                val mdmIpv4 = if (rawMdmIpv6 == true && rawMdmIpv4 == true) {
                    appLogger?.w(
                        LogCategory.MDM,
                        "MDM pushed both ipv6_dns_resolution and ipv4_dns_resolution as true; ipv6_dns_resolution takes precedence",
                    )
                    false
                } else {
                    rawMdmIpv4
                }
                when {
                    mdmIpv6 == true -> {
                        if (!_uiState.value.ipv6DnsResolution || _uiState.value.ipv4DnsResolution) {
                            _uiState.update {
                                it.copy(
                                    ipv6DnsResolution = true,
                                    ipv4DnsResolution = false,
                                    hasDeviceIpv6 = deviceIpv6Checker(),
                                )
                            }
                            settingsRepository.updateIpv6DnsResolution(true)
                        }
                    }
                    mdmIpv4 == true -> {
                        if (!_uiState.value.ipv4DnsResolution || _uiState.value.ipv6DnsResolution) {
                            _uiState.update {
                                it.copy(
                                    ipv4DnsResolution = true,
                                    ipv6DnsResolution = false,
                                    hasDeviceIpv4 = deviceIpv4Checker(),
                                )
                            }
                            settingsRepository.updateIpv4DnsResolution(true)
                        }
                    }
                    else -> {
                        if (mdmIpv6 == false && mdmIpv6 != _uiState.value.ipv6DnsResolution) {
                            _uiState.update {
                                it.copy(
                                    ipv6DnsResolution = false,
                                    hasDeviceIpv6 = deviceIpv6Checker(),
                                )
                            }
                            settingsRepository.updateIpv6DnsResolution(false)
                        }
                        if (mdmIpv4 == false && mdmIpv4 != _uiState.value.ipv4DnsResolution) {
                            _uiState.update {
                                it.copy(
                                    ipv4DnsResolution = false,
                                    hasDeviceIpv4 = deviceIpv4Checker(),
                                )
                            }
                            settingsRepository.updateIpv4DnsResolution(false)
                        }
                    }
                }
            }

            repo.collectKey(viewModelScope, { it.appLoggingEnabled }) { mdmAppLogging ->
                if (mdmAppLogging != _uiState.value.appLoggingEnabled) {
                    appLogger?.enabled = mdmAppLogging
                    _uiState.update { it.copy(appLoggingEnabled = mdmAppLogging) }
                    settingsRepository.updateAppLoggingEnabled(mdmAppLogging)
                }
            }

            repo.collectKey(viewModelScope, { it.appVerboseLoggingEnabled }) { mdmVerbose ->
                if (mdmVerbose != _uiState.value.appVerboseLoggingEnabled) {
                    appLogger?.verboseEnabled = mdmVerbose
                    _uiState.update { it.copy(appVerboseLoggingEnabled = mdmVerbose) }
                    settingsRepository.updateVerboseLoggingEnabled(mdmVerbose)
                }
            }

            repo.collectKey(viewModelScope, { it.bulkActionsKeepScreenOn }) { mdmKeepScreenOn ->
                if (mdmKeepScreenOn != _uiState.value.bulkActionsKeepScreenOn) {
                    _uiState.update { it.copy(bulkActionsKeepScreenOn = mdmKeepScreenOn) }
                    settingsRepository.updateBulkActionsKeepScreenOn(mdmKeepScreenOn)
                }
            }

            repo.collectKey(viewModelScope, { it.appLanguage }) { rawLang ->
                val mdmLang = AppLanguage.fromStorageValue(rawLang)
                if (mdmLang != _uiState.value.appLanguage) {
                    _uiState.update { it.copy(appLanguage = mdmLang) }
                    appContext?.let { AppLanguageManager.applyLanguage(it, mdmLang) }
                    settingsRepository.updateAppLanguage(mdmLang)
                }
            }

            repo.collectKey(
                viewModelScope,
                { cfg ->
                    if (cfg.dnsServerEnabled == null && cfg.dnsServer == null) null
                    else cfg.dnsServerEnabled to cfg.dnsServer
                },
            ) { (mdmEnabled, rawMdmDns) ->
                val validMdmDns = rawMdmDns?.let { raw ->
                    val trimmed = raw.trim()
                    if (DnsServerSpec.parse(trimmed, DnsServerSource.APP_SETTINGS) != null) {
                        trimmed
                    } else {
                        appLogger?.w(
                            LogCategory.MDM,
                            "Ignoring invalid MDM dns_server value: \"$trimmed\"",
                        )
                        null
                    }
                }

                // Backward compatibility: pushing a valid dns_server without dns_server_enabled auto-enables.
                // Explicit dns_server_enabled = false pre-stages the server as inactive.
                val targetEnabled = when {
                    mdmEnabled != null -> mdmEnabled
                    validMdmDns != null -> true
                    else -> null
                }

                val current = _uiState.value
                val newServer = validMdmDns ?: current.savedDnsServer
                val newEnabled = targetEnabled ?: current.dnsServerEnabled
                val serverChanged = validMdmDns != null && validMdmDns != current.savedDnsServer
                val enabledChanged = newEnabled != current.dnsServerEnabled

                if (serverChanged || enabledChanged) {
                    if (!newEnabled || serverChanged) {
                        dnsTestJob?.cancel()
                    }
                    proxyResolver.clearCache()
                    val nextLastTested = if (serverChanged) 0L else current.dnsLastTested
                    val nextTestResult = if (serverChanged) null else current.dnsTestResult
                    _uiState.update {
                        it.copy(
                            dnsServerEnabled = newEnabled,
                            dnsServerInput = if (serverChanged || !newEnabled) newServer else it.dnsServerInput,
                            savedDnsServer = newServer,
                            dnsServerError = if (serverChanged || !newEnabled) null else it.dnsServerError,
                            isTestingDns = if (!newEnabled || serverChanged) false else it.isTestingDns,
                            dnsTestResult = nextTestResult,
                            dnsLastTested = nextLastTested,
                        )
                    }
                    settingsRepository.saveCustomDnsConfig(
                        CustomDnsConfig(
                            enabled = newEnabled,
                            server = newServer,
                            lastTested = nextLastTested,
                            lastTestResult = nextTestResult,
                        )
                    )
                }
            }
        }
     }

    override fun onCleared() {
        super.onCleared()
        managedConfigRepository?.unregister()
    }

     // ── Timeout actions ──────────────────────────────────────────────────────

     /**
      * Called on every keystroke in the timeout text field.
      *
      * If [value] parses to a valid integer in [SettingsKeys.MIN_TIMEOUT_SECONDS]..[SettingsKeys.MAX_TIMEOUT_SECONDS],
      * the new value is immediately persisted and [isError] is cleared.
      * Otherwise [isError] is set so the UI can show inline feedback.
      */
    fun onTimeoutChange(value: String) {
         // Accept only numeric input (allow empty for backspace UX)
        val filtered = value.filter { it.isDigit() }.take(3)
        val parsed = filtered.toIntOrNull()
        val valid = parsed != null &&
                parsed >= SettingsKeys.MIN_TIMEOUT_SECONDS &&
                parsed <= SettingsKeys.MAX_TIMEOUT_SECONDS

         _uiState.value = _uiState.value.copy(
            timeoutInput = filtered,
            isError = parsed == null || parsed < SettingsKeys.MIN_TIMEOUT_SECONDS || parsed > SettingsKeys.MAX_TIMEOUT_SECONDS,
         )

        if (valid) {
            viewModelScope.launch {
                settingsRepository.updateTimeout(parsed!!)
             }
         }
     }

     /**
      * Reverts the text field to the last successfully saved value.
      *
      * Call this when the text field loses focus while still in an invalid state,
      * so the displayed value always reflects a real persisted setting.
      */
    fun revert() {
        val saved = _uiState.value.savedTimeout
         _uiState.value = _uiState.value.copy(
            timeoutInput = saved.toString(),
            isError = false,
         )
     }

    /**
     * Selects a validated operation timeout (clamped to `1..60 s`) and persists immediately.
     */
    fun onTimeoutSelect(seconds: Int) {
        val clamped = seconds.coerceIn(
            SettingsKeys.MIN_TIMEOUT_SECONDS,
            SettingsKeys.MAX_TIMEOUT_SECONDS,
        )
        _uiState.update {
            it.copy(
                timeoutInput = clamped.toString(),
                savedTimeout = clamped,
                isError = false,
            )
        }
        viewModelScope.launch {
            settingsRepository.updateTimeout(clamped)
        }
    }

    /**
     * Steps the current operation timeout by [delta] seconds, clamped to `1..60 s`.
     */
    fun onTimeoutStep(delta: Int) {
        onTimeoutSelect(_uiState.value.savedTimeout + delta)
    }

     // ── IPv6 / IPv4 DNS resolution actions ──────────────────────────────────

     /**
      * Toggles forced IPv6 AAAA DNS resolution and persists immediately.
      * Enabling IPv6 automatically clears forced IPv4 (mutually exclusive).
      */
    fun onIpv6DnsResolutionChange(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(
            ipv6DnsResolution = enabled,
            ipv4DnsResolution = if (enabled) false else _uiState.value.ipv4DnsResolution,
            hasDeviceIpv6 = deviceIpv6Checker(),
        )
        viewModelScope.launch {
            settingsRepository.updateIpv6DnsResolution(enabled)
        }
    }

     /**
      * Toggles forced IPv4 A-record DNS resolution and persists immediately.
      * Enabling IPv4 automatically clears forced IPv6 (mutually exclusive).
      */
    fun onIpv4DnsResolutionChange(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(
            ipv4DnsResolution = enabled,
            ipv6DnsResolution = if (enabled) false else _uiState.value.ipv6DnsResolution,
            hasDeviceIpv4 = deviceIpv4Checker(),
        )
        viewModelScope.launch {
            settingsRepository.updateIpv4DnsResolution(enabled)
        }
    }

    /**
     * 3-way DNS address family selector writing to the existing mutually exclusive
     * `ipv6_dns_resolution` and `ipv4_dns_resolution` preference keys.
     */
    fun onDnsAddressFamilyChange(family: DnsAddressFamily) {
        when (family) {
            DnsAddressFamily.SYSTEM -> {
                _uiState.update {
                    it.copy(
                        ipv6DnsResolution = false,
                        ipv4DnsResolution = false,
                        hasDeviceIpv6 = deviceIpv6Checker(),
                        hasDeviceIpv4 = deviceIpv4Checker(),
                    )
                }
                viewModelScope.launch {
                    settingsRepository.updateIpv6DnsResolution(false)
                    settingsRepository.updateIpv4DnsResolution(false)
                }
            }
            DnsAddressFamily.IPV4_ONLY -> onIpv4DnsResolutionChange(true)
            DnsAddressFamily.IPV6_ONLY -> onIpv6DnsResolutionChange(true)
        }
    }

    // ── Custom DNS Server actions ────────────────────────────────────────────

    /**
     * Toggles custom DNS server override on/off and persists immediately.
     * Turning off cancels any running test, reverts unpersisted invalid edits,
     * and purges cached PAC/DNS resolutions while preserving the saved server.
     */
    fun onDnsServerEnabledChange(enabled: Boolean) {
        if (!enabled) {
            dnsTestJob?.cancel()
        }
        _uiState.update { current ->
            if (!enabled) {
                current.copy(
                    dnsServerEnabled = false,
                    dnsServerInput = if (current.dnsServerError != null) current.savedDnsServer else current.dnsServerInput,
                    dnsServerError = null,
                    isTestingDns = false,
                )
            } else {
                current.copy(dnsServerEnabled = true)
            }
        }
        proxyResolver.clearCache()
        viewModelScope.launch {
            settingsRepository.updateDnsServerEnabled(enabled)
        }
    }

    fun onDnsServerChange(value: String) {
        val trimmed = value.trim()
        dnsTestJob?.cancel()
        if (trimmed.isEmpty()) {
            _uiState.update {
                it.copy(
                    dnsServerInput = "",
                    savedDnsServer = "",
                    dnsServerError = null,
                    isTestingDns = false,
                    dnsTestResult = null,
                    dnsLastTested = 0L,
                )
            }
            proxyResolver.clearCache()
            viewModelScope.launch {
                settingsRepository.updateDnsServer("")
            }
            return
        }

        val parsed = DnsServerSpec.parse(trimmed, DnsServerSource.APP_SETTINGS)
        if (parsed != null) {
            val serverChanged = trimmed != _uiState.value.savedDnsServer
            _uiState.update {
                it.copy(
                    dnsServerInput = value,
                    savedDnsServer = trimmed,
                    dnsServerError = null,
                    isTestingDns = false,
                    dnsTestResult = if (serverChanged) null else it.dnsTestResult,
                    dnsLastTested = if (serverChanged) 0L else it.dnsLastTested,
                )
            }
            proxyResolver.clearCache()
            viewModelScope.launch {
                settingsRepository.updateDnsServer(trimmed)
            }
        } else {
            _uiState.update {
                it.copy(
                    dnsServerInput = value,
                    dnsServerError = R.string.settings_dns_server_error,
                    isTestingDns = false,
                )
            }
        }
    }

    fun onDnsServerQuickPick(server: String) {
        if (!_uiState.value.dnsServerEnabled) return
        onDnsServerChange(server)
    }

    fun onClearDnsServer() {
        if (!_uiState.value.dnsServerEnabled) return
        onDnsServerChange("")
    }

    fun revertDnsServer() {
        val saved = _uiState.value.savedDnsServer
        _uiState.update {
            it.copy(
                dnsServerInput = saved,
                dnsServerError = null,
            )
        }
    }

    fun onUseDefaultCloudflareDnsAndRetest() {
        onDnsServerEnabledChange(true)
        onDnsServerQuickPick("1.1.1.1")
        onTestDnsServer()
    }

    fun onTestDnsServer() {
        val state = _uiState.value
        if (!state.dnsServerEnabled) return
        val spec = DnsServerSpec.parse(state.dnsServerInput.trim(), DnsServerSource.APP_SETTINGS)
            ?: return
        dnsTestJob?.cancel()
        _uiState.update { it.copy(isTestingDns = true, dnsTestResult = null) }
        dnsTestJob = viewModelScope.launch {
            val result = dnsServerTester(spec)
            val now = System.currentTimeMillis()
            if (result.success) {
                appLogger?.i(
                    LogCategory.DNS,
                    "DNS_TEST server=${spec.hostPort} result=SUCCESS rcode=${result.rcode ?: "NOERROR"} latency=${result.latencyMs}ms",
                )
            } else {
                val reason = result.errorDetail ?: result.rcode ?: "Unknown error"
                appLogger?.w(
                    LogCategory.DNS,
                    "DNS_TEST server=${spec.hostPort} result=FAIL latency=${result.latencyMs}ms reason=$reason",
                )
            }
            _uiState.update {
                it.copy(
                    isTestingDns = false,
                    dnsTestResult = result,
                    dnsLastTested = now,
                )
            }
            saveCurrentCustomDnsConfig(
                overrideServer = spec.displayString.takeIf { _uiState.value.savedDnsServer.isEmpty() } ?: _uiState.value.savedDnsServer,
                overrideLastTested = now,
                overrideTestResult = result,
            )
        }
    }

    private suspend fun saveCurrentCustomDnsConfig(
        overrideServer: String? = null,
        overrideLastTested: Long? = null,
        overrideTestResult: DnsServerTestResult? = null,
    ) {
        val state = _uiState.value
        settingsRepository.saveCustomDnsConfig(
            CustomDnsConfig(
                enabled = state.dnsServerEnabled,
                server = overrideServer ?: state.savedDnsServer,
                lastTested = overrideLastTested ?: state.dnsLastTested,
                lastTestResult = overrideTestResult ?: state.dnsTestResult,
            )
        )
    }

     // ── Proxy / PAC actions ──────────────────────────────────────────────────

     /**
      * Toggles proxy routing on/off and persists immediately.
      */
    fun onProxyEnabledChange(enabled: Boolean) {
         _uiState.value = _uiState.value.copy(proxyEnabled = enabled)
        viewModelScope.launch {
            saveCurrentProxyConfig()
         }
     }

     /**
      * Toggles between URL and File source modes for PAC configuration.
      * Clears the PAC URL when switching modes to avoid confusion.
      */
    fun onPacSourceModeChange(mode: PacSourceMode) {
         _uiState.value = _uiState.value.copy(
            pacSourceMode = mode,
            proxyPacUrl = "",       // Clear on switch to avoid stale content
            proxyPacUrlError = null,
         )
        proxyResolver.clearCache()
        viewModelScope.launch {
            saveCurrentProxyConfig()
         }
     }

     /**
      * Called when the user selects a local PAC file via SAF picker.
      * Copies the file content into app private storage on [ioDispatcher] while enforcing
      * [maxPacFileBytes] (1 MB), then stores the internal path.
      */
    fun onPacFileSelected(uri: Uri) {
        pacUrlDebounceJob?.cancel()
        pacFileCopyJob?.cancel()
        pacFileCopyJob = viewModelScope.launch {
            val outcome = withContext(ioDispatcher) {
                val storageDir = pacStorageDirProvider()
                    ?: return@withContext PacFileImportOutcome.CopyFailed
                val openStream = pacStreamOpener ?: { u: Uri ->
                    appContext?.contentResolver?.openInputStream(u)
                }
                val outputFile = File(storageDir, "saved-pac.pac")
                try {
                    val stream = openStream(uri)
                        ?: return@withContext PacFileImportOutcome.CopyFailed
                    stream.use { input ->
                        copyPacStreamBounded(input, outputFile, maxPacFileBytes)
                    }
                } catch (_: Exception) {
                    PacFileImportOutcome.CopyFailed
                }
            }

            when (outcome) {
                is PacFileImportOutcome.Success -> {
                    _uiState.update {
                        it.copy(
                            proxyPacUrl = outcome.absolutePath,
                            proxyPacUrlError = null,
                        )
                    }
                    proxyResolver.clearCache()
                    saveCurrentProxyConfig()
                }
                PacFileImportOutcome.TooLarge -> {
                    _uiState.update {
                        it.copy(
                            proxyPacUrl = "",
                            proxyPacUrlError = R.string.settings_pac_error_file_too_large,
                        )
                    }
                }
                PacFileImportOutcome.CopyFailed -> {
                    _uiState.update {
                        it.copy(
                            proxyPacUrl = "",
                            proxyPacUrlError = R.string.settings_pac_error_copy_failed,
                        )
                    }
                }
            }
        }
    }

     /**
      * Called on every keystroke in the PAC URL text field.
      *
      * Validation is debounced by 300 ms to avoid distracting the user
      * while they are still typing. Valid URLs are persisted; invalid
      * ones set [SettingsUiState.proxyPacUrlError].
      */
    fun onProxyPacUrlChange(url: String) {
         _uiState.value = _uiState.value.copy(
            proxyPacUrl = url,
            proxyPacUrlError = null, // clear error immediately while typing
         )

         // Clear proxy cache when URL changes
        proxyResolver.clearCache()

        pacUrlDebounceJob?.cancel()
        pacUrlDebounceJob = viewModelScope.launch {
            delay(300) // debounce

            val error = validatePacUrl(url, _uiState.value.pacSourceMode)
             _uiState.value = _uiState.value.copy(proxyPacUrlError = error)

            if (error == null) {
                saveCurrentProxyConfig()
             }
         }
     }

     /**
      * Tests proxy connectivity and updates the UI with the result.
      */
    fun testProxy() {
        testJob?.cancel()
         _uiState.value = _uiState.value.copy(isTestingProxy = true)

        testJob = viewModelScope.launch {
            val result = proxyResolver.testProxy()
            val now = System.currentTimeMillis()

             _uiState.value = _uiState.value.copy(
                isTestingProxy   = false,
                proxyTestResult = result.message,
                proxyLastTested = now,
             )

             // Persist test result
            saveCurrentProxyConfig(
                overrideLastTested = now,
                overrideTestResult = result.message,
             )
         }
     }

     // ── Proxy & App logging actions ──────────────────────────────────────────

     /**
      * Toggles proxy PAC logging on/off, updates the logger flag, and persists.
      */
    fun onProxyLoggingEnabledChange(enabled: Boolean) {
        proxyPacLogger.enabled = enabled
         _uiState.value = _uiState.value.copy(proxyLoggingEnabled = enabled)
        viewModelScope.launch {
            saveCurrentProxyConfig()
         }
     }

    fun onAppLoggingEnabledChange(enabled: Boolean) {
        appLogger?.enabled = enabled
        _uiState.value = _uiState.value.copy(appLoggingEnabled = enabled)
        viewModelScope.launch {
            settingsRepository.updateAppLoggingEnabled(enabled)
        }
    }

    fun onVerboseLoggingEnabledChange(enabled: Boolean) {
        appLogger?.verboseEnabled = enabled
        _uiState.value = _uiState.value.copy(appVerboseLoggingEnabled = enabled)
        viewModelScope.launch {
            settingsRepository.updateVerboseLoggingEnabled(enabled)
        }
    }

    fun onQuickLogPeekModeChange(mode: QuickLogPeekMode) {
        _uiState.value = _uiState.value.copy(quickLogPeekMode = mode)
        viewModelScope.launch {
            settingsRepository.updateQuickPeekMode(mode)
        }
    }

    fun onIncludeLogcatOnExportChange(include: Boolean) {
        _uiState.value = _uiState.value.copy(includeLogcatOnExport = include)
        viewModelScope.launch {
            settingsRepository.updateIncludeLogcatOnExport(include)
        }
    }

    // ── Bulk Actions actions ─────────────────────────────────────────────────

    /**
     * Toggles whether the device screen should stay awake while Bulk Actions are running.
     */
    fun onBulkActionsKeepScreenOnChange(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(bulkActionsKeepScreenOn = enabled)
        viewModelScope.launch {
            settingsRepository.updateBulkActionsKeepScreenOn(enabled)
        }
    }

    /**
     * Switches the app UI language between [AppLanguage.SYSTEM], [AppLanguage.ENGLISH],
     * and [AppLanguage.FRENCH], persisting it and invoking [onRecreateRequired] when an explicit
     * Activity recreation is needed (API 26–32).
     */
    fun onAppLanguageChange(language: AppLanguage, onRecreateRequired: () -> Unit = {}) {
        if (language == _uiState.value.appLanguage) return
        _uiState.value = _uiState.value.copy(appLanguage = language)
        val handledBySystemLocaleManager = appContext?.let { ctx ->
            AppLanguageManager.applyLanguage(ctx, language)
        } ?: false
        viewModelScope.launch {
            settingsRepository.updateAppLanguage(language)
            if (!handledBySystemLocaleManager) {
                onRecreateRequired()
            }
        }
    }

     /**
      * Clears both the unified application logs and proxy PAC logs.
      */
    fun onClearLogs() {
        proxyPacLogger.clear()
        appLogger?.clear()
        _uiState.value = _uiState.value.copy(
            logEntryCount = 0,
            logFileSizeBytes = 0L,
        )
     }

    /** Clears persisted query history across all network tools. */
    fun onClearAllHistories(onComplete: (() -> Unit)? = null) {
        viewModelScope.launch(ioDispatcher) {
            clearAllHistoriesAction?.invoke()
            withContext(Dispatchers.Main) {
                onComplete?.invoke()
            }
        }
    }

     // ── Private helpers ──────────────────────────────────────────────────────

     /**
      * Validates a PAC URL or file path string.
      *
      * @return A [@StringRes] error string resource ID, or `null` if the input is valid
      *         (or empty, since an empty value simply means "no proxy configured").
      */
    @StringRes
    internal fun validatePacUrl(url: String, mode: PacSourceMode = _uiState.value.pacSourceMode): Int? {
        if (url.isBlank()) return null

        when (mode) {
            PacSourceMode.URL -> {
                 // Existing HTTP/HTTPS URL validation...
                return try {
                    val parsed = java.net.URL(url)
                    when {
                        parsed.protocol !in listOf("http", "https") ->
                             R.string.settings_pac_error_protocol
                        parsed.host.isNullOrBlank() ->
                             R.string.settings_pac_error_no_hostname
                        else -> null
                     }
                 } catch (_: Exception) {
                     R.string.settings_pac_error_invalid_url
                 }
             }
            PacSourceMode.FILE -> {
                 // For file mode: internal paths from copy-to-storage are always valid.
                 // If user types a path manually, do basic validation (no tilde expansion).
                 // NOTE: No tilde expansion in Settings file mode — paths are literal.
                return try {
                    val resolvedPath = if (url.startsWith("content://")) {
                        android.net.Uri.parse(url).path ?: url
                     } else {
                        url
                     }

                     // Basic validation: must be a non-empty path
                    if (resolvedPath.isBlank() || resolvedPath == "/") {
                         R.string.settings_pac_error_invalid_path
                     } else {
                        null      // File existence checked at fetch time, not here
                     }
                 } catch (_: Exception) {
                     R.string.settings_pac_error_invalid_path
                 }
             }
        }
    }

     /**
      * Persists the current proxy config from UI state to DataStore.
      */
    private suspend fun saveCurrentProxyConfig(
        overrideLastTested: Long? = null,
        overrideTestResult: String? = null,
     ) {
        val state = _uiState.value
        settingsRepository.saveProxyConfig(
            ProxyConfig(
                enabled         = state.proxyEnabled,
                pacUrl          = state.proxyPacUrl,
                lastTested      = overrideLastTested ?: state.proxyLastTested,
                lastTestResult = overrideTestResult ?: state.proxyTestResult,
                loggingEnabled = state.proxyLoggingEnabled,
             )
         )
     }

    internal sealed class PacFileImportOutcome {
        data class Success(val absolutePath: String) : PacFileImportOutcome()
        data object TooLarge : PacFileImportOutcome()
        data object CopyFailed : PacFileImportOutcome()
    }

     // ── Factory ───────────────────────────────────────────────────────────────

    companion object {
        /**
         * Copies [input] into [destFile] atomically via a temporary sibling file while enforcing
         * [maxBytes] (default 1 MB). On overflow or error, deletes the temp file and leaves any
         * previously saved [destFile] untouched.
         */
        internal fun copyPacStreamBounded(
            input: InputStream,
            destFile: File,
            maxBytes: Int = ProxyResolver.MAX_PAC_SCRIPT_BYTES,
        ): PacFileImportOutcome {
            val parent = destFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return PacFileImportOutcome.CopyFailed
            }
            val tmpFile = File(parent ?: File("."), "${destFile.name}.tmp")
            return try {
                var totalBytes = 0
                var exceeded = false
                tmpFile.outputStream().use { output ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        totalBytes += read
                        if (totalBytes > maxBytes) {
                            exceeded = true
                            break
                        }
                        output.write(buffer, 0, read)
                    }
                }
                if (exceeded) {
                    runCatching { tmpFile.delete() }
                    return PacFileImportOutcome.TooLarge
                }
                if (destFile.exists()) {
                    runCatching { destFile.delete() }
                }
                val moved = tmpFile.renameTo(destFile) || runCatching {
                    tmpFile.copyTo(destFile, overwrite = true)
                    tmpFile.delete()
                    true
                }.getOrDefault(false)
                if (moved) {
                    PacFileImportOutcome.Success(destFile.absolutePath)
                } else {
                    runCatching { tmpFile.delete() }
                    PacFileImportOutcome.CopyFailed
                }
            } catch (_: Exception) {
                runCatching { tmpFile.delete() }
                PacFileImportOutcome.CopyFailed
            }
        }
         /** Creates a factory backed by the application-scoped [SettingsRepository]. */
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                 @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    return SettingsViewModel(
                        settingsRepository = container.settingsRepository,
                        proxyResolver = container.proxyResolver,
                        proxyPacLogger = container.proxyPacLogger,
                        appContext = container.appContext,
                        managedConfigRepository = container.managedConfigRepository,
                        appLogger = container.appLogger,
                        clearAllHistoriesAction = {
                            container.historyStores.clearAllHistories()
                        },
                    ) as T
                }
             }
     }
}
