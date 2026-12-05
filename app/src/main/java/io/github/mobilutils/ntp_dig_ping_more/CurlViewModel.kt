package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.proxy.AndroidXJsEngine
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
                ) as T
            }
        }
    }

    private val _uiState = MutableStateFlow<CurlUiState>(CurlUiState.Idle)
    val uiState: StateFlow<CurlUiState> = _uiState.asStateFlow()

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

    private val _headersRaw = MutableStateFlow("")
    val headersRaw: StateFlow<String> = _headersRaw.asStateFlow()

    private val _userAgent = MutableStateFlow(defaultUserAgent)
    val userAgent: StateFlow<String> = _userAgent.asStateFlow()

    private val _method = MutableStateFlow("")
    val method: StateFlow<String> = _method.asStateFlow()

    private val _maxTimeSec = MutableStateFlow(SettingsKeys.DEFAULT_TIMEOUT_SECONDS.toString())
    val maxTimeSec: StateFlow<String> = _maxTimeSec.asStateFlow()

    private var maxTimeEditedByUser = false
    private var runJob: Job? = null

    init {
        viewModelScope.launch {
            _history.value = historyStore.historyFlow.first()
        }
        settingsRepository?.let { repo ->
            viewModelScope.launch {
                repo.timeoutSecondsFlow.collect { timeoutSec ->
                    if (!maxTimeEditedByUser) {
                        _maxTimeSec.value = timeoutSec.toString()
                    }
                }
            }
        }
    }

    fun onTargetChange(rawValue: String) {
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
        if (_uiState.value is CurlUiState.Done) {
            _uiState.value = CurlUiState.Idle
        }
    }

    fun onHttpsChange(checked: Boolean) { _https.value = checked }
    fun onVerboseChange(checked: Boolean) { _verbose.value = checked }
    fun onHeadChange(checked: Boolean) {
        _head.value = checked
        if (checked && _method.value.isNotBlank() && !_method.value.trim().equals("HEAD", ignoreCase = true)) {
            _method.value = ""
        }
    }
    fun onIncludeChange(checked: Boolean) { _include.value = checked }
    fun onFollowRedirectsChange(checked: Boolean) { _followRedirects.value = checked }
    fun onInsecureChange(checked: Boolean) { _insecure.value = checked }
    fun onTimingChange(checked: Boolean) { _timing.value = checked }
    fun onCompressedChange(checked: Boolean) { _compressed.value = checked }

    /** Clears all options inside the Options dropdown while keeping [https] untouched. */
    fun clearDropdownOptions() {
        _verbose.value = false
        _head.value = false
        _include.value = false
        _followRedirects.value = false
        _insecure.value = false
        _timing.value = false
        _compressed.value = false
    }

    fun onHeadersRawChange(value: String) { _headersRaw.value = value }
    fun onUserAgentChange(value: String) { _userAgent.value = value }
    fun onMethodChange(value: String) {
        _method.value = value
        val trimmed = value.trim()
        if (trimmed.isNotEmpty() && !trimmed.equals("HEAD", ignoreCase = true) && _head.value) {
            _head.value = false
        }
    }

    fun onMaxTimeSecChange(value: String) {
        if (value.all { it.isDigit() } && value.length <= 3) {
            maxTimeEditedByUser = true
            _maxTimeSec.value = value
        }
    }

    fun run() {
        val rawTarget = _target.value.trim()
        if (rawTarget.isEmpty()) return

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

        val effectiveHttps = parsed.httpsFromScheme ?: _https.value
        if (parsed.httpsFromScheme != null) {
            _https.value = parsed.httpsFromScheme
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
        val snapshotMethod = _method.value

        runJob?.cancel()
        _uiState.value = CurlUiState.Loading

        runJob = viewModelScope.launch {
            val forceIpv6 = runCatching {
                settingsRepository?.ipv6DnsResolutionFlow?.first() == true
            }.getOrDefault(false)
            val fallbackTimeout = runCatching {
                settingsRepository?.timeoutSecondsFlow?.first()
            }.getOrNull() ?: SettingsKeys.DEFAULT_TIMEOUT_SECONDS
            val effectiveMaxTime = _maxTimeSec.value.trim().toIntOrNull()?.coerceIn(1, 300)
                ?: fallbackTimeout

            val request = CurlRequest(
                host = parsed.host,
                port = parsed.port,
                path = parsed.path,
                https = effectiveHttps,
                verbose = snapshotVerbose,
                head = snapshotHead,
                include = snapshotInclude,
                followRedirects = snapshotFollowRedirects,
                insecure = snapshotInsecure,
                timing = snapshotTiming,
                compressed = snapshotCompressed,
                forceIpv6 = forceIpv6,
                method = snapshotMethod.trim().ifEmpty { null },
                headers = parseCustomHeaders(snapshotHeadersRaw),
                userAgent = snapshotUserAgent.trim().ifEmpty { defaultUserAgent },
                maxTimeSec = effectiveMaxTime,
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
                    method = snapshotMethod,
                    maxTimeSec = effectiveMaxTime,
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
        maxTimeEditedByUser = true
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
        _method.value = entry.method
        _maxTimeSec.value = entry.maxTimeSec.toString()
        run()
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
        method: String,
        maxTimeSec: Int,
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
            method = method,
            maxTimeSec = maxTimeSec,
            statusLabel = statusLabel,
            proxyUsed = result.proxyUsed,
        )
        val updated = (listOf(entry) + _history.value.filterNot { it.hasSameParameters(entry) })
            .take(CurlHistoryStore.MAX_ENTRIES)
        _history.value = updated
        historyStore.save(updated)
    }
}
