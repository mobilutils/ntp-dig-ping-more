package io.github.mobilutils.ntp_dig_ping_more.presets

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.UiText
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PresetManagementUiState(
    val searchQuery: String = "",
    val selectedSourceFilter: PresetSource? = null,
    val selectedTag: String? = null,
    val availableTags: List<String> = emptyList(),
    val groupedPresets: Map<PresetFeature, List<Preset>> = emptyMap(),
    val pinnedRefs: Set<PresetRef> = emptySet(),
    val personalCount: Int = 0,
    val managedCount: Int = 0,
    val totalCount: Int = 0,
    val mdmDiagnostics: MdmPresetDiagnostics = MdmPresetDiagnostics(),
    val canUndoImport: Boolean = false,
    val importPreview: PresetImportPreview? = null,
    val importError: String? = null,
    val pendingExport: ExportPayloadResult? = null,
    val exportIncludesManaged: Boolean = false,
    val showCredentialWarning: Boolean = false,
)

data class PresetMgmtSnackbar(
    val message: UiText,
    val offersUndo: Boolean = false,
)

@OptIn(FlowPreview::class)
class PresetManagementViewModel(
    private val presetRepository: PresetRepository,
    managedPresetProvider: ManagedPresetProvider? = null,
) : ViewModel() {

    private val searchInput = MutableStateFlow("")
    private val sourceFilter = MutableStateFlow<PresetSource?>(null)
    private val tagFilter = MutableStateFlow<String?>(null)
    private val pendingParsedImport = MutableStateFlow<PresetImportParseResult.Success?>(null)
    private val importPreviewState = MutableStateFlow<PresetImportPreview?>(null)
    private val importErrorState = MutableStateFlow<String?>(null)
    private val pendingExportState = MutableStateFlow<Triple<ExportPayloadResult, Boolean, Boolean>?>(null)

    private val _uiState = MutableStateFlow(PresetManagementUiState())
    val uiState: StateFlow<PresetManagementUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<PresetMgmtSnackbar>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<PresetMgmtSnackbar> = _snackbarEvents.asSharedFlow()

    init {
        val debouncedQuery = searchInput.debounce(150L)
        val diagFlow = managedPresetProvider?.diagnostics ?: flowOf(MdmPresetDiagnostics())

        viewModelScope.launch {
            presetRepository.awaitLoaded()
            combine(
                presetRepository.catalog,
                diagFlow,
                presetRepository.canUndoLastImport,
                searchInput,
                debouncedQuery,
                sourceFilter,
                tagFilter,
                importPreviewState,
                importErrorState,
                pendingExportState,
            ) { values ->
                val catalog = values[0] as PresetCatalog
                val diagnostics = values[1] as MdmPresetDiagnostics
                val canUndo = values[2] as Boolean
                val rawQuery = values[3] as String
                val query = (values[4] as String).trim().lowercase()
                val source = values[5] as PresetSource?
                val tag = values[6] as String?
                val preview = values[7] as PresetImportPreview?
                val importErr = values[8] as String?
                @Suppress("UNCHECKED_CAST")
                val exportTriple = values[9] as Triple<ExportPayloadResult, Boolean, Boolean>?

                val all = catalog.presets
                val availableTags = all.flatMap { it.tags }
                    .distinct()
                    .sortedBy { it.lowercase() }
                val effectiveTag = tag?.takeIf { it in availableTags }

                val filtered = all.filter { preset ->
                    val sourceOk = source == null || preset.source == source
                    val tagOk = effectiveTag == null || effectiveTag in preset.tags
                    val queryOk = query.isEmpty() ||
                        preset.name.lowercase().contains(query) ||
                        preset.configuration.targetPreview().lowercase().contains(query) ||
                        (preset.description?.lowercase()?.contains(query) == true) ||
                        preset.tags.any { it.lowercase().contains(query) }
                    sourceOk && tagOk && queryOk
                }

                val grouped = LinkedHashMap<PresetFeature, List<Preset>>()
                PresetFeature.entries.forEach { feature ->
                    val list = filtered
                        .filter { it.feature == feature }
                        .sortedWith(
                            compareByDescending<Preset> { it.ref in catalog.pinned }
                                .thenBy { sourcePriority(it.source) }
                                .thenBy { it.name.lowercase() }
                        )
                    if (list.isNotEmpty()) {
                        grouped[feature] = list
                    }
                }

                PresetManagementUiState(
                    searchQuery = rawQuery,
                    selectedSourceFilter = source,
                    selectedTag = effectiveTag,
                    availableTags = availableTags,
                    groupedPresets = grouped,
                    pinnedRefs = catalog.pinned,
                    personalCount = all.count { it.source != PresetSource.MDM },
                    managedCount = all.count { it.source == PresetSource.MDM },
                    totalCount = all.size,
                    mdmDiagnostics = diagnostics,
                    canUndoImport = canUndo,
                    importPreview = preview,
                    importError = importErr,
                    pendingExport = exportTriple?.first,
                    exportIncludesManaged = exportTriple?.second ?: false,
                    showCredentialWarning = exportTriple?.third ?: false,
                )
            }.collect { next ->
                _uiState.value = next
            }
        }
    }

    fun onSearchQueryChange(query: String) {
        searchInput.value = query
    }

    fun onSourceFilterSelected(source: PresetSource?) {
        sourceFilter.value = if (sourceFilter.value == source) null else source
    }

    fun onTagSelected(tag: String?) {
        tagFilter.value = if (tagFilter.value == tag) null else tag
    }

    fun createPreset(
        name: String,
        feature: PresetFeature,
        configuration: PresetConfiguration,
        ipv6: Boolean?,
        description: String?,
        tags: List<String>,
    ) {
        viewModelScope.launch {
            presetRepository.createLocalPreset(
                name = name,
                feature = feature,
                configuration = configuration,
                ipv6 = ipv6,
                description = description,
                tags = tags,
                selectAfterCreate = false,
            ).onSuccess { created ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Res(R.string.preset_msg_saved, listOf(created.name)))
                )
            }.onFailure { err ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to save preset"))
                )
            }
        }
    }

    fun updatePreset(
        preset: Preset,
        name: String,
        configuration: PresetConfiguration,
        ipv6: Boolean?,
        description: String?,
        tags: List<String>,
    ) {
        if (preset.isProtected) return
        viewModelScope.launch {
            presetRepository.updatePreset(
                ref = preset.ref,
                name = name,
                configuration = configuration,
                ipv6 = ipv6,
                updateIpv6 = true,
                description = description,
                updateDescription = true,
                tags = tags,
            ).onSuccess { updated ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Res(R.string.preset_msg_updated, listOf(updated.name)))
                )
            }.onFailure { err ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to update preset"))
                )
            }
        }
    }

    fun duplicatePreset(preset: Preset) {
        viewModelScope.launch {
            presetRepository.duplicatePreset(ref = preset.ref, selectCopy = false)
                .onSuccess { copy ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.preset_msg_saved, listOf(copy.name)))
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to duplicate preset"))
                    )
                }
        }
    }

    fun deletePreset(preset: Preset) {
        if (preset.isProtected) return
        viewModelScope.launch {
            presetRepository.deletePreset(preset.ref)
                .onSuccess {
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.preset_msg_deleted, listOf(preset.name)))
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to delete preset"))
                    )
                }
        }
    }

    fun togglePin(preset: Preset) {
        viewModelScope.launch {
            presetRepository.togglePin(preset.ref)
        }
    }

    fun loadSamplePack() {
        viewModelScope.launch {
            presetRepository.loadSamplePack()
                .onSuccess { added ->
                    val msg = if (added > 0) {
                        UiText.Res(R.string.preset_mgmt_msg_samples_loaded, listOf(added))
                    } else {
                        UiText.Res(R.string.preset_mgmt_msg_samples_already_present)
                    }
                    _snackbarEvents.tryEmit(PresetMgmtSnackbar(msg))
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to load sample pack"))
                    )
                }
        }
    }

    fun parseAndPreviewImport(rawJson: String) {
        when (val parsed = PresetJsonCodec.parseImportPayload(rawJson)) {
            is PresetImportParseResult.Failure -> {
                AppLogger.w(LogCategory.APP, "Preset import validation failed: ${parsed.errorMessage}")
                pendingParsedImport.value = null
                importPreviewState.value = null
                importErrorState.value = parsed.errorMessage
            }
            is PresetImportParseResult.Success -> {
                parsed.warnings.forEach { warning ->
                    AppLogger.w(LogCategory.APP, "Preset import warning: $warning")
                }
                importErrorState.value = null
                pendingParsedImport.value = parsed
                importPreviewState.value = PresetJsonCodec.buildImportPreview(
                    parsed = parsed,
                    existingCatalog = presetRepository.catalog.value,
                    mode = PresetImportMode.MERGE,
                    globalConflictResolution = ConflictResolution.KEEP_BOTH,
                )
            }
        }
    }

    fun setImportMode(mode: PresetImportMode) {
        val parsed = pendingParsedImport.value ?: return
        val currentResolution = importPreviewState.value?.globalConflictResolution ?: ConflictResolution.KEEP_BOTH
        importPreviewState.value = PresetJsonCodec.buildImportPreview(
            parsed = parsed,
            existingCatalog = presetRepository.catalog.value,
            mode = mode,
            globalConflictResolution = currentResolution,
        )
    }

    fun setGlobalConflictResolution(resolution: ConflictResolution) {
        val current = importPreviewState.value ?: return
        importPreviewState.value = PresetJsonCodec.applyGlobalConflictResolution(current, resolution)
    }

    fun overrideItemConflictResolution(itemKey: String, resolution: ConflictResolution) {
        val current = importPreviewState.value ?: return
        importPreviewState.value = PresetJsonCodec.overrideItemConflictResolution(current, itemKey, resolution)
    }

    fun dismissImportPreview() {
        pendingParsedImport.value = null
        importPreviewState.value = null
        importErrorState.value = null
    }

    fun dismissImportError() {
        importErrorState.value = null
    }

    fun applyImportPreview() {
        val preview = importPreviewState.value ?: return
        viewModelScope.launch {
            presetRepository.applyImport(preview)
                .onSuccess { summary ->
                    dismissImportPreview()
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(
                            message = UiText.Res(
                                R.string.preset_import_applied_msg,
                                listOf(summary.addedCount, summary.updatedCount, summary.skippedCount),
                            ),
                            offersUndo = summary.addedCount > 0 ||
                                summary.updatedCount > 0 ||
                                preview.mode == PresetImportMode.REPLACE_PERSONAL,
                        )
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to import presets"))
                    )
                }
        }
    }

    fun undoLastImport() {
        viewModelScope.launch {
            presetRepository.undoLastImport()
                .onSuccess {
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.preset_import_undone_msg))
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Nothing to undo"))
                    )
                }
        }
    }

    fun prepareExport(includeManaged: Boolean) {
        val result = PresetJsonCodec.exportToJson(
            allPresets = presetRepository.catalog.value.presets,
            includeManaged = includeManaged,
        )
        if (result.exportedCount == 0 && result.excludedMdmCount == 0) {
            _snackbarEvents.tryEmit(
                PresetMgmtSnackbar(UiText.Res(R.string.preset_export_empty_msg))
            )
            return
        }
        pendingExportState.value = Triple(
            result,
            includeManaged,
            result.curlWithHeadersCount > 0,
        )
    }

    fun acknowledgeCredentialWarning() {
        pendingExportState.update { current ->
            current?.copy(third = false)
        }
    }

    fun dismissExportDialog() {
        pendingExportState.value = null
    }

    private fun sourcePriority(source: PresetSource): Int = when (source) {
        PresetSource.MDM -> 0
        PresetSource.LOCAL -> 1
        PresetSource.IMPORTED -> 2
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val appContext = context.applicationContext
                    return PresetManagementViewModel(
                        presetRepository = PresetRepository.getInstance(appContext),
                        managedPresetProvider = ManagedPresetProvider.getInstance(appContext),
                    ) as T
                }
            }
    }
}
