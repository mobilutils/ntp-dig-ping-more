package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class MoreToolsUiState(
    val isMdmConfigured: Boolean = false,
    val logEntryCount: Int = 0,
)

class MoreToolsViewModel(
    private val managedConfigRepository: ManagedConfigRepository? = null,
    private val appLogger: AppLogger? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        MoreToolsUiState(
            isMdmConfigured = managedConfigRepository?.hasMdmConfig ?: false,
            logEntryCount = appLogger?.getEntries()?.size ?: 0,
        )
    )
    val uiState: StateFlow<MoreToolsUiState> = _uiState.asStateFlow()

    init {
        managedConfigRepository?.let { repo ->
            viewModelScope.launch {
                repo.isAppManagedFlow.collect { isConfigured ->
                    _uiState.update { it.copy(isMdmConfigured = isConfigured) }
                }
            }
        }
        appLogger?.let { logger ->
            viewModelScope.launch {
                logger.entriesFlow.collect { entries ->
                    _uiState.update { it.copy(logEntryCount = entries.size) }
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        managedConfigRepository?.unregister()
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val appContext = context.applicationContext
                    return MoreToolsViewModel(
                        managedConfigRepository = ManagedConfigRepository(appContext),
                        appLogger = AppLogger.getInstance(File(appContext.filesDir, "app-logs.log")),
                    ) as T
                }
            }
    }
}
