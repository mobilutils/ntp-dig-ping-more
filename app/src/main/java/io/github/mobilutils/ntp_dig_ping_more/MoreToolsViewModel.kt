package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSource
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
    val personalPresetCount: Int = 0,
    val managedPresetCount: Int = 0,
)

class MoreToolsViewModel(
    private val managedConfigRepository: ManagedConfigRepository? = null,
    private val appLogger: AppLogger? = null,
    private val presetRepository: PresetRepository? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        MoreToolsUiState(
            isMdmConfigured = managedConfigRepository?.hasMdmConfig ?: false,
            logEntryCount = appLogger?.getEntries()?.size ?: 0,
            personalPresetCount = presetRepository?.catalog?.value?.presets?.count { it.source != PresetSource.MDM } ?: 0,
            managedPresetCount = presetRepository?.catalog?.value?.presets?.count { it.source == PresetSource.MDM } ?: 0,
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
        presetRepository?.let { presetsRepo ->
            viewModelScope.launch {
                presetsRepo.awaitLoaded()
                presetsRepo.catalog.collect { catalog ->
                    _uiState.update { state ->
                        state.copy(
                            personalPresetCount = catalog.presets.count { it.source != PresetSource.MDM },
                            managedPresetCount = catalog.presets.count { it.source == PresetSource.MDM },
                        )
                    }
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
                    val container = AppContainer.getInstance(context)
                    return MoreToolsViewModel(
                        managedConfigRepository = container.managedConfigRepository,
                        appLogger = container.appLogger,
                        presetRepository = container.presetRepository,
                    ) as T
                }
            }
    }
}
