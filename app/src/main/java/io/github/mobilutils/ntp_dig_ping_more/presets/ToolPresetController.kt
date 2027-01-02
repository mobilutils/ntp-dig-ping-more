package io.github.mobilutils.ntp_dig_ping_more.presets

import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.UiText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

data class ToolPresetUiState(
    val feature: PresetFeature,
    val presetsForFeature: List<Preset> = emptyList(),
    val chipBarPresets: List<Preset> = emptyList(),
    val selectedPreset: Preset? = null,
    val pinnedRefs: Set<PresetRef> = emptySet(),
    val isModified: Boolean = false,
    val removedMdmPresetName: String? = null,
    val updatedByItWhileModified: Boolean = false,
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
    private var lastFeatureReapplyVersion = 0L
    private val initialHydrationDeferred = CompletableDeferred<Unit>()

    init {
        if (presetRepository == null) {
            initialHydrationDeferred.complete(Unit)
        } else {
            scope.launch {
                // Defer past synchronous construction when `scope` uses an immediate dispatcher
                // (e.g. Dispatchers.Main.immediate) and `repo` is already loaded.
                yield()
                try {
                    presetRepository.awaitLoaded()
                    presetRepository.catalog.collect { catalog ->
                        handleCatalogUpdate(catalog)
                        if (!initialHydrationDeferred.isCompleted) {
                            initialHydrationDeferred.complete(Unit)
                        }
                    }
                } finally {
                    if (!initialHydrationDeferred.isCompleted) {
                        initialHydrationDeferred.complete(Unit)
                    }
                    withContext(NonCancellable) {
                        presetRepository.setFeatureModified(feature, false)
                    }
                }
            }
        }
    }

    /**
     * Suspends until the initial remembered preset hydration has run so navigation-supplied
     * `?target=...&autoRun=...` overrides are applied after (and never overwritten by) startup
     * preset selection.
     */
    suspend fun awaitInitialHydration() {
        initialHydrationDeferred.await()
    }

    private fun handleCatalogUpdate(catalog: PresetCatalog) {
        val featurePresets = catalog.forFeature(feature)
        val chipBarPresets = catalog.orderedChipsForFeature(feature)
        val selected = catalog.selectedPreset(feature)
        val prevModified = _uiState.value.isModified
        var updatedByItWhileModified = _uiState.value.updatedByItWhileModified
        val currentReapplyVersion = catalog.featureReapplyVersions[feature] ?: 0L
        val reapplyTriggered = currentReapplyVersion != lastFeatureReapplyVersion
        lastFeatureReapplyVersion = currentReapplyVersion

        if (!hasHydratedInitial) {
            hasHydratedInitial = true
            lastAppliedRef = selected?.ref
            lastAppliedSnapshot = selected
            updatedByItWhileModified = false
            if (selected != null) {
                applyConfig(selected.configuration)
            }
        } else if (reapplyTriggered && selected != null) {
            lastAppliedRef = selected.ref
            lastAppliedSnapshot = selected
            updatedByItWhileModified = false
            applyConfig(selected.configuration)
        } else if (selected?.ref != lastAppliedRef) {
            lastAppliedRef = selected?.ref
            lastAppliedSnapshot = selected
            updatedByItWhileModified = false
            if (selected != null) {
                applyConfig(selected.configuration)
            }
            // Note: when selected becomes null (unselect or deleted), current form values stay untouched.
        } else if (selected != null && selected != lastAppliedSnapshot) {
            val mdmContentChanged = selected.source == PresetSource.MDM && (
                selected.configuration != lastAppliedSnapshot?.configuration ||
                    selected.ipv6 != lastAppliedSnapshot?.ipv6
                )
            lastAppliedSnapshot = selected
            if (!prevModified) {
                applyConfig(selected.configuration)
                updatedByItWhileModified = false
                if (mdmContentChanged) {
                    notifyUser(UiText.Res(R.string.preset_msg_mdm_updated_clean, listOf(selected.name)))
                }
            } else if (mdmContentChanged) {
                updatedByItWhileModified = true
                notifyUser(UiText.Res(R.string.preset_msg_mdm_updated_modified, listOf(selected.name)))
            }
        } else if (selected == null) {
            updatedByItWhileModified = false
        }

        val currentConfig = currentConfigProvider()
        val isModified = selected != null && !selected.configuration.matchesNormalized(currentConfig)
        if (isModified != (feature in catalog.dirtyFeatures)) {
            presetRepository?.let { repo ->
                scope.launch {
                    repo.setFeatureModified(feature, isModified)
                }
            }
        }
        _uiState.value = ToolPresetUiState(
            feature = feature,
            presetsForFeature = featurePresets,
            chipBarPresets = chipBarPresets,
            selectedPreset = selected,
            pinnedRefs = catalog.pinned,
            isModified = isModified,
            removedMdmPresetName = catalog.removedMdmNotices[feature],
            updatedByItWhileModified = if (isModified) updatedByItWhileModified else false,
        )
    }

    fun onFormChanged() {
        val selected = _uiState.value.selectedPreset ?: return
        val modified = !selected.configuration.matchesNormalized(currentConfigProvider())
        if (modified != _uiState.value.isModified) {
            _uiState.update { it.copy(isModified = modified) }
            presetRepository?.let { repo ->
                scope.launch {
                    repo.setFeatureModified(feature, modified)
                }
            }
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

    /**
     * Resolves execution-time [DnsAddressFamily] honoring any active preset override:
     * - `preset.ipv6 == true`  -> [DnsAddressFamily.IPV6_ONLY]
     * - `preset.ipv6 == false` -> [DnsAddressFamily.IPV4_ONLY]
     * - `preset.ipv6 == null`  -> [globalFamily] (Follow Settings)
     */
    fun effectiveAddressFamily(globalFamily: DnsAddressFamily): DnsAddressFamily {
        if (!feature.supportsIpv6Override) return globalFamily
        return when (_uiState.value.selectedPreset?.ipv6) {
            true -> DnsAddressFamily.IPV6_ONLY
            false -> DnsAddressFamily.IPV4_ONLY
            null -> globalFamily
        }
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
        _uiState.update { it.copy(updatedByItWhileModified = false) }
        scope.launch {
            repo.selectPreset(feature, null)
        }
    }

    fun dismissRemovedMdmNotice() {
        val repo = presetRepository ?: return
        scope.launch {
            repo.dismissRemovedMdmNotice(feature)
        }
    }

    fun resetToSelectedPreset() {
        val selected = _uiState.value.selectedPreset ?: return
        applyConfig(selected.configuration)
        lastAppliedSnapshot = selected
        _uiState.update { it.copy(isModified = false, updatedByItWhileModified = false) }
        presetRepository?.let { repo ->
            scope.launch {
                repo.setFeatureModified(feature, false)
            }
        }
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
                notifyUser(PresetValidator.errorToUiText(err, "Failed to save preset"))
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
                notifyUser(PresetValidator.errorToUiText(err, "Failed to update preset"))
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
                notifyUser(PresetValidator.errorToUiText(err, "Failed to update preset"))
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
                notifyUser(PresetValidator.errorToUiText(err, "Failed to duplicate preset"))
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
                    notifyUser(PresetValidator.errorToUiText(err, "Failed to delete preset"))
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
