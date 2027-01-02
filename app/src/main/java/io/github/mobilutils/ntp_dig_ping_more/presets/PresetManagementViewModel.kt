package io.github.mobilutils.ntp_dig_ping_more.presets

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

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

enum class PresetMgmtTab {
    PRESETS,
    ENVIRONMENTS,
    WORKFLOWS,
}

private data class PendingExportState(
    val result: ExportPayloadResult,
    val includeManaged: Boolean,
    val singleEnvironment: PresetEnvironment?,
    val singleWorkflow: PresetWorkflow?,
    val includeReferencedPresets: Boolean,
    val showCredentialWarning: Boolean,
)

private data class PendingImportDraft(
    val parsed: PresetImportParseResult.Success,
    val mode: PresetImportMode = PresetImportMode.MERGE,
    val globalConflictResolution: ConflictResolution = ConflictResolution.KEEP_BOTH,
    val itemOverrides: Map<String, ConflictResolution> = emptyMap(),
    val envOverrides: Map<String, ConflictResolution> = emptyMap(),
    val workflowOverrides: Map<String, ConflictResolution> = emptyMap(),
)

data class PresetManagementUiState(
    val activeTab: PresetMgmtTab = PresetMgmtTab.PRESETS,
    val searchQuery: String = "",
    val selectedSourceFilter: PresetSource? = null,
    val selectedTag: String? = null,
    val availableTags: List<String> = emptyList(),
    val groupedPresets: Map<PresetFeature, List<Preset>> = emptyMap(),
    val pinnedRefs: Set<PresetRef> = emptySet(),
    val personalCount: Int = 0,
    val managedCount: Int = 0,
    val totalCount: Int = 0,
    val catalogPresets: List<Preset> = emptyList(),
    val catalogSnapshot: PresetCatalog = PresetCatalog(),
    val filteredEnvironments: List<PresetEnvironment> = emptyList(),
    val activeEnvironmentRef: PresetRef? = null,
    val environmentMissingRefs: Map<PresetRef, Map<PresetFeature, String>> = emptyMap(),
    val activeEnvironmentOverrides: List<EnvironmentOverride> = emptyList(),
    val personalEnvironmentCount: Int = 0,
    val managedEnvironmentCount: Int = 0,
    val totalEnvironmentCount: Int = 0,
    val filteredWorkflows: List<PresetWorkflow> = emptyList(),
    val workflowMissingRefs: Map<PresetRef, List<MissingWorkflowRef>> = emptyMap(),
    val personalWorkflowCount: Int = 0,
    val managedWorkflowCount: Int = 0,
    val totalWorkflowCount: Int = 0,
    val mdmDiagnostics: MdmPresetDiagnostics = MdmPresetDiagnostics(),
    val canUndoImport: Boolean = false,
    val importPreview: PresetImportPreview? = null,
    val importError: String? = null,
    val pendingExport: ExportPayloadResult? = null,
    val exportIncludesManaged: Boolean = false,
    val exportSingleEnvironment: PresetEnvironment? = null,
    val exportSingleWorkflow: PresetWorkflow? = null,
    val exportIncludeReferencedPresets: Boolean = true,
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

    private val activeTabState = MutableStateFlow(PresetMgmtTab.PRESETS)
    private val searchInput = MutableStateFlow("")
    private val sourceFilter = MutableStateFlow<PresetSource?>(null)
    private val tagFilter = MutableStateFlow<String?>(null)
    private val pendingImportDraft = MutableStateFlow<PendingImportDraft?>(null)
    private val importErrorState = MutableStateFlow<String?>(null)
    private val pendingExportState = MutableStateFlow<PendingExportState?>(null)

    private val _uiState = MutableStateFlow(PresetManagementUiState())
    val uiState: StateFlow<PresetManagementUiState> = _uiState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<PresetMgmtSnackbar>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<PresetMgmtSnackbar> = _snackbarEvents.asSharedFlow()

    init {
        val debouncedQuery = searchInput.debounce { if (it.isEmpty()) 0L else 150L }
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
                pendingImportDraft,
                importErrorState,
                pendingExportState,
                activeTabState,
            ) { values ->
                val catalog = values[0] as PresetCatalog
                val diagnostics = values[1] as MdmPresetDiagnostics
                val canUndo = values[2] as Boolean
                val rawQuery = values[3] as String
                val query = (values[4] as String).trim().lowercase()
                val source = values[5] as PresetSource?
                val tag = values[6] as String?
                val draft = values[7] as PendingImportDraft?
                val preview = draft?.let { buildPreview(it, catalog) }
                val importErr = values[8] as String?
                val exportState = values[9] as PendingExportState?
                val activeTab = values[10] as PresetMgmtTab

                val all = catalog.presets
                val allWorkflows = catalog.workflows
                val availableTags = when (activeTab) {
                    PresetMgmtTab.PRESETS -> all.flatMap { it.tags }
                    PresetMgmtTab.ENVIRONMENTS -> emptyList()
                    PresetMgmtTab.WORKFLOWS -> allWorkflows.flatMap { it.tags }
                }.distinct().sortedBy { it.lowercase() }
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

                val allEnvs = catalog.environments
                val filteredEnvs = allEnvs
                    .filter { env ->
                        val sourceOk = source == null || env.source == source
                        val queryOk = query.isEmpty() ||
                            env.name.lowercase().contains(query) ||
                            (env.description?.lowercase()?.contains(query) == true) ||
                            env.selections.any { (feature, presetId) ->
                                presetId.lowercase().contains(query) ||
                                    (catalog.resolvePresetForEnvironment(feature, presetId)?.name?.lowercase()?.contains(query) == true)
                            }
                        sourceOk && queryOk
                    }
                    .sortedWith(
                        compareBy<PresetEnvironment> { sourcePriority(it.source) }
                            .thenBy { it.name.lowercase() }
                    )
                val envMissingRefs = allEnvs
                    .associate { env -> env.ref to catalog.missingEnvironmentReferences(env) }
                    .filterValues { it.isNotEmpty() }

                val filteredWorkflows = allWorkflows
                    .filter { wf ->
                        val sourceOk = source == null || wf.source == source
                        val tagOk = effectiveTag == null || effectiveTag in wf.tags
                        val queryOk = query.isEmpty() ||
                            wf.name.lowercase().contains(query) ||
                            (wf.description?.lowercase()?.contains(query) == true) ||
                            wf.tags.any { it.lowercase().contains(query) } ||
                            wf.steps.any { step ->
                                (step.label?.lowercase()?.contains(query) == true) ||
                                    when (step) {
                                        is WorkflowStep.PresetCommand -> step.presetId.lowercase().contains(query) ||
                                            (catalog.resolvePresetById(step.feature, step.presetId)?.name?.lowercase()?.contains(query) == true)
                                        is WorkflowStep.Sleep -> false
                                        is WorkflowStep.Comment -> step.text.lowercase().contains(query)
                                    }
                            }
                        sourceOk && tagOk && queryOk
                    }
                    .sortedWith(
                        compareBy<PresetWorkflow> { sourcePriority(it.source) }
                            .thenBy { it.name.lowercase() }
                    )
                val wfMissingRefs = allWorkflows
                    .associate { wf -> wf.ref to catalog.missingWorkflowReferences(wf) }
                    .filterValues { it.isNotEmpty() }

                PresetManagementUiState(
                    activeTab = activeTab,
                    searchQuery = rawQuery,
                    selectedSourceFilter = source,
                    selectedTag = effectiveTag,
                    availableTags = availableTags,
                    groupedPresets = grouped,
                    pinnedRefs = catalog.pinned,
                    personalCount = all.count { it.source != PresetSource.MDM },
                    managedCount = all.count { it.source == PresetSource.MDM },
                    totalCount = all.size,
                    catalogPresets = all,
                    catalogSnapshot = catalog,
                    filteredEnvironments = filteredEnvs,
                    activeEnvironmentRef = catalog.activeEnvironment,
                    environmentMissingRefs = envMissingRefs,
                    activeEnvironmentOverrides = catalog.environmentOverrides(),
                    personalEnvironmentCount = allEnvs.count { it.source != PresetSource.MDM },
                    managedEnvironmentCount = allEnvs.count { it.source == PresetSource.MDM },
                    totalEnvironmentCount = allEnvs.size,
                    filteredWorkflows = filteredWorkflows,
                    workflowMissingRefs = wfMissingRefs,
                    personalWorkflowCount = allWorkflows.count { it.source != PresetSource.MDM },
                    managedWorkflowCount = allWorkflows.count { it.source == PresetSource.MDM },
                    totalWorkflowCount = allWorkflows.size,
                    mdmDiagnostics = diagnostics,
                    canUndoImport = canUndo,
                    importPreview = preview,
                    importError = importErr,
                    pendingExport = exportState?.result,
                    exportIncludesManaged = exportState?.includeManaged ?: false,
                    exportSingleEnvironment = exportState?.singleEnvironment,
                    exportSingleWorkflow = exportState?.singleWorkflow,
                    exportIncludeReferencedPresets = exportState?.includeReferencedPresets ?: true,
                    showCredentialWarning = exportState?.showCredentialWarning ?: false,
                )
            }.collect { next ->
                _uiState.value = next
            }
        }
    }

    fun selectTab(tab: PresetMgmtTab) {
        activeTabState.value = tab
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
                    PresetMgmtSnackbar(PresetValidator.errorToUiText(err, "Failed to save preset"))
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
                    PresetMgmtSnackbar(PresetValidator.errorToUiText(err, "Failed to update preset"))
                )
            }
        }
    }

    fun renamePreset(preset: Preset, newName: String) {
        if (preset.isProtected) return
        viewModelScope.launch {
            presetRepository.renamePreset(ref = preset.ref, newName = newName)
                .onSuccess { updated ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.preset_msg_updated, listOf(updated.name)))
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to rename preset"))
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
                        PresetMgmtSnackbar(PresetValidator.errorToUiText(err, "Failed to duplicate preset"))
                    )
                }
        }
    }

    fun duplicatePresetForStep(preset: Preset, onDuplicated: (Preset) -> Unit) {
        viewModelScope.launch {
            presetRepository.duplicatePreset(ref = preset.ref, selectCopy = false)
                .onSuccess { copy ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.preset_msg_saved, listOf(copy.name)))
                    )
                    onDuplicated(copy)
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(PresetValidator.errorToUiText(err, "Failed to duplicate preset"))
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

    fun selectEnvironment(ref: PresetRef?, forceReapply: Boolean = false) {
        viewModelScope.launch {
            presetRepository.selectEnvironment(ref, forceReapply = forceReapply)
        }
    }

    fun createEnvironment(
        name: String,
        description: String?,
        selections: Map<PresetFeature, String>,
        selectAfterCreate: Boolean = true,
    ) {
        viewModelScope.launch {
            presetRepository.createLocalEnvironment(
                name = name,
                description = description,
                selections = selections,
                selectAfterCreate = selectAfterCreate,
            ).onSuccess { created ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Res(R.string.env_msg_saved, listOf(created.name)))
                )
            }.onFailure { err ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to create environment"))
                )
            }
        }
    }

    fun updateEnvironment(
        target: PresetEnvironment,
        name: String,
        description: String?,
        selections: Map<PresetFeature, String>,
        reapplyIfActive: Boolean = false,
    ) {
        if (target.isProtected) return
        viewModelScope.launch {
            presetRepository.updateEnvironment(
                ref = target.ref,
                name = name,
                description = description,
                updateDescription = true,
                selections = selections,
                reapplyIfActive = reapplyIfActive,
            ).onSuccess { updated ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Res(R.string.env_msg_updated, listOf(updated.name)))
                )
            }.onFailure { err ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to update environment"))
                )
            }
        }
    }

    fun renameEnvironment(env: PresetEnvironment, newName: String) {
        if (env.isProtected) return
        viewModelScope.launch {
            presetRepository.renameEnvironment(ref = env.ref, newName = newName)
                .onSuccess { updated ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.env_msg_updated, listOf(updated.name)))
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to rename environment"))
                    )
                }
        }
    }

    fun duplicateEnvironment(env: PresetEnvironment) {
        viewModelScope.launch {
            presetRepository.duplicateEnvironment(env.ref)
                .onSuccess { copy ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.env_msg_saved, listOf(copy.name)))
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to duplicate environment"))
                    )
                }
        }
    }

    fun deleteEnvironment(env: PresetEnvironment) {
        if (env.isProtected) return
        viewModelScope.launch {
            presetRepository.deleteEnvironment(env.ref)
                .onSuccess {
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.env_msg_deleted, listOf(env.name)))
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to delete environment"))
                    )
                }
        }
    }

    fun createWorkflow(
        name: String,
        description: String?,
        tags: List<String>,
        steps: List<WorkflowStep>,
    ) {
        viewModelScope.launch {
            presetRepository.createLocalWorkflow(
                name = name,
                description = description,
                tags = tags,
                steps = steps,
            ).onSuccess { created ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Res(R.string.wf_msg_saved, listOf(created.name)))
                )
            }.onFailure { err ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to save workflow"))
                )
            }
        }
    }

    fun updateWorkflow(
        target: PresetWorkflow,
        name: String,
        description: String?,
        tags: List<String>,
        steps: List<WorkflowStep>,
    ) {
        if (target.isProtected) return
        viewModelScope.launch {
            presetRepository.updateWorkflow(
                ref = target.ref,
                name = name,
                description = description,
                updateDescription = true,
                tags = tags,
                steps = steps,
            ).onSuccess { updated ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Res(R.string.wf_msg_updated, listOf(updated.name)))
                )
            }.onFailure { err ->
                _snackbarEvents.tryEmit(
                    PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to update workflow"))
                )
            }
        }
    }

    fun renameWorkflow(workflow: PresetWorkflow, newName: String) {
        if (workflow.isProtected) return
        viewModelScope.launch {
            presetRepository.renameWorkflow(ref = workflow.ref, newName = newName)
                .onSuccess { updated ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.wf_msg_updated, listOf(updated.name)))
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to rename workflow"))
                    )
                }
        }
    }

    fun duplicateWorkflow(workflow: PresetWorkflow) {
        viewModelScope.launch {
            presetRepository.duplicateWorkflow(workflow.ref)
                .onSuccess { copy ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.wf_msg_saved, listOf(copy.name)))
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to duplicate workflow"))
                    )
                }
        }
    }

    fun deleteWorkflow(workflow: PresetWorkflow) {
        if (workflow.isProtected) return
        viewModelScope.launch {
            presetRepository.deleteWorkflow(workflow.ref)
                .onSuccess {
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Res(R.string.wf_msg_deleted, listOf(workflow.name)))
                    )
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to delete workflow"))
                    )
                }
        }
    }

    fun loadSampleWorkflow() {
        viewModelScope.launch {
            presetRepository.loadSampleWorkflow()
                .onSuccess { res ->
                    val msg = if (res.addedWorkflows > 0) {
                        UiText.Res(R.string.wf_mgmt_msg_sample_loaded, listOf(res.addedPresets))
                    } else {
                        UiText.Res(R.string.wf_mgmt_msg_sample_already_present)
                    }
                    _snackbarEvents.tryEmit(PresetMgmtSnackbar(msg))
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to load sample workflow"))
                    )
                }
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

    fun loadSampleEnvironment() {
        viewModelScope.launch {
            presetRepository.loadSampleEnvironment()
                .onSuccess { res ->
                    val msg = if (res.addedEnvironments > 0) {
                        UiText.Res(R.string.env_mgmt_msg_sample_loaded, listOf(res.addedPresets))
                    } else {
                        UiText.Res(R.string.env_mgmt_msg_sample_already_present)
                    }
                    _snackbarEvents.tryEmit(PresetMgmtSnackbar(msg))
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(UiText.Plain(err.message ?: "Failed to load sample environment"))
                    )
                }
        }
    }

    fun parseAndPreviewImport(rawJson: String) {
        when (val parsed = PresetJsonCodec.parseImportPayload(rawJson)) {
            is PresetImportParseResult.Failure -> {
                AppLogger.w(LogCategory.APP, "Preset import validation failed: ${parsed.errorMessage}")
                pendingImportDraft.value = null
                importErrorState.value = parsed.errorMessage
            }
            is PresetImportParseResult.Success -> {
                parsed.warnings.forEach { warning ->
                    AppLogger.w(LogCategory.APP, "Preset import warning: $warning")
                }
                importErrorState.value = null
                pendingImportDraft.value = PendingImportDraft(parsed = parsed)
            }
        }
    }

    fun setImportMode(mode: PresetImportMode) {
        pendingImportDraft.update { current ->
            current?.copy(mode = mode)
        }
    }

    fun setGlobalConflictResolution(resolution: ConflictResolution) {
        pendingImportDraft.update { current ->
            current?.copy(
                globalConflictResolution = resolution,
                itemOverrides = emptyMap(),
                envOverrides = emptyMap(),
                workflowOverrides = emptyMap(),
            )
        }
    }

    fun overrideItemConflictResolution(itemKey: String, resolution: ConflictResolution) {
        pendingImportDraft.update { current ->
            current?.copy(itemOverrides = current.itemOverrides + (itemKey to resolution))
        }
    }

    fun overrideEnvironmentConflictResolution(envKey: String, resolution: ConflictResolution) {
        pendingImportDraft.update { current ->
            current?.copy(envOverrides = current.envOverrides + (envKey to resolution))
        }
    }

    fun overrideWorkflowConflictResolution(workflowKey: String, resolution: ConflictResolution) {
        pendingImportDraft.update { current ->
            current?.copy(workflowOverrides = current.workflowOverrides + (workflowKey to resolution))
        }
    }

    fun dismissImportPreview() {
        pendingImportDraft.value = null
        importErrorState.value = null
    }

    fun dismissImportError() {
        importErrorState.value = null
    }

    fun applyImportPreview() {
        val draft = pendingImportDraft.value ?: return
        val preview = buildPreview(draft, presetRepository.catalog.value)
        viewModelScope.launch {
            presetRepository.applyImport(preview)
                .onSuccess { summary ->
                    dismissImportPreview()
                    val addedTotal = summary.addedCount + summary.addedEnvironmentsCount + summary.addedWorkflowsCount
                    val updatedTotal = summary.updatedCount + summary.updatedEnvironmentsCount + summary.updatedWorkflowsCount
                    val skippedTotal = summary.skippedCount + summary.skippedEnvironmentsCount + summary.skippedWorkflowsCount
                    val hasWfActivity = summary.addedWorkflowsCount > 0 ||
                        summary.updatedWorkflowsCount > 0 ||
                        summary.skippedWorkflowsCount > 0
                    val hasEnvActivity = summary.addedEnvironmentsCount > 0 ||
                        summary.updatedEnvironmentsCount > 0 ||
                        summary.skippedEnvironmentsCount > 0
                    val message = when {
                        hasWfActivity -> UiText.Res(
                            R.string.wf_import_applied_msg,
                            listOf(
                                summary.addedCount,
                                summary.addedEnvironmentsCount,
                                summary.addedWorkflowsCount,
                                updatedTotal,
                                skippedTotal,
                            ),
                        )
                        hasEnvActivity -> UiText.Res(
                            R.string.env_import_applied_msg,
                            listOf(
                                summary.addedCount,
                                summary.addedEnvironmentsCount,
                                updatedTotal,
                                skippedTotal,
                            ),
                        )
                        else -> UiText.Res(
                            R.string.preset_import_applied_msg,
                            listOf(summary.addedCount, summary.updatedCount, summary.skippedCount),
                        )
                    }
                    _snackbarEvents.tryEmit(
                        PresetMgmtSnackbar(
                            message = message,
                            offersUndo = addedTotal > 0 ||
                                updatedTotal > 0 ||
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

    fun prepareExport(
        includeManaged: Boolean,
        singleEnvironment: PresetEnvironment? = null,
        singleWorkflow: PresetWorkflow? = null,
        includeReferencedPresets: Boolean = true,
    ) {
        val catalog = presetRepository.catalog.value
        val result = PresetJsonCodec.exportToJson(
            allPresets = catalog.presets,
            includeManaged = includeManaged,
            allEnvironments = catalog.environments,
            selectedEnvironments = singleEnvironment?.let { listOf(it) },
            includeReferencedPresets = includeReferencedPresets,
            allWorkflows = catalog.workflows,
            selectedWorkflows = singleWorkflow?.let { listOf(it) },
        )
        if (
            result.exportedCount == 0 &&
            result.exportedEnvironmentCount == 0 &&
            result.exportedWorkflowCount == 0 &&
            result.excludedMdmCount == 0
        ) {
            _snackbarEvents.tryEmit(
                PresetMgmtSnackbar(UiText.Res(R.string.preset_export_empty_msg))
            )
            return
        }
        pendingExportState.value = PendingExportState(
            result = result,
            includeManaged = includeManaged,
            singleEnvironment = singleEnvironment,
            singleWorkflow = singleWorkflow,
            includeReferencedPresets = includeReferencedPresets,
            showCredentialWarning = result.curlWithHeadersCount > 0,
        )
    }

    fun setExportIncludeReferencedPresets(include: Boolean) {
        val current = pendingExportState.value ?: return
        val catalog = presetRepository.catalog.value
        val updatedResult = PresetJsonCodec.exportToJson(
            allPresets = catalog.presets,
            includeManaged = current.includeManaged,
            allEnvironments = catalog.environments,
            selectedEnvironments = current.singleEnvironment?.let { listOf(it) },
            includeReferencedPresets = include,
            allWorkflows = catalog.workflows,
            selectedWorkflows = current.singleWorkflow?.let { listOf(it) },
        )
        pendingExportState.value = current.copy(
            result = updatedResult,
            includeReferencedPresets = include,
            showCredentialWarning = updatedResult.curlWithHeadersCount > 0,
        )
    }

    fun acknowledgeCredentialWarning() {
        pendingExportState.update { current ->
            current?.copy(showCredentialWarning = false)
        }
    }

    fun dismissExportDialog() {
        pendingExportState.value = null
    }

    private fun buildPreview(
        draft: PendingImportDraft,
        catalog: PresetCatalog,
    ): PresetImportPreview {
        var preview = PresetJsonCodec.buildImportPreview(
            parsed = draft.parsed,
            existingCatalog = catalog,
            mode = draft.mode,
            globalConflictResolution = draft.globalConflictResolution,
        )
        draft.itemOverrides.forEach { (itemKey, resolution) ->
            preview = PresetJsonCodec.overrideItemConflictResolution(preview, itemKey, resolution)
        }
        draft.envOverrides.forEach { (envKey, resolution) ->
            preview = PresetJsonCodec.overrideEnvironmentConflictResolution(preview, envKey, resolution)
        }
        draft.workflowOverrides.forEach { (wfKey, resolution) ->
            preview = PresetJsonCodec.overrideWorkflowConflictResolution(preview, wfKey, resolution)
        }
        return preview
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
                    val container = AppContainer.getInstance(context)
                    return PresetManagementViewModel(
                        presetRepository = container.presetRepository,
                        managedPresetProvider = container.managedPresetProvider,
                    ) as T
                }
            }
    }
}
