package io.github.mobilutils.ntp_dig_ping_more.navigation

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.UiText
import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer
import io.github.mobilutils.ntp_dig_ping_more.history.ActivityRepository
import io.github.mobilutils.ntp_dig_ping_more.history.RunRecord
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * UI state for the Wave 3B Tools Home screen.
 */
data class ToolsHomeUiState(
    val query: String = "",
    val isEditPinnedMode: Boolean = false,
    val pinnedTools: List<ToolId> = DEFAULT_PINNED_TOOLS,
    val recentRuns: List<RunRecord> = emptyList(),
    val searchResult: ToolsSearchResult? = null,
) {
    companion object {
        val DEFAULT_PINNED_TOOLS: List<ToolId> = listOf(
            ToolId.NTP,
            ToolId.DIG,
            ToolId.PING,
            ToolId.CURL,
        )
        const val MAX_RECENT_RUNS = 3
    }
}

class ToolsHomeViewModel(
    private val settingsRepository: SettingsRepository,
    private val activityRepository: ActivityRepository,
    private val catalog: ToolsSearchCatalog,
    private val onSyncShortcuts: (List<ToolId>) -> Unit = {},
) : ViewModel() {

    private val _uiState = MutableStateFlow(ToolsHomeUiState())
    val uiState: StateFlow<ToolsHomeUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<UiText> = _snackbarEvents.asSharedFlow()

    init {
        viewModelScope.launch {
            settingsRepository.pinnedToolsFlow.collect { rawPinned ->
                val pinned = rawPinned
                    .filter { it.category != null }
                    .distinct()
                    .take(SettingsKeys.MAX_PINNED_TOOLS)
                _uiState.update { it.copy(pinnedTools = pinned) }
                onSyncShortcuts(pinned)
            }
        }
        viewModelScope.launch {
            activityRepository.runsFlow.collect { runs ->
                _uiState.update {
                    it.copy(recentRuns = runs.take(ToolsHomeUiState.MAX_RECENT_RUNS))
                }
            }
        }
    }

    fun onQueryChange(newQuery: String) {
        val searchResult = if (newQuery.isBlank()) {
            null
        } else {
            ToolsSearchIndex.search(newQuery, catalog)
        }
        _uiState.update {
            it.copy(
                query = newQuery,
                searchResult = searchResult,
            )
        }
    }

    fun onClearQuery() {
        _uiState.update { it.copy(query = "", searchResult = null) }
    }

    fun onToggleEditPinned() {
        _uiState.update { current ->
            val entering = !current.isEditPinnedMode
            current.copy(
                isEditPinnedMode = entering,
                query = if (entering) "" else current.query,
                searchResult = if (entering) null else current.searchResult,
            )
        }
    }

    fun onTogglePin(toolId: ToolId) {
        if (toolId.category == null) return
        val currentPinned = _uiState.value.pinnedTools
        val updated = if (toolId in currentPinned) {
            currentPinned.filterNot { it == toolId }
        } else {
            if (currentPinned.size >= SettingsKeys.MAX_PINNED_TOOLS) {
                _snackbarEvents.tryEmit(UiText.Res(R.string.tools_home_pin_limit_msg))
                return
            }
            currentPinned + toolId
        }
        _uiState.update { it.copy(pinnedTools = updated) }
        onSyncShortcuts(updated)
        viewModelScope.launch {
            settingsRepository.setPinnedTools(updated)
        }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    val catalog = ToolsSearchIndex.buildCatalog(context)
                    return ToolsHomeViewModel(
                        settingsRepository = container.settingsRepository,
                        activityRepository = container.activityRepository,
                        catalog = catalog,
                        onSyncShortcuts = { pinned ->
                            AppShortcutsSync.syncPinnedShortcuts(container.appContext, pinned)
                        },
                    ) as T
                }
            }
    }
}
