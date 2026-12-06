package io.github.mobilutils.ntp_dig_ping_more.logging

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * UI state for [AppLogsScreen] and [QuickLogsBottomSheet].
 */
data class AppLogsUiState(
    val allEntries: List<LogEntry> = emptyList(),
    val filteredEntries: List<LogEntry> = emptyList(),
    val searchQuery: String = "",
    val levelFilter: LogLevelFilter = LogLevelFilter.ALL,
    val selectedCategory: LogCategory? = null,
    val contextualCategories: Set<LogCategory> = emptySet(),
    val useContextualFilter: Boolean = false,
    val wrapLines: Boolean = true,
    val includeLogcatOnExport: Boolean = true,
    val loggingEnabled: Boolean = true,
    val verboseEnabled: Boolean = false,
    val isExporting: Boolean = false,
    val canUndoClear: Boolean = false,
) {
    val hasActiveFilter: Boolean
        get() = searchQuery.isNotBlank() ||
            levelFilter != LogLevelFilter.ALL ||
            selectedCategory != null ||
            (useContextualFilter && contextualCategories.isNotEmpty())
}

/**
 * ViewModel backing both the full [AppLogsScreen] and the contextual [QuickLogsBottomSheet].
 */
class AppLogsViewModel(
    private val appLogger: AppLogger,
    private val settingsRepository: SettingsRepository? = null,
    private val proxyPacLogger: ProxyPacLogger? = null,
    initialCategory: LogCategory? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        AppLogsUiState(
            allEntries = appLogger.getEntries(),
            filteredEntries = filterEntries(
                entries = appLogger.getEntries(),
                query = "",
                levelFilter = LogLevelFilter.ALL,
                selectedCategory = initialCategory,
                contextualCategories = emptySet(),
                useContextualFilter = false,
            ),
            selectedCategory = initialCategory,
            loggingEnabled = appLogger.enabled,
            verboseEnabled = appLogger.verboseEnabled,
        )
    )
    val uiState: StateFlow<AppLogsUiState> = _uiState.asStateFlow()

    private var lastClearedSnapshot: List<LogEntry> = emptyList()

    init {
        viewModelScope.launch {
            appLogger.entriesFlow.collect { entries ->
                _uiState.update { state ->
                    state.copy(
                        allEntries = entries,
                        filteredEntries = filterEntries(
                            entries = entries,
                            query = state.searchQuery,
                            levelFilter = state.levelFilter,
                            selectedCategory = state.selectedCategory,
                            contextualCategories = state.contextualCategories,
                            useContextualFilter = state.useContextualFilter,
                        ),
                    )
                }
            }
        }

        settingsRepository?.let { repo ->
            viewModelScope.launch {
                repo.loggingConfigFlow.collect { config ->
                    appLogger.applyConfig(config)
                    _uiState.update { state ->
                        state.copy(
                            loggingEnabled = config.enabled,
                            verboseEnabled = config.verboseEnabled,
                            includeLogcatOnExport = config.includeLogcatOnExport,
                        )
                    }
                }
            }
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { state ->
            state.copy(
                searchQuery = query,
                filteredEntries = filterEntries(
                    entries = state.allEntries,
                    query = query,
                    levelFilter = state.levelFilter,
                    selectedCategory = state.selectedCategory,
                    contextualCategories = state.contextualCategories,
                    useContextualFilter = state.useContextualFilter,
                ),
            )
        }
    }

    fun setLevelFilter(levelFilter: LogLevelFilter) {
        _uiState.update { state ->
            state.copy(
                levelFilter = levelFilter,
                filteredEntries = filterEntries(
                    entries = state.allEntries,
                    query = state.searchQuery,
                    levelFilter = levelFilter,
                    selectedCategory = state.selectedCategory,
                    contextualCategories = state.contextualCategories,
                    useContextualFilter = state.useContextualFilter,
                ),
            )
        }
    }

    fun setCategoryFilter(category: LogCategory?) {
        _uiState.update { state ->
            state.copy(
                selectedCategory = category,
                useContextualFilter = false,
                filteredEntries = filterEntries(
                    entries = state.allEntries,
                    query = state.searchQuery,
                    levelFilter = state.levelFilter,
                    selectedCategory = category,
                    contextualCategories = state.contextualCategories,
                    useContextualFilter = false,
                ),
            )
        }
    }

    fun setContextualCategories(categories: Set<LogCategory>) {
        _uiState.update { state ->
            val keepContextual = state.useContextualFilter && categories.isNotEmpty()
            state.copy(
                contextualCategories = categories,
                useContextualFilter = keepContextual,
                filteredEntries = filterEntries(
                    entries = state.allEntries,
                    query = state.searchQuery,
                    levelFilter = state.levelFilter,
                    selectedCategory = state.selectedCategory,
                    contextualCategories = categories,
                    useContextualFilter = keepContextual,
                ),
            )
        }
    }

    fun setUseContextualFilter(enabled: Boolean) {
        _uiState.update { state ->
            val effective = enabled && state.contextualCategories.isNotEmpty()
            val clearedCategory = if (effective) null else state.selectedCategory
            state.copy(
                useContextualFilter = effective,
                selectedCategory = clearedCategory,
                filteredEntries = filterEntries(
                    entries = state.allEntries,
                    query = state.searchQuery,
                    levelFilter = state.levelFilter,
                    selectedCategory = clearedCategory,
                    contextualCategories = state.contextualCategories,
                    useContextualFilter = effective,
                ),
            )
        }
    }

    fun toggleWrapLines() {
        _uiState.update { it.copy(wrapLines = !it.wrapLines) }
    }

    fun setIncludeLogcatOnExport(include: Boolean) {
        _uiState.update { it.copy(includeLogcatOnExport = include) }
        settingsRepository?.let { repo ->
            viewModelScope.launch {
                repo.updateIncludeLogcatOnExport(include)
            }
        }
    }

    fun markErrorsRead() {
        appLogger.markErrorsRead()
    }

    fun clearLogs() {
        lastClearedSnapshot = appLogger.clear()
        proxyPacLogger?.clear()
        _uiState.update { it.copy(canUndoClear = lastClearedSnapshot.isNotEmpty()) }
    }

    fun undoClear() {
        val snapshot = lastClearedSnapshot
        if (snapshot.isEmpty()) return
        lastClearedSnapshot = emptyList()
        appLogger.restoreSnapshot(snapshot)
        _uiState.update { it.copy(canUndoClear = false) }
    }

    fun buildFilterSummary(): String? {
        val state = _uiState.value
        if (!state.hasActiveFilter) return null
        return buildList {
            if (state.levelFilter != LogLevelFilter.ALL) {
                add("level=${state.levelFilter.name}")
            }
            if (state.useContextualFilter && state.contextualCategories.isNotEmpty()) {
                add("tools=${state.contextualCategories.joinToString(",") { it.tag }}")
            } else if (state.selectedCategory != null) {
                add("category=${state.selectedCategory.tag}")
            }
            if (state.searchQuery.isNotBlank()) {
                add("query=\"${state.searchQuery.trim()}\"")
            }
        }.joinToString(", ")
    }

    suspend fun buildExportPayload(
        context: Context,
        filteredOnly: Boolean,
    ): String {
        val state = _uiState.value
        _uiState.update { it.copy(isExporting = true) }
        return try {
            val entries = if (filteredOnly) state.filteredEntries else state.allEntries
            val summary = if (filteredOnly) buildFilterSummary() else null
            LogExporter.buildExportPayload(
                context = context,
                entries = entries,
                totalEntryCount = state.allEntries.size,
                filterSummary = summary,
                includeLogcat = state.includeLogcatOnExport,
            )
        } finally {
            _uiState.update { it.copy(isExporting = false) }
        }
    }

    fun formatClipboardText(filteredOnly: Boolean): String {
        val state = _uiState.value
        val entries = if (filteredOnly) state.filteredEntries else state.allEntries
        return entries.joinToString("\n") { it.toFormattedBlock() }
    }

    companion object {
        fun filterEntries(
            entries: List<LogEntry>,
            query: String,
            levelFilter: LogLevelFilter,
            selectedCategory: LogCategory?,
            contextualCategories: Set<LogCategory>,
            useContextualFilter: Boolean,
        ): List<LogEntry> {
            val trimmedQuery = query.trim()
            return entries.filter { entry ->
                val matchesLevel = when (levelFilter) {
                    LogLevelFilter.ALL -> true
                    LogLevelFilter.INFO_PLUS -> entry.level.priority >= LogLevel.INFO.priority
                    LogLevelFilter.WARN_PLUS -> entry.level.priority >= LogLevel.WARN.priority
                    LogLevelFilter.ERROR_ONLY -> entry.level == LogLevel.ERROR
                }
                if (!matchesLevel) return@filter false

                val matchesCategory = when {
                    useContextualFilter && contextualCategories.isNotEmpty() ->
                        entry.category in contextualCategories
                    selectedCategory != null ->
                        entry.category == selectedCategory
                    else -> true
                }
                if (!matchesCategory) return@filter false

                if (trimmedQuery.isEmpty()) return@filter true

                entry.message.contains(trimmedQuery, ignoreCase = true) ||
                    entry.details?.contains(trimmedQuery, ignoreCase = true) == true ||
                    entry.category.tag.contains(trimmedQuery, ignoreCase = true) ||
                    entry.level.label.contains(trimmedQuery, ignoreCase = true)
            }
        }

        fun factory(
            context: Context,
            initialCategory: LogCategory? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val appContext = context.applicationContext
                return AppLogsViewModel(
                    appLogger = AppLogger.getInstance(File(appContext.filesDir, "app-logs.log")),
                    settingsRepository = SettingsRepository(appContext),
                    proxyPacLogger = ProxyPacLogger.getInstance(File(appContext.filesDir, "proxypac-logs.txt")),
                    initialCategory = initialCategory,
                ) as T
            }
        }
    }
}
