package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.collectKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * UI state for the DIG test screen.
 */
data class DigUiState(
    val dnsServer: String  = "",
    val fqdn: String       = "",
    val isLoading: Boolean = false,
    val result: DigResult? = null,
    /** Up to 5 most recent distinct queries, newest first. */
    val history: List<DigHistoryEntry> = emptyList(),
)

/**
 * ViewModel for the DIG test screen.
 */
class DigViewModel(
    private val repository: DigRepository = DigRepository(),
    private val historyStore: DigHistoryStore,
    private val settingsRepository: SettingsRepository,
    private val managedConfigRepository: ManagedConfigRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DigUiState())
    val uiState: StateFlow<DigUiState> = _uiState.asStateFlow()

    private var queryJob: Job? = null

    init {
        viewModelScope.launch {
            val saved = historyStore.historyFlow.first()
            _uiState.value = _uiState.value.copy(history = saved)
        }
        // Apply MDM defaults (overridable — user can still change these fields).
        managedConfigRepository?.let { repo ->
            repo.collectKey(viewModelScope, { it.digServer }) { newServer ->
                _uiState.update { current ->
                    if (newServer != current.dnsServer) current.copy(dnsServer = newServer) else current
                }
            }
            repo.collectKey(viewModelScope, { it.digFqdn }) { newFqdn ->
                _uiState.update { current ->
                    if (newFqdn != current.fqdn) current.copy(fqdn = newFqdn) else current
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        managedConfigRepository?.unregister()
    }

    fun onDnsServerChange(value: String) {
        _uiState.value = _uiState.value.copy(dnsServer = value, result = null)
    }

    fun onFqdnChange(value: String) {
        _uiState.value = _uiState.value.copy(fqdn = value, result = null)
    }

    /**
     * Launches a DNS resolution for the current [DigUiState.fqdn] through
     * [DigUiState.dnsServer].  Cancels any in-flight query first.
     */
    fun runDigQuery() {
        val server = _uiState.value.dnsServer.trim()
        val fqdn   = _uiState.value.fqdn.trim()
        if (fqdn.isBlank()) return

        queryJob?.cancel()
        _uiState.value = _uiState.value.copy(isLoading = true, result = null)

        queryJob = viewModelScope.launch {
            val timeoutMs = settingsRepository.timeoutSecondsFlow.first() * 1000L
            val result = try {
                withTimeout(timeoutMs) {
                    repository.resolve(server, fqdn)
                }
            } catch (_: TimeoutCancellationException) {
                DigResult.Error("Operation timed out")
            }
            _uiState.value = _uiState.value.copy(isLoading = false, result = result)
            saveHistory(server, fqdn, result)
        }
    }

    /** Populates the dns server and fqdn fields from a history entry and immediately runs a query. */
    fun selectHistoryEntry(entry: DigHistoryEntry) {
        _uiState.value = _uiState.value.copy(
            dnsServer = entry.dnsServer,
            fqdn      = entry.fqdn,
        )
        runDigQuery()
    }

    private suspend fun saveHistory(server: String, fqdn: String, result: DigResult) {
        if (fqdn.isBlank()) return
        val status = if (result is DigResult.Success) DigStatus.SUCCESS else DigStatus.FAILED
        val timestamp = LocalDateTime.now()
            .format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))
        val newEntry = DigHistoryEntry(
            timestamp = timestamp,
            dnsServer = server,
            fqdn      = fqdn,
            status    = status,
        )
        // Deduplicate by (dnsServer, fqdn) pair — keep only the latest
        val updatedHistory = (listOf(newEntry) + _uiState.value.history
            .filter { it.dnsServer != server || it.fqdn != fqdn })
            .take(5)
        _uiState.value = _uiState.value.copy(history = updatedHistory)
        historyStore.save(updatedHistory)
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    DigViewModel(
                        repository   = DigRepository(),
                        historyStore = DigHistoryStore(context.applicationContext),
                        settingsRepository = SettingsRepository(context.applicationContext),
                        managedConfigRepository = ManagedConfigRepository(context.applicationContext),
                    ) as T
            }
    }
}
