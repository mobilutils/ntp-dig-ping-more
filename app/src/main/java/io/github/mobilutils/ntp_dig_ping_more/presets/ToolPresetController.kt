package io.github.mobilutils.ntp_dig_ping_more.presets

import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ToolPresetUiState(
    val feature: PresetFeature,
    val presetsForFeature: List<Preset> = emptyList(),
    val chipBarPresets: List<Preset> = emptyList(),
    val selectedPreset: Preset? = null,
    val pinnedRefs: Set<PresetRef> = emptySet(),
    val isModified: Boolean = false,
) {
    fun matchesPreset(candidate: PresetConfiguration): Boolean =
        presetsForFeature.any { it.configuration.matchesNormalized(candidate) }
}

/**
 * Shared per-ViewModel helper bridging [PresetRepository] and tool-screen state.
 *
 * Responsibilities:
 * - Observes [PresetRepository.catalog] for a single [PresetFeature].
 * - Hydrates remembered selections at startup without triggering network calls.
 * - Tracks whether the user has edited fields relative to the active preset ([ToolPresetUiState.isModified]).
 * - Supports clean toggle-unselect (preserving form values) and Reset / Update / Save-as-new / Duplicate / Delete / Pin.
 * - Computes execution-time IPv6 override ([effectiveIpv6]) without mutating global Settings.
 */
class ToolPresetController(
    val feature: PresetFeature,
    private val presetRepository: PresetRepository?,
    private val scope: CoroutineScope,
    private val currentConfigProvider: () -> PresetConfiguration,
    private val applyConfig: (PresetConfiguration) -> Unit,
    private val notifyUser: (UiText) -> Unit = {},
) {
    private val _uiState = MutableStateFlow(ToolPresetUiState(feature = feature))
    val uiState: StateFlow<ToolPresetUiState> = _uiState.asStateFlow()

    val hasActiveSelection: Boolean
        get() = _uiState.value.selectedPreset != null

    private var hasHydratedInitial = false
    private var lastAppliedRef: PresetRef? = null
    private var lastAppliedSnapshot: Preset? = null

    init {
        presetRepository?.let { repo ->
            scope.launch {
                repo.awaitLoaded()
                repo.catalog.collect { catalog ->
                    handleCatalogUpdate(catalog)
                }
            }
        }
    }

    private fun handleCatalogUpdate(catalog: PresetCatalog) {
        val featurePresets = catalog.forFeature(feature)
        val chipBarPresets = catalog.orderedChipsForFeature(feature)
        val selected = catalog.selectedPreset(feature)
        val prevModified = _uiState.value.isModified

        if (!hasHydratedInitial) {
            hasHydratedInitial = true
            lastAppliedRef = selected?.ref
            lastAppliedSnapshot = selected
            if (selected != null) {
                applyConfig(selected.configuration)
            }
        } else if (selected?.ref != lastAppliedRef) {
            lastAppliedRef = selected?.ref
            lastAppliedSnapshot = selected
            if (selected != null) {
                applyConfig(selected.configuration)
            }
            // Note: when selected becomes null (unselect or deleted), current form values stay untouched.
        } else if (selected != null && selected != lastAppliedSnapshot) {
            lastAppliedSnapshot = selected
            if (!prevModified) {
                applyConfig(selected.configuration)
            }
        }

        val currentConfig = currentConfigProvider()
        val isModified = selected != null && !selected.configuration.matchesNormalized(currentConfig)
        _uiState.value = ToolPresetUiState(
            feature = feature,
            presetsForFeature = featurePresets,
            chipBarPresets = chipBarPresets,
            selectedPreset = selected,
            pinnedRefs = catalog.pinned,
            isModified = isModified,
        )
    }

    fun onFormChanged() {
        val selected = _uiState.value.selectedPreset ?: return
        val modified = !selected.configuration.matchesNormalized(currentConfigProvider())
        if (modified != _uiState.value.isModified) {
            _uiState.update { it.copy(isModified = modified) }
        }
    }

    /**
     * Resolves execution-time IPv6 override:
     * returns `preset.ipv6` when an active preset defines an override, else [globalIpv6].
     * Never mutates global Settings.
     */
    fun effectiveIpv6(globalIpv6: Boolean): Boolean {
        if (!feature.supportsIpv6Override) return globalIpv6
        return _uiState.value.selectedPreset?.ipv6 ?: globalIpv6
    }

    fun selectPreset(preset: Preset, toggleOffIfActiveAndClean: Boolean = true) {
        val repo = presetRepository ?: return
        val currentState = _uiState.value
        val isSame = currentState.selectedPreset?.ref == preset.ref
        if (isSame && !currentState.isModified && toggleOffIfActiveAndClean) {
            unselectPreset()
            return
        }
        if (isSame && currentState.isModified) {
            // Selecting the same preset from the picker sheet resets edits cleanly.
            resetToSelectedPreset()
            return
        }
        scope.launch {
            repo.selectPreset(feature, preset.ref)
        }
    }

    fun unselectPreset() {
        val repo = presetRepository ?: return
        scope.launch {
            repo.selectPreset(feature, null)
        }
    }

    fun resetToSelectedPreset() {
        val selected = _uiState.value.selectedPreset ?: return
        applyConfig(selected.configuration)
        lastAppliedSnapshot = selected
        _uiState.update { it.copy(isModified = false) }
    }

    fun saveNewPreset(
        name: String,
        configuration: PresetConfiguration,
        ipv6: Boolean?,
        description: String?,
        tags: List<String>,
        selectAfterCreate: Boolean = true,
    ) {
        val repo = presetRepository ?: return
        scope.launch {
            val result = repo.createLocalPreset(
                name = name,
                feature = feature,
                configuration = configuration,
                ipv6 = ipv6,
                description = description,
                tags = tags,
                selectAfterCreate = selectAfterCreate,
            )
            result.onSuccess { created ->
                notifyUser(UiText.Res(R.string.preset_msg_saved, listOf(created.name)))
            }.onFailure { err ->
                notifyUser(UiText.Plain(err.message ?: "Failed to save preset"))
            }
        }
    }

    fun updateActivePresetWithCurrentForm() {
        val repo = presetRepository ?: return
        val active = _uiState.value.selectedPreset ?: return
        if (active.isProtected) return
        val updatedConfig = currentConfigProvider()
        scope.launch {
            val result = repo.updatePreset(
                ref = active.ref,
                configuration = updatedConfig,
            )
            result.onSuccess { saved ->
                lastAppliedSnapshot = saved
                _uiState.update { it.copy(isModified = false, selectedPreset = saved) }
                notifyUser(UiText.Res(R.string.preset_msg_updated, listOf(saved.name)))
            }.onFailure { err ->
                notifyUser(UiText.Plain(err.message ?: "Failed to update preset"))
            }
        }
    }

    fun updatePresetMetadata(
        preset: Preset,
        name: String,
        ipv6: Boolean?,
        description: String?,
        tags: List<String>,
    ) {
        val repo = presetRepository ?: return
        if (preset.isProtected) return
        scope.launch {
            val result = repo.updatePreset(
                ref = preset.ref,
                name = name,
                ipv6 = ipv6,
                updateIpv6 = true,
                description = description,
                updateDescription = true,
                tags = tags,
            )
            result.onSuccess { saved ->
                notifyUser(UiText.Res(R.string.preset_msg_updated, listOf(saved.name)))
            }.onFailure { err ->
                notifyUser(UiText.Plain(err.message ?: "Failed to update preset"))
            }
        }
    }

    fun duplicatePreset(preset: Preset, selectCopy: Boolean = false) {
        val repo = presetRepository ?: return
        scope.launch {
            val result = repo.duplicatePreset(ref = preset.ref, selectCopy = selectCopy)
            result.onSuccess { copy ->
                notifyUser(UiText.Res(R.string.preset_msg_saved, listOf(copy.name)))
            }.onFailure { err ->
                notifyUser(UiText.Plain(err.message ?: "Failed to duplicate preset"))
            }
        }
    }

    fun deletePreset(preset: Preset) {
        val repo = presetRepository ?: return
        if (preset.isProtected) return
        scope.launch {
            repo.deletePreset(preset.ref)
                .onSuccess {
                    notifyUser(UiText.Res(R.string.preset_msg_deleted, listOf(preset.name)))
                }
                .onFailure { err ->
                    notifyUser(UiText.Plain(err.message ?: "Failed to delete preset"))
                }
        }
    }

    fun togglePin(preset: Preset) {
        val repo = presetRepository ?: return
        scope.launch {
            repo.togglePin(preset.ref)
        }
    }
}
