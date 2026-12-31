package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import io.github.mobilutils.ntp_dig_ping_more.proxy.QuickJsEngine
import io.github.mobilutils.ntp_dig_ping_more.settings.HistorySettingsSync
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

// ─────────────────────────────────────────────────────────────────────────────
// UI state
// ─────────────────────────────────────────────────────────────────────────────

sealed class GoogleTimeSyncUiState {
    /** No sync has been attempted yet (or state was explicitly reset). */
    data object Idle : GoogleTimeSyncUiState()

    /** A sync request is currently in-flight. */
    data object Loading : GoogleTimeSyncUiState()

    /** The sync completed successfully. */
    data class Success(
        val result: TimeSyncResult,
        val isProxyfied: Boolean = false,
        val isIpv6: Boolean = false,
        val isForcedIpv4: Boolean = false,
    ) : GoogleTimeSyncUiState()

    /** The sync failed for any reason. */
    data class Error(
        val message: String,
        val isProxyfied: Boolean = false,
        val isIpv6: Boolean = false,
        val isForcedIpv4: Boolean = false,
    ) : GoogleTimeSyncUiState()
}

/**
 * Complete UI state for the Google Time Sync screen.
 *
 * Wrapping [syncState] and [history] in a single data class lets the screen
 * observe a single StateFlow instead of two, mirroring the NTP screen pattern.
 */
data class GoogleTimeSyncScreenState(
    val syncState: GoogleTimeSyncUiState = GoogleTimeSyncUiState.Idle,
    /** Up to 5 most-recent sync results, newest-first. */
    val history: List<GoogleTimeSyncHistoryEntry> = emptyList(),
)

// ─────────────────────────────────────────────────────────────────────────────
// ViewModel
// ─────────────────────────────────────────────────────────────────────────────

/**
 * ViewModel for the Google Time Sync screen.
 *
 * Survives configuration changes and cancels any in-flight request
 * automatically when [onCleared] is called.
 *
 * History is loaded from [GoogleTimeSyncHistoryStore] on construction and
 * persisted after every sync, so it survives app kill and device reboots.
 */
class GoogleTimeSyncViewModel(
    private val repository   : GoogleTimeSyncRepository    = GoogleTimeSyncRepository(),
    private val historyStore : GoogleTimeSyncHistoryStore,
    private val settingsRepository: SettingsRepository,
    private val proxyResolver: ProxyResolver? = null,
    private val context: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(GoogleTimeSyncScreenState())
    val uiState: StateFlow<GoogleTimeSyncScreenState> = _uiState.asStateFlow()

    private val _url = MutableStateFlow(GoogleTimeSyncRepository.DEFAULT_URL)
    val url: StateFlow<String> = _url.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<UiText> = _snackbarEvents.asSharedFlow()

    private var syncJob: Job? = null

    init {
        // Restore persisted history as soon as the ViewModel is created.
        viewModelScope.launch {
            historyStore.historyFlow.collect { saved ->
                _uiState.value = _uiState.value.copy(history = saved)
            }
        }
    }

    /** Updates the URL input field and resets non-idle state back to [GoogleTimeSyncUiState.Idle]. */
    fun onUrlChange(newUrl: String) {
        _url.value = newUrl
        if (_uiState.value.syncState !is GoogleTimeSyncUiState.Idle) {
            reset()
        }
    }

    /** Clears the URL input field and cancels any active sync. */
    fun clearUrl() {
        _url.value = ""
        reset()
    }

    /**
     * Launches a time-sync request against the current [url] value, normalizing blank input
     * back to [GoogleTimeSyncRepository.DEFAULT_URL].
     */
    fun syncTime() {
        val effective = _url.value.ifBlank { GoogleTimeSyncRepository.DEFAULT_URL }
        if (_url.value != effective) {
            _url.value = effective
        }
        syncTime(url = effective, replayEntry = null)
    }

    /**
     * Launches a time-sync request against [url].
     *
     * If [url] is blank the default endpoint ([GoogleTimeSyncRepository.DEFAULT_URL]) is used.
     * Any previously running request is cancelled before the new one starts.
     *
     * @param url  Full URL to query (e.g. `http://clients2.google.com/time/1/current`).
     */
    fun syncTime(url: String) {
        syncTime(url = url, replayEntry = null)
    }

    private fun syncTime(url: String, replayEntry: GoogleTimeSyncHistoryEntry?) {
        val effectiveUrl = url.trim().ifBlank { GoogleTimeSyncRepository.DEFAULT_URL }

        syncJob?.cancel()
        _uiState.value = _uiState.value.copy(syncState = GoogleTimeSyncUiState.Loading)

        syncJob = viewModelScope.launch {
            if (replayEntry != null) {
                HistorySettingsSync.syncForReplay(
                    settingsRepository = settingsRepository,
                    hostOrUrl = replayEntry.url,
                    wantIpv6 = replayEntry.isIpv6,
                    wantProxy = replayEntry.isProxyfied,
                    proxyResolver = proxyResolver,
                    proxyTargetUrl = replayEntry.url,
                    wantForceIpv4 = replayEntry.forceIpv4,
                )?.let { _snackbarEvents.tryEmit(it) }
            }

            val timeoutMs = SettingsRepository.resolveTimeoutMs(settingsRepository)
            val targetFamily = SettingsRepository.resolveDnsAddressFamily(settingsRepository)
            val effectiveIpv6 = DnsResolutionHelper.isEffectiveIpv6(effectiveUrl, targetFamily)
            val effectiveForcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(effectiveUrl, targetFamily)
            val result = try {
                withTimeout(timeoutMs) {
                    withContext(DnsTimeoutBudget(timeoutMs)) {
                        repository.fetchGoogleTime(effectiveUrl, targetFamily, timeoutMs)
                    }
                }
            } catch (_: TimeoutCancellationException) {
                GoogleTimeSyncResult.Timeout(effectiveUrl)
            }

            val isProxyfied = result.isProxyfied
            val syncState: GoogleTimeSyncUiState
            val newEntry: GoogleTimeSyncHistoryEntry

            val timestamp = LocalDateTime.now()
                .format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))

            when (result) {
                is GoogleTimeSyncResult.Success -> {
                    syncState = GoogleTimeSyncUiState.Success(
                        result = result.data,
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )
                    newEntry  = GoogleTimeSyncHistoryEntry(
                        timestamp   = timestamp,
                        url         = effectiveUrl,
                        offsetMs    = result.data.offsetMillis,
                        rttMs       = result.data.rttMillis,
                        success     = true,
                        isProxyfied = isProxyfied,
                        isIpv6      = effectiveIpv6,
                        forceIpv4   = effectiveForcedIpv4,
                    )
                }
                else -> {
                    val message = when (result) {
                        is GoogleTimeSyncResult.NoNetwork  -> context.getString(R.string.google_time_sync_error_no_network)
                        is GoogleTimeSyncResult.Timeout    -> context.getString(R.string.google_time_sync_error_timeout)
                        is GoogleTimeSyncResult.HttpError  -> context.getString(R.string.google_time_sync_error_http, result.code)
                        is GoogleTimeSyncResult.ParseError -> context.getString(R.string.google_time_sync_error_parse, result.message)
                        is GoogleTimeSyncResult.ProxyError -> context.getString(R.string.google_time_sync_error_proxy, result.reason)
                        is GoogleTimeSyncResult.Error      -> result.message
                        else                               -> context.getString(R.string.google_time_sync_error_unknown)
                    }
                    syncState = GoogleTimeSyncUiState.Error(
                        message = message,
                        isProxyfied = isProxyfied,
                        isIpv6 = effectiveIpv6,
                        isForcedIpv4 = effectiveForcedIpv4,
                    )
                    newEntry  = GoogleTimeSyncHistoryEntry(
                        timestamp   = timestamp,
                        url         = effectiveUrl,
                        offsetMs    = 0L,
                        rttMs       = 0L,
                        success     = false,
                        isProxyfied = isProxyfied,
                        isIpv6      = effectiveIpv6,
                        forceIpv4   = effectiveForcedIpv4,
                    )
                }
            }

            // Prepend new entry; keep distinct (url, isIpv6, forceIpv4, isProxyfied) variants side-by-side; cap at 5.
            val updatedHistory = (listOf(newEntry) + _uiState.value.history
                .filter {
                    it.url != effectiveUrl ||
                        it.isIpv6 != effectiveIpv6 ||
                        it.forceIpv4 != effectiveForcedIpv4 ||
                        it.isProxyfied != isProxyfied
                })
                .take(5)

            _uiState.value = _uiState.value.copy(
                syncState = syncState,
                history   = updatedHistory,
            )

            historyStore.save(updatedHistory)
        }
    }

    /**
     * Cancels any in-flight request and returns the UI to the [GoogleTimeSyncUiState.Idle] state.
     * History is preserved.
     */
    fun reset() {
        syncJob?.cancel()
        _uiState.value = _uiState.value.copy(syncState = GoogleTimeSyncUiState.Idle)
    }

    /** Clears all persisted Google Time Sync history entries. */
    fun clearHistory() {
        _uiState.value = _uiState.value.copy(history = emptyList())
        viewModelScope.launch { historyStore.save(emptyList()) }
    }

    /** Populates the URL field from a history entry, syncs global settings if needed, and runs a sync. */
    fun selectHistoryEntry(entry: GoogleTimeSyncHistoryEntry, onUrlSelected: (String) -> Unit = {}) {
        _url.value = entry.url
        onUrlSelected(entry.url)
        syncTime(url = entry.url, replayEntry = entry)
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    companion object {
        /** Creates a factory that supplies [GoogleTimeSyncHistoryStore] via [context]. */
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    return GoogleTimeSyncViewModel(
                        repository = GoogleTimeSyncRepository(container.proxyResolver, container.hostResolver),
                        historyStore = container.historyStores.googleTimeSync,
                        settingsRepository = container.settingsRepository,
                        proxyResolver = container.proxyResolver,
                        context = context,
                    ) as T
                }
            }
    }
}
