package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.presets.CurlOption
import io.github.mobilutils.ntp_dig_ping_more.presets.CurlPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetConfiguration
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetController
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetUiState
import io.github.mobilutils.ntp_dig_ping_more.proxy.AndroidXJsEngine
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import io.github.mobilutils.ntp_dig_ping_more.settings.HistorySettingsSync
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

sealed class CurlUiState {
    data object Idle : CurlUiState()
    data object Loading : CurlUiState()
    data class Done(val result: CurlResult) : CurlUiState()
}

/**
 * UI state for the Smart Dual-Mode `--resolve` override editor in [CurlViewModel].
 */
data class CurlResolveUiState(
    val quickIpInput: String = "",
    val isCustomScope: Boolean = false,
    val customHost: String = "",
    val customPort: String = "",
    val stackedRules: List<CurlResolveRule> = emptyList(),
    val autoHost: String = CurlViewModel.DEFAULT_TARGET,
    val autoPort: Int = 443,
    val draftRule: CurlResolveRule? = null,
    val effectiveRules: List<CurlResolveRule> = emptyList(),
    @StringRes val validationErrorRes: Int? = null,
    val validationErrorArg: String? = null,
    val hasScopeMismatchWarning: Boolean = false,
) {
    val hasAnyRule: Boolean
        get() = effectiveRules.isNotEmpty() || quickIpInput.isNotBlank() || stackedRules.isNotEmpty()

    val isInputInvalid: Boolean
        get() = validationErrorRes != null

    val activeRuleCount: Int
        get() = effectiveRules.size
}

/**
 * ViewModel for the Curl HTTP/1.1 diagnostic screen.
 *
 * All form fields and checkbox state live in [StateFlow]s so they survive rotation.
 * IPv6 resolution and proxy routing obey global [SettingsRepository] preferences.
 */
class CurlViewModel(
    private val repository: CurlRepository,
    private val historyStore: CurlHistoryStore,
    private val settingsRepository: SettingsRepository? = null,
    private val defaultUserAgent: String = "ntp_dig_ping_more/1.0",
    private val proxyResolver: ProxyResolver? = null,
    private val presetRepository: PresetRepository? = null,
) : ViewModel() {

    companion object {
        const val DEFAULT_TARGET = "notes.phttp.com"
        private val HISTORY_TS_FMT = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss")

        /** Parses multi-line `Name: value` text into header pairs. */
        fun parseCustomHeaders(raw: String): List<Pair<String, String>> {
            if (raw.isBlank()) return emptyList()
            return raw.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapNotNull { line ->
                    val idx = line.indexOf(':')
                    if (idx <= 0) return@mapNotNull null
                    val name = line.substring(0, idx).trim()
                    val value = line.substring(idx + 1).trim()
                    if (name.isEmpty()) null else name to value
                }
                .toList()
        }

        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val appContext = context.applicationContext
                val settingsRepo = SettingsRepository(appContext)
                val hostResolver = AndroidHostResolver(appContext)
                val logger = ProxyPacLogger.getInstance(
                    logFile = appContext.filesDir.resolve("proxypac-logs.txt"),
                )
                val proxyResolver = ProxyResolver(
                    settingsRepository = settingsRepo,
                    jsEngine = AndroidXJsEngine(appContext, hostResolver = hostResolver),
                    logger = logger,
                    appContext = appContext,
                    hostResolver = hostResolver,
                )
                val versionName = runCatching {
                    appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "1.0"
                val ua = "ntp_dig_ping_more/$versionName"

                return CurlViewModel(
                    repository = CurlRepository(
                        proxyResolver = proxyResolver,
                        hostResolver = hostResolver,
                        defaultUserAgent = ua,
                    ),
                    historyStore = CurlHistoryStore(appContext),
                    settingsRepository = settingsRepo,
                    defaultUserAgent = ua,
                    proxyResolver = proxyResolver,
                    presetRepository = PresetRepository.getInstance(appContext),
                ) as T
            }
        }
    }

    private val _uiState = MutableStateFlow<CurlUiState>(CurlUiState.Idle)
    val uiState: StateFlow<CurlUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<UiText> = _snackbarEvents.asSharedFlow()

    private val _history = MutableStateFlow<List<CurlHistoryEntry>>(emptyList())
    val history: StateFlow<List<CurlHistoryEntry>> = _history.asStateFlow()

    private val _target = MutableStateFlow(DEFAULT_TARGET)
    val target: StateFlow<String> = _target.asStateFlow()

    private val _https = MutableStateFlow(true)
    val https: StateFlow<Boolean> = _https.asStateFlow()

    private val _verbose = MutableStateFlow(false)
    val verbose: StateFlow<Boolean> = _verbose.asStateFlow()

    private val _head = MutableStateFlow(false)
    val head: StateFlow<Boolean> = _head.asStateFlow()

    private val _include = MutableStateFlow(false)
    val include: StateFlow<Boolean> = _include.asStateFlow()

    private val _followRedirects = MutableStateFlow(false)
    val followRedirects: StateFlow<Boolean> = _followRedirects.asStateFlow()

    private val _insecure = MutableStateFlow(false)
    val insecure: StateFlow<Boolean> = _insecure.asStateFlow()

    private val _timing = MutableStateFlow(false)
    val timing: StateFlow<Boolean> = _timing.asStateFlow()

    private val _compressed = MutableStateFlow(false)
    val compressed: StateFlow<Boolean> = _compressed.asStateFlow()

    private val _resolveOption = MutableStateFlow(false)
    val resolveOption: StateFlow<Boolean> = _resolveOption.asStateFlow()

    private val _targetResolveError = MutableStateFlow<UiText?>(null)
    val targetResolveError: StateFlow<UiText?> = _targetResolveError.asStateFlow()

    private val _headersRaw = MutableStateFlow("")
    val headersRaw: StateFlow<String> = _headersRaw.asStateFlow()

    private val _userAgent = MutableStateFlow(defaultUserAgent)
    val userAgent: StateFlow<String> = _userAgent.asStateFlow()

    private val _resolveState = MutableStateFlow(CurlResolveUiState())
    val resolveState: StateFlow<CurlResolveUiState> = _resolveState.asStateFlow()

    private val _pseudoCommand = MutableStateFlow("")
    val pseudoCommand: StateFlow<String> = _pseudoCommand.asStateFlow()

    private var runJob: Job? = null

    val presetController: ToolPresetController = ToolPresetController(
        feature = PresetFeature.CURL,
        presetRepository = presetRepository,
        scope = viewModelScope,
        currentConfigProvider = ::currentPresetConfiguration,
        applyConfig = ::applyPresetConfig,
        notifyUser = { _snackbarEvents.tryEmit(it) },
    )
    val presetUiState: StateFlow<ToolPresetUiState> = presetController.uiState

    init {
        recomputeDerivedState(notifyPresetController = false)
        viewModelScope.launch {
            _history.value = historyStore.historyFlow.first()
        }
    }

    fun currentPresetConfiguration(): PresetConfiguration =
        presetConfigFromParams(
            target = _target.value,
            https = _https.value,
            verbose = _verbose.value,
            head = _head.value,
            include = _include.value,
            followRedirects = _followRedirects.value,
            insecure = _insecure.value,
            timing = _timing.value,
            compressed = _compressed.value,
            resolveOption = _resolveOption.value,
            resolveRules = _resolveState.value.effectiveRules.map { it.toCliSpec() },
            headers = parseCustomHeaders(_headersRaw.value),
            userAgent = _userAgent.value.trim().takeIf { it.isNotEmpty() && it != defaultUserAgent },
        )

    fun presetConfigFromHistory(entry: CurlHistoryEntry): CurlPresetConfig =
        presetConfigFromParams(
            target = entry.target,
            https = entry.https,
            verbose = entry.verbose,
            head = entry.head,
            include = entry.include,
            followRedirects = entry.followRedirects,
            insecure = entry.insecure,
            timing = entry.timing,
            compressed = entry.compressed,
            resolveOption = entry.resolveOption,
            resolveRules = entry.resolveRules,
            headers = parseCustomHeaders(entry.headersRaw),
            userAgent = entry.userAgent.trim().takeIf { it.isNotEmpty() && it != defaultUserAgent },
        )

    private fun presetConfigFromParams(
        target: String,
        https: Boolean,
        verbose: Boolean,
        head: Boolean,
        include: Boolean,
        followRedirects: Boolean,
        insecure: Boolean,
        timing: Boolean,
        compressed: Boolean,
        resolveOption: Boolean,
        resolveRules: List<String>,
        headers: List<Pair<String, String>>,
        userAgent: String?,
    ): CurlPresetConfig {
        val options = buildSet {
            if (verbose) add(CurlOption.VERBOSE)
            if (head) add(CurlOption.HEAD)
            if (include) add(CurlOption.INCLUDE_HEADERS)
            if (followRedirects) add(CurlOption.FOLLOW_REDIRECTS)
            if (insecure) add(CurlOption.INSECURE)
            if (timing) add(CurlOption.TIMING)
            if (compressed) add(CurlOption.COMPRESSED)
        }
        return CurlPresetConfig(
            target = target.trim().replaceFirst(Regex("^(?i)https?://"), ""),
            https = https,
            options = options,
            resolveTargetMode = resolveOption,
            resolveRules = resolveRules,
            headers = headers,
            userAgent = userAgent,
        )
    }

    private fun applyPresetConfig(config: PresetConfiguration) {
        if (config !is CurlPresetConfig) return
        _target.value = config.target
        _https.value = config.https
        _verbose.value = CurlOption.VERBOSE in config.options
        _head.value = CurlOption.HEAD in config.options
        _include.value = CurlOption.INCLUDE_HEADERS in config.options
        _followRedirects.value = CurlOption.FOLLOW_REDIRECTS in config.options
        _insecure.value = CurlOption.INSECURE in config.options
        _timing.value = CurlOption.TIMING in config.options
        _compressed.value = CurlOption.COMPRESSED in config.options
        _headersRaw.value = config.headers.joinToString("\n") { (k, v) -> "$k: $v" }
        _userAgent.value = config.userAgent ?: defaultUserAgent
        _resolveOption.value = config.resolveTargetMode
        _targetResolveError.value = null
        _uiState.value = CurlUiState.Idle
        _resolveState.value = buildResolveUiState(
            target = config.target,
            https = config.https,
            resolveOption = config.resolveTargetMode,
            resolveRules = config.resolveRules,
        )
        recomputeDerivedState(notifyPresetController = false)
    }

    fun onTargetChange(rawValue: String) {
        _targetResolveError.value = null
        if (_uiState.value is CurlUiState.Done) {
            _uiState.value = CurlUiState.Idle
        }

        val trimmedLeading = rawValue.trimStart()
        val stripped = when {
            trimmedLeading.startsWith("https://", ignoreCase = true) -> {
                _https.value = true
                trimmedLeading.substring(8)
            }
            trimmedLeading.startsWith("http://", ignoreCase = true) -> {
                _https.value = false
                trimmedLeading.substring(7)
            }
            else -> rawValue
        }
        _target.value = stripped
        recomputeDerivedState()
    }

    fun onHttpsChange(checked: Boolean) { _https.value = checked; recomputeDerivedState() }
    fun onVerboseChange(checked: Boolean) { _verbose.value = checked; recomputeDerivedState() }
    fun onHeadChange(checked: Boolean) { _head.value = checked; recomputeDerivedState() }
    fun onIncludeChange(checked: Boolean) { _include.value = checked; recomputeDerivedState() }
    fun onFollowRedirectsChange(checked: Boolean) { _followRedirects.value = checked; recomputeDerivedState() }
    fun onInsecureChange(checked: Boolean) { _insecure.value = checked; recomputeDerivedState() }
    fun onTimingChange(checked: Boolean) { _timing.value = checked; recomputeDerivedState() }
    fun onCompressedChange(checked: Boolean) { _compressed.value = checked; recomputeDerivedState() }

    fun onResolveOptionChange(checked: Boolean) {
        _resolveOption.value = checked
        _targetResolveError.value = null
        if (_uiState.value is CurlUiState.Done) {
            _uiState.value = CurlUiState.Idle
        }
        recomputeDerivedState()
    }

    /** Clears all options inside the Options dropdown while keeping [https] untouched. */
    fun clearDropdownOptions() {
        _verbose.value = false
        _head.value = false
        _include.value = false
        _followRedirects.value = false
        _insecure.value = false
        _timing.value = false
        _compressed.value = false
        _resolveOption.value = false
        _targetResolveError.value = null
        recomputeDerivedState()
    }

    fun onHeadersRawChange(value: String) { _headersRaw.value = value; recomputeDerivedState() }
    fun onUserAgentChange(value: String) { _userAgent.value = value; recomputeDerivedState() }

    /**
     * Updates the quick IP override field, supporting smart paste of full CLI specs
     * such as `example.com:443:192.168.1.100` or `--resolve example.com:443:192.168.1.100`.
     */
    fun onResolveIpChange(rawValue: String) {
        val current = _resolveState.value
        val cleaned = rawValue.trim()
            .replaceFirst(Regex("^--resolve(?:=|\\s+)", RegexOption.IGNORE_CASE), "")
            .trim()

        val looksLikeIpOnly = cleaned.isNotEmpty() && cleaned.split(',')
            .map { it.trim() }
            .all { it.isNotEmpty() && DnsResolutionHelper.parseLiteralAddress(it) != null }

        if (!looksLikeIpOnly && cleaned.isNotEmpty()) {
            val pastedRule = runCatching { CurlResolveRule.parse(cleaned) }.getOrNull()
            if (pastedRule != null) {
                val matchesAuto = pastedRule.host.equals(current.autoHost, ignoreCase = true) &&
                    pastedRule.port == current.autoPort
                _resolveState.value = if (matchesAuto) {
                    current.copy(
                        quickIpInput = pastedRule.addresses.joinToString(","),
                        isCustomScope = false,
                        customHost = "",
                        customPort = "",
                    )
                } else {
                    current.copy(
                        quickIpInput = pastedRule.addresses.joinToString(","),
                        isCustomScope = true,
                        customHost = pastedRule.host,
                        customPort = pastedRule.port.toString(),
                    )
                }
                recomputeDerivedState()
                return
            }
        }

        _resolveState.value = current.copy(quickIpInput = rawValue)
        recomputeDerivedState()
    }

    fun onToggleResolveCustomScope() {
        val current = _resolveState.value
        _resolveState.value = if (current.isCustomScope) {
            current.copy(isCustomScope = false, customHost = "", customPort = "")
        } else {
            current.copy(
                isCustomScope = true,
                customHost = current.autoHost,
                customPort = current.autoPort.toString(),
            )
        }
        recomputeDerivedState()
    }

    fun onResolveCustomHostChange(value: String) {
        _resolveState.value = _resolveState.value.copy(customHost = value)
        recomputeDerivedState()
    }

    fun onResolveCustomPortChange(value: String) {
        val filtered = value.filter { it.isDigit() }.take(5)
        _resolveState.value = _resolveState.value.copy(customPort = filtered)
        recomputeDerivedState()
    }

    /** Pins the valid draft rule into the stacked rules list and resets the quick editor. */
    fun addCurrentResolveRule() {
        val current = _resolveState.value
        val draft = current.draftRule ?: return
        val updatedStacked = current.stackedRules.filterNot {
            it.port == draft.port &&
                CurlResolveRule.normalizeHostForMatch(it.host)
                    .equals(CurlResolveRule.normalizeHostForMatch(draft.host), ignoreCase = true)
        } + draft
        _resolveState.value = current.copy(
            quickIpInput = "",
            isCustomScope = false,
            customHost = "",
            customPort = "",
            stackedRules = updatedStacked,
        )
        recomputeDerivedState()
    }

    fun removeStackedResolveRule(rule: CurlResolveRule) {
        val current = _resolveState.value
        _resolveState.value = current.copy(
            stackedRules = current.stackedRules.filterNot { it == rule },
        )
        recomputeDerivedState()
    }

    fun clearAllResolveRules() {
        _resolveState.value = _resolveState.value.copy(
            quickIpInput = "",
            isCustomScope = false,
            customHost = "",
            customPort = "",
            stackedRules = emptyList(),
        )
        recomputeDerivedState()
    }

    fun run() {
        run(replayEntry = null)
    }

    private fun run(replayEntry: CurlHistoryEntry?) {
        val rawTarget = _target.value.trim()
        if (rawTarget.isEmpty()) return

        val currentResolve = _resolveState.value
        if (currentResolve.isInputInvalid) {
            _uiState.value = CurlUiState.Done(
                CurlResult(
                    lines = listOf(CurlLine(CurlLineKind.ERROR, "curl: (3) Invalid --resolve rule")),
                    curlExitCode = 3,
                )
            )
            return
        }

        val snapshotResolveOption = _resolveOption.value
        val parsedHost: String
        val parsedPort: Int?
        val parsedPath: String
        val parsedHttpsFromScheme: Boolean?
        val snapshotResolveRules: List<CurlResolveRule>

        if (snapshotResolveOption) {
            when (val resTarget = CurlRepository.parseResolveTarget(rawTarget)) {
                is ResolveTargetParseResult.Error -> {
                    val (uiErr, diagMsg) = mapResolveTargetError(resTarget)
                    _targetResolveError.value = uiErr
                    _uiState.value = CurlUiState.Done(
                        CurlResult(
                            lines = listOf(CurlLine(CurlLineKind.ERROR, "curl: (3) $diagMsg")),
                            curlExitCode = 3,
                        )
                    )
                    return
                }
                is ResolveTargetParseResult.Success -> {
                    _targetResolveError.value = null
                    parsedHost = resTarget.host
                    parsedPort = resTarget.port
                    parsedPath = resTarget.path
                    parsedHttpsFromScheme = resTarget.httpsFromScheme
                    snapshotResolveRules = mergeResolveRules(currentResolve.effectiveRules, resTarget.rule)
                }
            }
        } else {
            _targetResolveError.value = null
            val parsed = try {
                CurlRepository.parseTarget(rawTarget)
            } catch (e: Exception) {
                _uiState.value = CurlUiState.Done(
                    CurlResult(
                        lines = listOf(CurlLine(CurlLineKind.ERROR, "curl: (3) ${e.message ?: "Invalid target"}")),
                        curlExitCode = 3,
                    )
                )
                return
            }
            parsedHost = parsed.host
            parsedPort = parsed.port
            parsedPath = parsed.path
            parsedHttpsFromScheme = parsed.httpsFromScheme
            snapshotResolveRules = currentResolve.effectiveRules
        }

        val effectiveHttps = parsedHttpsFromScheme ?: _https.value
        if (parsedHttpsFromScheme != null) {
            _https.value = parsedHttpsFromScheme
            recomputeDerivedState()
        }

        val snapshotTarget = rawTarget
            .replaceFirst(Regex("^(?i)https?://"), "")
        val snapshotVerbose = _verbose.value
        val snapshotHead = _head.value
        val snapshotInclude = _include.value
        val snapshotFollowRedirects = _followRedirects.value
        val snapshotInsecure = _insecure.value
        val snapshotTiming = _timing.value
        val snapshotCompressed = _compressed.value
        val snapshotHeadersRaw = _headersRaw.value
        val snapshotUserAgent = _userAgent.value
        val effectivePort = parsedPort ?: if (effectiveHttps) 443 else 80
        val initialHopMatchedResolve = snapshotResolveRules.any { it.matches(parsedHost, effectivePort) }

        runJob?.cancel()
        _uiState.value = CurlUiState.Loading

        runJob = viewModelScope.launch {
            if (replayEntry != null && !initialHopMatchedResolve) {
                val scheme = if (replayEntry.https) "https://" else "http://"
                HistorySettingsSync.syncForReplay(
                    settingsRepository = settingsRepository,
                    hostOrUrl = replayEntry.target,
                    wantIpv6 = replayEntry.isIpv6,
                    wantProxy = replayEntry.proxyUsed,
                    proxyResolver = proxyResolver,
                    proxyTargetUrl = "$scheme${replayEntry.target}",
                    wantForceIpv4 = replayEntry.forceIpv4,
                )?.let { _snackbarEvents.tryEmit(it) }
            }

            val globalFamily = SettingsRepository.resolveDnsAddressFamily(settingsRepository)
            val targetFamily = if (replayEntry != null) {
                globalFamily
            } else {
                presetController.effectiveAddressFamily(globalFamily)
            }
            val globalTimeoutSec = runCatching {
                settingsRepository?.timeoutSecondsFlow?.first()
            }.getOrNull() ?: SettingsKeys.DEFAULT_TIMEOUT_SECONDS

            val request = CurlRequest(
                host = parsedHost,
                port = parsedPort,
                path = parsedPath,
                https = effectiveHttps,
                verbose = snapshotVerbose,
                head = snapshotHead,
                include = snapshotInclude,
                followRedirects = snapshotFollowRedirects,
                insecure = snapshotInsecure,
                timing = snapshotTiming,
                compressed = snapshotCompressed,
                forceIpv6 = targetFamily == DnsAddressFamily.IPV6_ONLY,
                forceIpv4 = targetFamily == DnsAddressFamily.IPV4_ONLY,
                method = null,
                headers = parseCustomHeaders(snapshotHeadersRaw),
                userAgent = snapshotUserAgent.trim().ifEmpty { defaultUserAgent },
                maxTimeSec = globalTimeoutSec,
                resolveRules = snapshotResolveRules,
            )

            try {
                val result = repository.execute(request)
                _uiState.value = CurlUiState.Done(result)
                saveHistory(
                    target = snapshotTarget,
                    https = effectiveHttps,
                    verbose = snapshotVerbose,
                    head = snapshotHead,
                    include = snapshotInclude,
                    followRedirects = snapshotFollowRedirects,
                    insecure = snapshotInsecure,
                    timing = snapshotTiming,
                    compressed = snapshotCompressed,
                    headersRaw = snapshotHeadersRaw,
                    userAgent = snapshotUserAgent,
                    resolveOption = snapshotResolveOption,
                    resolveRules = snapshotResolveRules,
                    result = result,
                )
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    fun stop() {
        runJob?.cancel()
        runJob = null
        _uiState.value = CurlUiState.Idle
    }

    fun selectHistoryEntry(entry: CurlHistoryEntry) {
        _target.value = entry.target
        _https.value = entry.https
        _verbose.value = entry.verbose
        _head.value = entry.head
        _include.value = entry.include
        _followRedirects.value = entry.followRedirects
        _insecure.value = entry.insecure
        _timing.value = entry.timing
        _compressed.value = entry.compressed
        _headersRaw.value = entry.headersRaw
        _userAgent.value = entry.userAgent
        _resolveOption.value = entry.resolveOption
        _targetResolveError.value = null

        _resolveState.value = buildResolveUiState(
            target = entry.target,
            https = entry.https,
            resolveOption = entry.resolveOption,
            resolveRules = entry.resolveRules,
        )
        recomputeDerivedState()
        run(replayEntry = entry)
    }

    private fun buildResolveUiState(
        target: String,
        https: Boolean,
        resolveOption: Boolean,
        resolveRules: List<String>,
    ): CurlResolveUiState {
        val parsedRules = resolveRules.mapNotNull { spec ->
            runCatching { CurlResolveRule.parse(spec) }.getOrNull()
        }
        if (resolveOption) {
            val targetRule = (CurlRepository.parseResolveTarget(target) as? ResolveTargetParseResult.Success)?.rule
            val extraRules = if (targetRule != null) {
                parsedRules.filterNot {
                    it.port == targetRule.port &&
                        CurlResolveRule.normalizeHostForMatch(it.host)
                            .equals(CurlResolveRule.normalizeHostForMatch(targetRule.host), ignoreCase = true)
                }
            } else {
                parsedRules
            }
            return CurlResolveUiState(stackedRules = extraRules)
        }
        val targetScope = computeTargetScope(target, https)
        return when {
            parsedRules.isEmpty() -> CurlResolveUiState()
            parsedRules.size == 1 && targetScope != null &&
                parsedRules.first().host.equals(targetScope.first, ignoreCase = true) &&
                parsedRules.first().port == targetScope.second -> {
                CurlResolveUiState(
                    quickIpInput = parsedRules.first().addresses.joinToString(","),
                )
            }
            parsedRules.size == 1 -> {
                val only = parsedRules.first()
                CurlResolveUiState(
                    quickIpInput = only.addresses.joinToString(","),
                    isCustomScope = true,
                    customHost = only.host,
                    customPort = only.port.toString(),
                )
            }
            else -> CurlResolveUiState(stackedRules = parsedRules)
        }
    }

    private suspend fun saveHistory(
        target: String,
        https: Boolean,
        verbose: Boolean,
        head: Boolean,
        include: Boolean,
        followRedirects: Boolean,
        insecure: Boolean,
        timing: Boolean,
        compressed: Boolean,
        headersRaw: String,
        userAgent: String,
        resolveOption: Boolean,
        resolveRules: List<CurlResolveRule>,
        result: CurlResult,
    ) {
        val statusLabel = when {
            result.curlExitCode == 0 && result.httpStatus != null -> "HTTP ${result.httpStatus}"
            result.curlExitCode != 0 -> "curl (${result.curlExitCode})"
            else -> "Error"
        }
        val entry = CurlHistoryEntry(
            timestamp = LocalDateTime.now().format(HISTORY_TS_FMT),
            target = target,
            https = https,
            verbose = verbose,
            head = head,
            include = include,
            followRedirects = followRedirects,
            insecure = insecure,
            timing = timing,
            compressed = compressed,
            headersRaw = headersRaw,
            userAgent = userAgent,
            statusLabel = statusLabel,
            proxyUsed = result.proxyUsed,
            isIpv6 = result.isIpv6,
            resolveOption = resolveOption,
            resolveRules = resolveRules.map { it.toCliSpec() },
            forceIpv4 = result.isForcedIpv4,
        )
        val updated = (listOf(entry) + _history.value.filterNot { it.hasSameParameters(entry) })
            .take(CurlHistoryStore.MAX_ENTRIES)
        _history.value = updated
        historyStore.save(updated)
    }

    // ── Derived --resolve & pseudo-command helpers ────────────────────────────

    private fun mapResolveTargetError(error: ResolveTargetParseResult.Error): Pair<UiText, String> = when (error) {
        is ResolveTargetParseResult.Error.MissingFormat ->
            UiText.Res(R.string.curl_resolve_target_error_format) to
                "Invalid --resolve target. Expected host:port:ip or host/path:port:ip1,ip2"
        is ResolveTargetParseResult.Error.UnsupportedScheme ->
            UiText.Res(R.string.curl_resolve_target_error_scheme, listOf(error.scheme)) to
                "Unsupported URL scheme: ${error.scheme}"
        is ResolveTargetParseResult.Error.InvalidHost ->
            UiText.Res(R.string.curl_resolve_target_error_host, listOf(error.host)) to
                "Invalid host '${error.host}' in --resolve target. Expected host:port:ip"
        is ResolveTargetParseResult.Error.InvalidPort ->
            UiText.Res(R.string.curl_resolve_target_error_port, listOf(error.port)) to
                "Invalid port '${error.port}' in --resolve target (must be 1-65535). Expected host:port:ip"
        is ResolveTargetParseResult.Error.InvalidIp ->
            UiText.Res(R.string.curl_resolve_target_error_ip, listOf(error.ip)) to
                "Invalid IP '${error.ip}' in --resolve target. Expected literal IPv4/IPv6 (host:port:ip)"
    }

    private fun mergeResolveRules(
        baseRules: List<CurlResolveRule>,
        primaryRule: CurlResolveRule?,
    ): List<CurlResolveRule> {
        if (primaryRule == null) return baseRules
        val filtered = baseRules.filterNot {
            it.port == primaryRule.port &&
                CurlResolveRule.normalizeHostForMatch(it.host)
                    .equals(CurlResolveRule.normalizeHostForMatch(primaryRule.host), ignoreCase = true)
        }
        return filtered + primaryRule
    }

    private fun computeTargetScope(targetRaw: String, https: Boolean): Pair<String, Int>? {
        val trimmed = targetRaw.trim()
        if (trimmed.isEmpty()) return null
        if (_resolveOption.value) {
            val res = CurlRepository.parseResolveTarget(trimmed)
            if (res is ResolveTargetParseResult.Success) {
                return CurlResolveRule.normalizeHostForMatch(res.host) to res.port
            }
        }
        return runCatching {
            val parsed = CurlRepository.parseTarget(trimmed)
            val effectiveHttps = parsed.httpsFromScheme ?: https
            val effectivePort = parsed.port ?: if (effectiveHttps) 443 else 80
            CurlResolveRule.normalizeHostForMatch(parsed.host) to effectivePort
        }.getOrNull()
    }

    private fun recomputeDerivedState(notifyPresetController: Boolean = true) {
        val rawTarget = _target.value
        val httpsVal = _https.value
        val scope = computeTargetScope(rawTarget, httpsVal)
        val autoHost = scope?.first?.ifEmpty { DEFAULT_TARGET } ?: DEFAULT_TARGET
        val autoPort = scope?.second ?: if (httpsVal) 443 else 80

        val current = _resolveState.value
        val trimmedIp = current.quickIpInput.trim()

        var errorRes: Int? = null
        var errorArg: String? = null
        var draftRule: CurlResolveRule? = null

        val effectiveHost = if (current.isCustomScope) {
            current.customHost.trim().removePrefix("[").removeSuffix("]")
        } else {
            autoHost
        }
        val effectivePortStr = if (current.isCustomScope) {
            current.customPort.trim()
        } else {
            autoPort.toString()
        }

        if (current.isCustomScope && effectivePortStr.isNotEmpty() && trimmedIp.isEmpty()) {
            val portNum = effectivePortStr.toIntOrNull()
            if (portNum == null || portNum !in 1..65535) {
                errorRes = R.string.curl_resolve_error_invalid_port
            }
        }

        if (trimmedIp.isNotEmpty()) {
            if (current.isCustomScope) {
                val hostValid = effectiveHost == "*" ||
                    (effectiveHost.isNotEmpty() && !effectiveHost.any { it.isWhitespace() } && !effectiveHost.contains('/'))
                val portNum = effectivePortStr.toIntOrNull()?.takeIf { it in 1..65535 }
                if (!hostValid) {
                    errorRes = R.string.curl_resolve_error_invalid_host
                } else if (portNum == null) {
                    errorRes = R.string.curl_resolve_error_invalid_port
                }
            }

            if (errorRes == null) {
                val tokens = trimmedIp.split(',').map { it.trim() }
                val badToken = tokens.firstOrNull { it.isEmpty() || DnsResolutionHelper.parseLiteralAddress(it) == null }
                if (badToken != null) {
                    errorRes = R.string.curl_resolve_error_invalid_ip
                    errorArg = badToken
                } else {
                    val portNum = effectivePortStr.toIntOrNull() ?: autoPort
                    val normalizedAddrs = tokens.map { it.removePrefix("[").removeSuffix("]") }
                    draftRule = CurlResolveRule(
                        host = effectiveHost.ifEmpty { autoHost },
                        port = portNum,
                        addresses = normalizedAddrs,
                    )
                }
            }
        }

        val combinedRules = buildList {
            addAll(current.stackedRules)
            if (draftRule != null) {
                add(draftRule)
            }
        }

        val hasMismatch = combinedRules.isNotEmpty() && scope != null &&
            combinedRules.none { it.matches(scope.first, scope.second) }

        _resolveState.value = current.copy(
            autoHost = autoHost,
            autoPort = autoPort,
            draftRule = draftRule,
            effectiveRules = combinedRules,
            validationErrorRes = errorRes,
            validationErrorArg = errorArg,
            hasScopeMismatchWarning = hasMismatch,
        )

        _pseudoCommand.value = buildPseudoCommand(combinedRules)
        if (notifyPresetController) {
            presetController.onFormChanged()
        }
    }

    private fun buildPseudoCommand(advancedResolveRules: List<CurlResolveRule>): String {
        val parts = mutableListOf("curl")

        val shortFlags = buildString {
            if (_verbose.value) append('v')
            if (_head.value) append('I')
            if (_include.value) append('i')
            if (_followRedirects.value) append('L')
            if (_insecure.value) append('k')
            if (_timing.value) append('w')
        }
        if (shortFlags.isNotEmpty()) {
            parts.add("-$shortFlags")
        }
        if (_compressed.value) {
            parts.add("--compressed")
        }

        val rawTarget = _target.value.trim()
        val parsedResolveTarget = if (_resolveOption.value && rawTarget.isNotEmpty()) {
            CurlRepository.parseResolveTarget(rawTarget) as? ResolveTargetParseResult.Success
        } else {
            null
        }
        val effectiveRules = mergeResolveRules(advancedResolveRules, parsedResolveTarget?.rule)

        effectiveRules.forEach { rule ->
            parts.add("--resolve")
            parts.add(rule.toCliSpec())
        }

        parseCustomHeaders(_headersRaw.value).forEach { (name, value) ->
            parts.add("-H")
            parts.add(quoteShellArg("$name: $value"))
        }

        val ua = _userAgent.value.trim()
        if (ua.isNotEmpty() && ua != defaultUserAgent) {
            parts.add("-A")
            parts.add(quoteShellArg(ua))
        }

        if (rawTarget.isNotEmpty()) {
            if (parsedResolveTarget != null) {
                val effectiveHttps = parsedResolveTarget.httpsFromScheme ?: _https.value
                val scheme = if (effectiveHttps) "https://" else "http://"
                val isDefaultPort = (effectiveHttps && parsedResolveTarget.port == 443) ||
                    (!effectiveHttps && parsedResolveTarget.port == 80)
                val formattedHost = if (parsedResolveTarget.host.contains(":")) {
                    "[${parsedResolveTarget.host}]"
                } else {
                    parsedResolveTarget.host
                }
                val hostPort = if (isDefaultPort) formattedHost else "$formattedHost:${parsedResolveTarget.port}"
                val cleanPath = if (parsedResolveTarget.path == "/") "" else parsedResolveTarget.path
                parts.add(quoteShellArg("$scheme$hostPort$cleanPath"))
            } else {
                val parsed = runCatching { CurlRepository.parseTarget(rawTarget) }.getOrNull()
                val effectiveHttps = parsed?.httpsFromScheme ?: _https.value
                val scheme = if (effectiveHttps) "https://" else "http://"
                val cleanTarget = rawTarget.replaceFirst(Regex("^(?i)https?://"), "")
                parts.add(quoteShellArg("$scheme$cleanTarget"))
            }
        }

        return parts.joinToString(" ")
    }

    private fun quoteShellArg(arg: String): String {
        if (arg.isEmpty()) return "\"\""
        val safe = arg.all { ch ->
            ch.isLetterOrDigit() || ch in "-._~:/?#[]@!$&'()*+,;="
        }
        if (safe && !arg.contains('\'')) return arg
        val escaped = arg.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }
}
