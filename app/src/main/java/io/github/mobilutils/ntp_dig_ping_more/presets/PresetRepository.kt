package io.github.mobilutils.ntp_dig_ping_more.presets

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ImportApplySummary(
    val addedCount: Int,
    val updatedCount: Int,
    val skippedCount: Int,
    val addedEnvironmentsCount: Int = 0,
    val updatedEnvironmentsCount: Int = 0,
    val skippedEnvironmentsCount: Int = 0,
    val addedWorkflowsCount: Int = 0,
    val updatedWorkflowsCount: Int = 0,
    val skippedWorkflowsCount: Int = 0,
)

data class SampleEnvironmentLoadResult(
    val addedPresets: Int,
    val addedEnvironments: Int,
)

data class SampleWorkflowLoadResult(
    val addedPresets: Int,
    val addedWorkflows: Int,
)

private data class ImportUndoSnapshot(
    val fileExistedBefore: Boolean,
    val previousPersonal: List<Preset>,
    val previousPersonalEnvironments: List<PresetEnvironment>,
    val previousPersonalWorkflows: List<PresetWorkflow>,
    val previousSelections: PresetSelectionData,
)

/**
 * Single process-wide source of truth for presets across all diagnostic tools.
 *
 * - Merges personal (`LOCAL`, `IMPORTED`) presets from [PresetStore] with managed (`MDM`) presets.
 * - Enforces ownership: `MDM` presets cannot be modified, renamed, or deleted.
 * - Exposes immutable snapshots via [catalog].
 */
class PresetRepository(
    private val store: PresetStore,
    private val selectionStore: PresetSelectionStore,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val mutex = Mutex()
    private val persistMutex = Mutex()
    private val initialized = CompletableDeferred<Unit>()
    @Volatile
    private var initialManagedSync: CompletableDeferred<Unit>? = null

    private var personalPresets: List<Preset> = emptyList()
    private var managedPresets: List<Preset> = emptyList()
    private var personalEnvironments: List<PresetEnvironment> = emptyList()
    private var managedEnvironments: List<PresetEnvironment> = emptyList()
    private var personalWorkflows: List<PresetWorkflow> = emptyList()
    private var managedWorkflows: List<PresetWorkflow> = emptyList()
    private var selectionData: PresetSelectionData = PresetSelectionData()
    private var removedMdmNotices: Map<PresetFeature, String> = emptyMap()
    private var dirtyFeatures: Set<PresetFeature> = emptySet()
    private var featureReapplyVersions: Map<PresetFeature, Long> = emptyMap()
    private var lastImportUndo: ImportUndoSnapshot? = null

    private val _catalog = MutableStateFlow(PresetCatalog())
    val catalog: StateFlow<PresetCatalog> = _catalog.asStateFlow()

    private val _canUndoLastImport = MutableStateFlow(false)
    val canUndoLastImport: StateFlow<Boolean> = _canUndoLastImport.asStateFlow()

    init {
        scope.launch {
            try {
                mutex.withLock {
                    val bundle = store.loadBundle()
                    personalPresets = bundle.presets
                    personalEnvironments = bundle.environments
                    personalWorkflows = bundle.workflows
                    val loadedSelections = selectionStore.read()
                    selectionData = pruneMissingSelections(
                        data = loadedSelections,
                        personal = personalPresets,
                        managed = managedPresets,
                        personalEnvironments = personalEnvironments,
                        managedEnvironments = managedEnvironments,
                        pruneManaged = false,
                    )
                    if (selectionData != loadedSelections) {
                        publishLocked()
                        persistSelectionsLocked()
                    } else {
                        publishLocked()
                    }
                }
            } finally {
                initialized.complete(Unit)
            }
        }
    }

    private suspend fun persistLatestSelections() {
        persistMutex.withLock {
            val snapshot = mutex.withLock { selectionData }
            selectionStore.write(snapshot)
        }
    }

    private suspend fun persistSelectionsLocked() {
        selectionStore.write(selectionData)
    }

    suspend fun awaitLoaded() {
        initialized.await()
    }

    /**
     * Marks that a [ManagedPresetProvider] is attached and will complete an initial
     * managed preset sync before legacy MDM defaults should be evaluated.
     */
    fun beginInitialManagedSync() {
        synchronized(this) {
            if (initialManagedSync == null) {
                initialManagedSync = CompletableDeferred()
            }
        }
    }

    fun markInitialManagedSyncComplete() {
        initialManagedSync?.complete(Unit)
    }

    /**
     * Waits for initial personal preset hydration and (if a [ManagedPresetProvider]
     * is attached) the initial MDM `presets_json` sync before evaluating legacy MDM defaults.
     */
    suspend fun awaitReadyForMdmDefaults() {
        initialized.await()
        initialManagedSync?.await()
    }

    suspend fun createLocalPreset(
        name: String,
        feature: PresetFeature,
        configuration: PresetConfiguration,
        ipv6: Boolean? = null,
        description: String? = null,
        tags: List<String> = emptyList(),
        selectAfterCreate: Boolean = true,
    ): Result<Preset> {
        initialized.await()
        return mutex.withLock {
            val now = clockMillis()
            val existingIds = personalPresets
                .filter { it.feature == feature }
                .map { it.id }
                .toSet()
            val candidate = Preset(
                id = PresetIdGenerator.generate(existingIds),
                name = name,
                feature = feature,
                source = PresetSource.LOCAL,
                configuration = configuration,
                ipv6 = ipv6,
                description = description,
                tags = tags,
                exportable = true,
                createdAt = now,
                updatedAt = now,
            )
            val validated = PresetValidator.validate(candidate).getOrElse { return@withLock Result.failure(it) }
            val nextPersonal = personalPresets + validated
            store.saveBundle(nextPersonal, personalEnvironments, personalWorkflows)
            personalPresets = nextPersonal
            clearUndoLocked()

            if (selectAfterCreate) {
                removedMdmNotices = removedMdmNotices - feature
                dirtyFeatures = dirtyFeatures - feature
                selectionData = updateSelectionData(selectionData, feature, validated.ref)
                selectionStore.write(selectionData)
            }
            publishLocked()
            Result.success(validated)
        }
    }

    suspend fun updatePreset(
        ref: PresetRef,
        name: String? = null,
        configuration: PresetConfiguration? = null,
        ipv6: Boolean? = null,
        updateIpv6: Boolean = false,
        description: String? = null,
        updateDescription: Boolean = false,
        tags: List<String>? = null,
    ): Result<Preset> {
        initialized.await()
        return mutex.withLock {
            if (ref.source == PresetSource.MDM) {
                return@withLock Result.failure(IllegalStateException("Managed MDM presets cannot be modified"))
            }
            val index = personalPresets.indexOfFirst { it.source == ref.source && it.id == ref.id }
            if (index < 0) {
                return@withLock Result.failure(NoSuchElementException("Preset not found: ${ref.id}"))
            }
            val current = personalPresets[index]
            val updatedCandidate = current.copy(
                name = name ?: current.name,
                configuration = configuration ?: current.configuration,
                ipv6 = if (updateIpv6) ipv6 else current.ipv6,
                description = if (updateDescription) description else current.description,
                tags = tags ?: current.tags,
                updatedAt = clockMillis(),
            )
            val validated = PresetValidator.validate(updatedCandidate).getOrElse {
                return@withLock Result.failure(it)
            }
            val nextPersonal = personalPresets.toMutableList().apply { set(index, validated) }
            store.saveBundle(nextPersonal, personalEnvironments, personalWorkflows)
            personalPresets = nextPersonal
            clearUndoLocked()
            publishLocked()
            Result.success(validated)
        }
    }

    suspend fun renamePreset(ref: PresetRef, newName: String): Result<Preset> =
        updatePreset(ref = ref, name = newName)

    suspend fun duplicatePreset(
        ref: PresetRef,
        newName: String? = null,
        selectCopy: Boolean = false,
    ): Result<Preset> {
        initialized.await()
        return mutex.withLock {
            val original = allPresetsLocked().firstOrNull { it.ref == ref }
                ?: return@withLock Result.failure(NoSuchElementException("Preset not found: ${ref.id}"))
            val copyName = (newName ?: "${original.name} (copy)")
                .trim()
                .take(PresetValidator.MAX_NAME_LENGTH)
            val now = clockMillis()
            val existingIds = personalPresets
                .filter { it.feature == original.feature }
                .map { it.id }
                .toSet()
            val candidate = Preset(
                id = PresetIdGenerator.generate(existingIds),
                name = copyName,
                feature = original.feature,
                source = PresetSource.LOCAL,
                configuration = original.configuration,
                ipv6 = original.ipv6,
                description = original.description,
                tags = original.tags,
                exportable = true,
                createdAt = now,
                updatedAt = now,
            )
            val validated = PresetValidator.validate(candidate).getOrElse { return@withLock Result.failure(it) }
            val nextPersonal = personalPresets + validated
            store.saveBundle(nextPersonal, personalEnvironments, personalWorkflows)
            personalPresets = nextPersonal
            clearUndoLocked()

            if (selectCopy) {
                dirtyFeatures = dirtyFeatures - validated.feature
                selectionData = updateSelectionData(selectionData, validated.feature, validated.ref)
                selectionStore.write(selectionData)
            }
            publishLocked()
            Result.success(validated)
        }
    }

    suspend fun deletePreset(ref: PresetRef): Result<Unit> {
        initialized.await()
        return mutex.withLock {
            if (ref.source == PresetSource.MDM) {
                return@withLock Result.failure(IllegalStateException("Managed MDM presets cannot be deleted"))
            }
            val nextPersonal = personalPresets.filterNot { it.source == ref.source && it.id == ref.id }
            if (nextPersonal.size == personalPresets.size) {
                return@withLock Result.failure(NoSuchElementException("Preset not found: ${ref.id}"))
            }
            store.saveBundle(nextPersonal, personalEnvironments, personalWorkflows)
            personalPresets = nextPersonal
            clearUndoLocked()

            val cleanedSelections = selectionData.selections.filterValues { it != ref }
            val cleanedPinned = selectionData.pinned - ref
            val cleanedRecent = selectionData.recentOrder.filterNot { it == ref }
            dirtyFeatures = dirtyFeatures.filterNot { selectionData.selections[it] == ref }.toSet()
            selectionData = selectionData.copy(
                selections = cleanedSelections,
                pinned = cleanedPinned,
                recentOrder = cleanedRecent,
            )
            selectionStore.write(selectionData)
            publishLocked()
            Result.success(Unit)
        }
    }

    suspend fun selectPreset(feature: PresetFeature, ref: PresetRef?) {
        initialized.await()
        var changed = false
        mutex.withLock {
            if (ref != null) {
                val target = allPresetsLocked().firstOrNull { it.ref == ref && it.feature == feature } ?: return@withLock
                removedMdmNotices = removedMdmNotices - feature
                dirtyFeatures = dirtyFeatures - feature
                selectionData = updateSelectionData(selectionData, feature, target.ref)
            } else {
                dirtyFeatures = dirtyFeatures - feature
                selectionData = selectionData.copy(
                    selections = selectionData.selections - feature,
                )
            }
            publishLocked()
            changed = true
        }
        if (changed) {
            persistLatestSelections()
        }
    }

    suspend fun setFeatureModified(feature: PresetFeature, modified: Boolean) {
        if (!initialized.isCompleted && !modified) return
        initialized.await()
        mutex.withLock {
            val currentlyDirty = feature in dirtyFeatures
            if (currentlyDirty == modified) return@withLock
            dirtyFeatures = if (modified) dirtyFeatures + feature else dirtyFeatures - feature
            publishLocked()
        }
    }

    suspend fun createLocalEnvironment(
        name: String,
        description: String? = null,
        selections: Map<PresetFeature, String>,
        selectAfterCreate: Boolean = false,
    ): Result<PresetEnvironment> {
        initialized.await()
        return mutex.withLock {
            val now = clockMillis()
            val existingIds = allEnvironmentsLocked().map { it.id }.toSet()
            val candidate = PresetEnvironment(
                id = PresetIdGenerator.generateEnvironment(existingIds),
                name = name,
                description = description,
                selections = selections,
                source = PresetSource.LOCAL,
                createdAt = now,
                updatedAt = now,
            )
            val validated = PresetValidator.validateEnvironment(candidate).getOrElse {
                return@withLock Result.failure(it)
            }
            val nextEnvs = personalEnvironments + validated
            store.saveBundle(personalPresets, nextEnvs, personalWorkflows)
            personalEnvironments = nextEnvs
            clearUndoLocked()
            if (selectAfterCreate) {
                applyEnvironmentSelectionsLocked(validated, forceReapply = true)
                selectionStore.write(selectionData)
            }
            publishLocked()
            Result.success(validated)
        }
    }

    suspend fun updateEnvironment(
        ref: PresetRef,
        name: String? = null,
        description: String? = null,
        updateDescription: Boolean = false,
        selections: Map<PresetFeature, String>? = null,
        reapplyIfActive: Boolean = false,
    ): Result<PresetEnvironment> {
        initialized.await()
        return mutex.withLock {
            if (ref.source == PresetSource.MDM) {
                return@withLock Result.failure(IllegalStateException("Managed MDM environments cannot be modified"))
            }
            val index = personalEnvironments.indexOfFirst { it.source == ref.source && it.id == ref.id }
            if (index < 0) {
                return@withLock Result.failure(NoSuchElementException("Environment not found: ${ref.id}"))
            }
            val current = personalEnvironments[index]
            val candidate = current.copy(
                name = name ?: current.name,
                description = if (updateDescription) description else current.description,
                selections = selections ?: current.selections,
                updatedAt = clockMillis(),
            )
            val validated = PresetValidator.validateEnvironment(candidate).getOrElse {
                return@withLock Result.failure(it)
            }
            val nextEnvs = personalEnvironments.toMutableList().apply { set(index, validated) }
            store.saveBundle(personalPresets, nextEnvs, personalWorkflows)
            personalEnvironments = nextEnvs
            clearUndoLocked()
            if (reapplyIfActive && selectionData.activeEnvironment == validated.ref) {
                applyEnvironmentSelectionsLocked(validated, forceReapply = true)
                selectionStore.write(selectionData)
            }
            publishLocked()
            Result.success(validated)
        }
    }

    suspend fun renameEnvironment(ref: PresetRef, newName: String): Result<PresetEnvironment> =
        updateEnvironment(ref = ref, name = newName)

    suspend fun duplicateEnvironment(
        ref: PresetRef,
        newName: String? = null,
        selectCopy: Boolean = false,
    ): Result<PresetEnvironment> {
        initialized.await()
        return mutex.withLock {
            val original = allEnvironmentsLocked().firstOrNull { it.ref == ref }
                ?: return@withLock Result.failure(NoSuchElementException("Environment not found: ${ref.id}"))
            val copyName = (newName ?: "${original.name} (copy)")
                .trim()
                .take(PresetValidator.MAX_NAME_LENGTH)
            val now = clockMillis()
            val existingIds = allEnvironmentsLocked().map { it.id }.toSet()
            val candidate = PresetEnvironment(
                id = PresetIdGenerator.generateEnvironment(existingIds),
                name = copyName,
                description = original.description,
                selections = original.selections,
                source = PresetSource.LOCAL,
                createdAt = now,
                updatedAt = now,
            )
            val validated = PresetValidator.validateEnvironment(candidate).getOrElse {
                return@withLock Result.failure(it)
            }
            val nextEnvs = personalEnvironments + validated
            store.saveBundle(personalPresets, nextEnvs, personalWorkflows)
            personalEnvironments = nextEnvs
            clearUndoLocked()
            if (selectCopy) {
                applyEnvironmentSelectionsLocked(validated, forceReapply = true)
                selectionStore.write(selectionData)
            }
            publishLocked()
            Result.success(validated)
        }
    }

    suspend fun deleteEnvironment(ref: PresetRef): Result<Unit> {
        initialized.await()
        return mutex.withLock {
            if (ref.source == PresetSource.MDM) {
                return@withLock Result.failure(IllegalStateException("Managed MDM environments cannot be deleted"))
            }
            val nextEnvs = personalEnvironments.filterNot { it.source == ref.source && it.id == ref.id }
            if (nextEnvs.size == personalEnvironments.size) {
                return@withLock Result.failure(NoSuchElementException("Environment not found: ${ref.id}"))
            }
            store.saveBundle(personalPresets, nextEnvs, personalWorkflows)
            personalEnvironments = nextEnvs
            clearUndoLocked()
            if (selectionData.activeEnvironment == ref) {
                selectionData = selectionData.copy(activeEnvironment = null)
                selectionStore.write(selectionData)
            }
            publishLocked()
            Result.success(Unit)
        }
    }

    suspend fun createLocalWorkflow(
        name: String,
        description: String? = null,
        tags: List<String> = emptyList(),
        steps: List<WorkflowStep>,
    ): Result<PresetWorkflow> {
        initialized.await()
        return mutex.withLock {
            val now = clockMillis()
            val existingIds = allWorkflowsLocked().map { it.id }.toSet()
            val candidate = PresetWorkflow(
                id = PresetIdGenerator.generateWorkflow(existingIds),
                name = name,
                description = description,
                tags = tags,
                steps = steps,
                source = PresetSource.LOCAL,
                createdAt = now,
                updatedAt = now,
            )
            val validated = PresetValidator.validateWorkflow(candidate).getOrElse {
                return@withLock Result.failure(it)
            }
            val nextWorkflows = personalWorkflows + validated
            store.saveBundle(personalPresets, personalEnvironments, nextWorkflows)
            personalWorkflows = nextWorkflows
            clearUndoLocked()
            publishLocked()
            Result.success(validated)
        }
    }

    suspend fun updateWorkflow(
        ref: PresetRef,
        name: String? = null,
        description: String? = null,
        updateDescription: Boolean = false,
        tags: List<String>? = null,
        steps: List<WorkflowStep>? = null,
    ): Result<PresetWorkflow> {
        initialized.await()
        return mutex.withLock {
            if (ref.source == PresetSource.MDM) {
                return@withLock Result.failure(IllegalStateException("Managed MDM workflows cannot be modified"))
            }
            val index = personalWorkflows.indexOfFirst { it.source == ref.source && it.id == ref.id }
            if (index < 0) {
                return@withLock Result.failure(NoSuchElementException("Workflow not found: ${ref.id}"))
            }
            val current = personalWorkflows[index]
            val candidate = current.copy(
                name = name ?: current.name,
                description = if (updateDescription) description else current.description,
                tags = tags ?: current.tags,
                steps = steps ?: current.steps,
                updatedAt = clockMillis(),
            )
            val validated = PresetValidator.validateWorkflow(candidate).getOrElse {
                return@withLock Result.failure(it)
            }
            val nextWorkflows = personalWorkflows.toMutableList().apply { set(index, validated) }
            store.saveBundle(personalPresets, personalEnvironments, nextWorkflows)
            personalWorkflows = nextWorkflows
            clearUndoLocked()
            publishLocked()
            Result.success(validated)
        }
    }

    suspend fun renameWorkflow(ref: PresetRef, newName: String): Result<PresetWorkflow> =
        updateWorkflow(ref = ref, name = newName)

    suspend fun duplicateWorkflow(
        ref: PresetRef,
        newName: String? = null,
    ): Result<PresetWorkflow> {
        initialized.await()
        return mutex.withLock {
            val original = allWorkflowsLocked().firstOrNull { it.ref == ref }
                ?: return@withLock Result.failure(NoSuchElementException("Workflow not found: ${ref.id}"))
            val copyName = (newName ?: "${original.name} (copy)")
                .trim()
                .take(PresetValidator.MAX_NAME_LENGTH)
            val now = clockMillis()
            val existingIds = allWorkflowsLocked().map { it.id }.toSet()
            val candidate = PresetWorkflow(
                id = PresetIdGenerator.generateWorkflow(existingIds),
                name = copyName,
                description = original.description,
                tags = original.tags,
                steps = original.steps,
                source = PresetSource.LOCAL,
                createdAt = now,
                updatedAt = now,
            )
            val validated = PresetValidator.validateWorkflow(candidate).getOrElse {
                return@withLock Result.failure(it)
            }
            val nextWorkflows = personalWorkflows + validated
            store.saveBundle(personalPresets, personalEnvironments, nextWorkflows)
            personalWorkflows = nextWorkflows
            clearUndoLocked()
            publishLocked()
            Result.success(validated)
        }
    }

    suspend fun deleteWorkflow(ref: PresetRef): Result<Unit> {
        initialized.await()
        return mutex.withLock {
            if (ref.source == PresetSource.MDM) {
                return@withLock Result.failure(IllegalStateException("Managed MDM workflows cannot be deleted"))
            }
            val nextWorkflows = personalWorkflows.filterNot { it.source == ref.source && it.id == ref.id }
            if (nextWorkflows.size == personalWorkflows.size) {
                return@withLock Result.failure(NoSuchElementException("Workflow not found: ${ref.id}"))
            }
            store.saveBundle(personalPresets, personalEnvironments, nextWorkflows)
            personalWorkflows = nextWorkflows
            clearUndoLocked()
            publishLocked()
            Result.success(Unit)
        }
    }

    suspend fun selectEnvironment(ref: PresetRef?, forceReapply: Boolean = false) {
        initialized.await()
        var changed = false
        mutex.withLock {
            if (ref == null) {
                if (selectionData.activeEnvironment != null) {
                    selectionData = selectionData.copy(activeEnvironment = null)
                    publishLocked()
                    changed = true
                }
                return@withLock
            }
            val target = allEnvironmentsLocked().firstOrNull { it.ref == ref } ?: return@withLock
            applyEnvironmentSelectionsLocked(target, forceReapply = forceReapply)
            publishLocked()
            changed = true
        }
        if (changed) {
            persistLatestSelections()
        }
    }

    private fun applyEnvironmentSelectionsLocked(env: PresetEnvironment, forceReapply: Boolean) {
        val currentSelections = selectionData.selections.toMutableMap()
        val recentUpdates = mutableListOf<PresetRef>()
        val nextReapplyVersions = featureReapplyVersions.toMutableMap()
        val catalogSnapshot = PresetCatalog(
            presets = allPresetsLocked(),
            selections = currentSelections,
        )
        env.selections.forEach { (feature, presetId) ->
            val resolved = catalogSnapshot.resolvePresetForEnvironment(feature, presetId)
            if (resolved != null) {
                val changedSelection = currentSelections[feature] != resolved.ref
                val wasDirty = feature in dirtyFeatures
                currentSelections[feature] = resolved.ref
                recentUpdates.add(resolved.ref)
                removedMdmNotices = removedMdmNotices - feature
                dirtyFeatures = dirtyFeatures - feature
                if (forceReapply || changedSelection || wasDirty) {
                    nextReapplyVersions[feature] = (nextReapplyVersions[feature] ?: 0L) + 1L
                }
            }
        }
        val nextRecent = (recentUpdates + selectionData.recentOrder.filterNot { it in recentUpdates })
        selectionData = selectionData.copy(
            selections = currentSelections.toMap(),
            recentOrder = nextRecent,
            activeEnvironment = env.ref,
        )
        featureReapplyVersions = nextReapplyVersions.toMap()
    }

    suspend fun dismissRemovedMdmNotice(feature: PresetFeature) {
        initialized.await()
        mutex.withLock {
            if (feature in removedMdmNotices) {
                removedMdmNotices = removedMdmNotices - feature
                publishLocked()
            }
        }
    }

    suspend fun togglePin(ref: PresetRef) {
        initialized.await()
        mutex.withLock {
            val nextPinned = if (ref in selectionData.pinned) {
                selectionData.pinned - ref
            } else {
                selectionData.pinned + ref
            }
            selectionData = selectionData.copy(pinned = nextPinned)
            publishLocked()
        }
        persistLatestSelections()
    }

    /**
     * Atomically replaces the managed ([PresetSource.MDM]) preset collection without
     * touching [PresetSource.LOCAL] or [PresetSource.IMPORTED] presets.
     * Any active selection pointing to a removed MDM preset is cleared without auto-selecting another.
     */
    suspend fun replaceManagedPresets(managed: List<Preset>) {
        replaceManagedCatalog(managedPresetsList = managed, managedEnvironmentsList = managedEnvironments)
    }

    /**
     * Atomically replaces managed ([PresetSource.MDM]) presets, environments, and workflows
     * without touching user-owned items.
     */
    suspend fun replaceManagedCatalog(
        managedPresetsList: List<Preset>,
        managedEnvironmentsList: List<PresetEnvironment>,
        managedWorkflowsList: List<PresetWorkflow> = emptyList(),
    ) {
        initialized.await()
        mutex.withLock {
            val validManaged = managedPresetsList.mapNotNull { candidate ->
                PresetValidator.validate(candidate.copy(source = PresetSource.MDM)).getOrNull()
            }
            val validManagedEnvs = managedEnvironmentsList.mapNotNull { candidate ->
                PresetValidator.validateEnvironment(candidate.copy(source = PresetSource.MDM)).getOrNull()
            }
            val validManagedWorkflows = managedWorkflowsList.mapNotNull { candidate ->
                PresetValidator.validateWorkflow(candidate.copy(source = PresetSource.MDM)).getOrNull()
            }
            val validManagedRefs = validManaged.map { it.ref }.toSet()
            val newlyRemovedByFeature = buildMap {
                selectionData.selections.forEach { (feature, ref) ->
                    if (ref.source == PresetSource.MDM && ref !in validManagedRefs) {
                        val oldName = managedPresets.firstOrNull { it.ref == ref }?.name ?: ref.id
                        put(feature, oldName)
                    }
                }
            }
            if (newlyRemovedByFeature.isNotEmpty()) {
                removedMdmNotices = removedMdmNotices + newlyRemovedByFeature
            }
            managedPresets = validManaged
            managedEnvironments = validManagedEnvs
            managedWorkflows = validManagedWorkflows
            val pruned = pruneMissingSelections(
                data = selectionData,
                personal = personalPresets,
                managed = managedPresets,
                personalEnvironments = personalEnvironments,
                managedEnvironments = managedEnvironments,
                pruneManaged = true,
            )
            if (pruned != selectionData) {
                selectionData = pruned
                selectionStore.write(selectionData)
            }
            publishLocked()
        }
    }

    /**
     * Atomically applies a reviewed [PresetImportPreview] (MERGE or REPLACE_PERSONAL),
     * preserving `.bak` and storing an undo snapshot to restore the pre-import state.
     */
    suspend fun applyImport(preview: PresetImportPreview): Result<ImportApplySummary> {
        initialized.await()
        return mutex.withLock {
            val fileExistedBefore = store.file.exists()
            val previousPersonal = personalPresets
            val previousPersonalEnvironments = personalEnvironments
            val previousPersonalWorkflows = personalWorkflows
            val previousSelectionData = selectionData

            val now = clockMillis()
            val nextPersonal = if (preview.mode == PresetImportMode.REPLACE_PERSONAL) {
                mutableListOf()
            } else {
                personalPresets.toMutableList()
            }
            val nextPersonalEnvs = if (preview.mode == PresetImportMode.REPLACE_PERSONAL) {
                mutableListOf()
            } else {
                personalEnvironments.toMutableList()
            }
            val nextPersonalWorkflows = if (preview.mode == PresetImportMode.REPLACE_PERSONAL) {
                mutableListOf()
            } else {
                personalWorkflows.toMutableList()
            }

            fun usedIdsFor(feature: PresetFeature): MutableSet<String> = buildSet {
                nextPersonal.filter { it.feature == feature }.forEach { add(it.id) }
                managedPresets.filter { it.feature == feature }.forEach { add(it.id) }
            }.toMutableSet()

            fun usedEnvIds(): MutableSet<String> = buildSet {
                nextPersonalEnvs.forEach { add(it.id) }
                managedEnvironments.forEach { add(it.id) }
            }.toMutableSet()

            fun usedWorkflowIds(): MutableSet<String> = buildSet {
                nextPersonalWorkflows.forEach { add(it.id) }
                managedWorkflows.forEach { add(it.id) }
            }.toMutableSet()

            var addedCount = 0
            var updatedCount = 0
            var skippedCount = 0
            val rekeyedPresetIds = mutableMapOf<Pair<PresetFeature, String>, String>()

            preview.items.forEach { item ->
                if (item.status == ImportItemStatus.IDENTICAL_SKIPPED) {
                    skippedCount++
                    return@forEach
                }

                val p = item.parsed.preset
                if (
                    item.status == ImportItemStatus.CONFLICT &&
                    item.effectiveResolution == ConflictResolution.UPDATE_EXISTING &&
                    !item.conflictIsMdm &&
                    item.existingConflict != null
                ) {
                    val existingIdx = nextPersonal.indexOfFirst {
                        it.feature == p.feature && it.id == item.existingConflict.id
                    }
                    if (existingIdx >= 0) {
                        val existing = nextPersonal[existingIdx]
                        val updated = existing.copy(
                            name = p.name,
                            configuration = p.configuration,
                            ipv6 = p.ipv6,
                            description = p.description,
                            tags = p.tags,
                            updatedAt = now,
                        )
                        val validated = PresetValidator.validate(updated).getOrElse {
                            return@withLock Result.failure(it)
                        }
                        nextPersonal[existingIdx] = validated
                        updatedCount++
                        return@forEach
                    }
                }

                val usedIds = usedIdsFor(p.feature)
                val requestedId = item.parsed.explicitId
                val finalId = if (requestedId != null && requestedId !in usedIds) {
                    requestedId
                } else {
                    PresetIdGenerator.generate(usedIds)
                }
                if (requestedId != null && finalId != requestedId) {
                    rekeyedPresetIds[p.feature to requestedId] = finalId
                }
                val newPreset = p.copy(
                    id = finalId,
                    source = PresetSource.IMPORTED,
                    exportable = true,
                    createdAt = now,
                    updatedAt = now,
                )
                val validated = PresetValidator.validate(newPreset).getOrElse {
                    return@withLock Result.failure(it)
                }
                nextPersonal.add(validated)
                addedCount++
            }

            var addedEnvCount = 0
            var updatedEnvCount = 0
            var skippedEnvCount = 0

            preview.environments.forEach { envItem ->
                if (envItem.status == ImportItemStatus.IDENTICAL_SKIPPED) {
                    skippedEnvCount++
                    return@forEach
                }
                val env = envItem.parsed.environment
                val rewrittenSelections = env.selections.mapValues { (feature, presetId) ->
                    rekeyedPresetIds[feature to presetId] ?: presetId
                }

                if (
                    envItem.status == ImportItemStatus.CONFLICT &&
                    envItem.effectiveResolution == ConflictResolution.UPDATE_EXISTING &&
                    !envItem.conflictIsMdm &&
                    envItem.existingConflict != null
                ) {
                    val existingIdx = nextPersonalEnvs.indexOfFirst { it.id == envItem.existingConflict.id }
                    if (existingIdx >= 0) {
                        val existing = nextPersonalEnvs[existingIdx]
                        val updated = existing.copy(
                            name = env.name,
                            description = env.description,
                            selections = rewrittenSelections,
                            updatedAt = now,
                        )
                        val validated = PresetValidator.validateEnvironment(updated).getOrElse {
                            return@withLock Result.failure(it)
                        }
                        nextPersonalEnvs[existingIdx] = validated
                        updatedEnvCount++
                        return@forEach
                    }
                }

                val usedIds = usedEnvIds()
                val requestedId = envItem.parsed.explicitId
                val finalId = if (requestedId != null && requestedId !in usedIds) {
                    requestedId
                } else {
                    PresetIdGenerator.generateEnvironment(usedIds)
                }
                val newEnv = env.copy(
                    id = finalId,
                    selections = rewrittenSelections,
                    source = PresetSource.IMPORTED,
                    createdAt = now,
                    updatedAt = now,
                )
                val validated = PresetValidator.validateEnvironment(newEnv).getOrElse {
                    return@withLock Result.failure(it)
                }
                nextPersonalEnvs.add(validated)
                addedEnvCount++
            }

            var addedWfCount = 0
            var updatedWfCount = 0
            var skippedWfCount = 0

            preview.workflows.forEach { wfItem ->
                if (wfItem.status == ImportItemStatus.IDENTICAL_SKIPPED) {
                    skippedWfCount++
                    return@forEach
                }
                val wf = wfItem.parsed.workflow
                val rewrittenSteps = wf.steps.map { step ->
                    if (step is WorkflowStep.PresetCommand) {
                        val rewrittenId = rekeyedPresetIds[step.feature to step.presetId] ?: step.presetId
                        step.copy(presetId = rewrittenId)
                    } else {
                        step
                    }
                }

                if (
                    wfItem.status == ImportItemStatus.CONFLICT &&
                    wfItem.effectiveResolution == ConflictResolution.UPDATE_EXISTING &&
                    !wfItem.conflictIsMdm &&
                    wfItem.existingConflict != null
                ) {
                    val existingIdx = nextPersonalWorkflows.indexOfFirst { it.id == wfItem.existingConflict.id }
                    if (existingIdx >= 0) {
                        val existing = nextPersonalWorkflows[existingIdx]
                        val updated = existing.copy(
                            name = wf.name,
                            description = wf.description,
                            tags = wf.tags,
                            steps = rewrittenSteps,
                            updatedAt = now,
                        )
                        val validated = PresetValidator.validateWorkflow(updated).getOrElse {
                            return@withLock Result.failure(it)
                        }
                        nextPersonalWorkflows[existingIdx] = validated
                        updatedWfCount++
                        return@forEach
                    }
                }

                val usedIds = usedWorkflowIds()
                val requestedId = wfItem.parsed.explicitId
                val finalId = if (requestedId != null && requestedId !in usedIds) {
                    requestedId
                } else {
                    PresetIdGenerator.generateWorkflow(usedIds)
                }
                val newWf = wf.copy(
                    id = finalId,
                    steps = rewrittenSteps,
                    source = PresetSource.IMPORTED,
                    createdAt = now,
                    updatedAt = now,
                )
                val validated = PresetValidator.validateWorkflow(newWf).getOrElse {
                    return@withLock Result.failure(it)
                }
                nextPersonalWorkflows.add(validated)
                addedWfCount++
            }

            if (
                addedCount > 0 ||
                updatedCount > 0 ||
                addedEnvCount > 0 ||
                updatedEnvCount > 0 ||
                addedWfCount > 0 ||
                updatedWfCount > 0 ||
                preview.mode == PresetImportMode.REPLACE_PERSONAL
            ) {
                store.saveBundle(nextPersonal, nextPersonalEnvs, nextPersonalWorkflows)
                personalPresets = nextPersonal
                personalEnvironments = nextPersonalEnvs
                personalWorkflows = nextPersonalWorkflows
                val pruned = pruneMissingSelections(
                    data = selectionData,
                    personal = personalPresets,
                    managed = managedPresets,
                    personalEnvironments = personalEnvironments,
                    managedEnvironments = managedEnvironments,
                    pruneManaged = true,
                )
                if (pruned != selectionData) {
                    selectionData = pruned
                    selectionStore.write(selectionData)
                }
                lastImportUndo = ImportUndoSnapshot(
                    fileExistedBefore = fileExistedBefore,
                    previousPersonal = previousPersonal,
                    previousPersonalEnvironments = previousPersonalEnvironments,
                    previousPersonalWorkflows = previousPersonalWorkflows,
                    previousSelections = previousSelectionData,
                )
                _canUndoLastImport.value = true
                publishLocked()
            }

            Result.success(
                ImportApplySummary(
                    addedCount = addedCount,
                    updatedCount = updatedCount,
                    skippedCount = skippedCount,
                    addedEnvironmentsCount = addedEnvCount,
                    updatedEnvironmentsCount = updatedEnvCount,
                    skippedEnvironmentsCount = skippedEnvCount,
                    addedWorkflowsCount = addedWfCount,
                    updatedWorkflowsCount = updatedWfCount,
                    skippedWorkflowsCount = skippedWfCount,
                )
            )
        }
    }

    suspend fun undoLastImport(): Result<Unit> {
        initialized.await()
        return mutex.withLock {
            val snapshot = lastImportUndo
                ?: return@withLock Result.failure(IllegalStateException("Nothing to undo"))
            val restoredBundle = if (snapshot.fileExistedBefore && store.hasBackup()) {
                store.restoreBundleFromBackup()
            } else {
                if (
                    snapshot.previousPersonal.isEmpty() &&
                    snapshot.previousPersonalEnvironments.isEmpty() &&
                    snapshot.previousPersonalWorkflows.isEmpty()
                ) {
                    store.clearToEmpty()
                } else {
                    store.saveBundle(
                        snapshot.previousPersonal,
                        snapshot.previousPersonalEnvironments,
                        snapshot.previousPersonalWorkflows,
                    )
                }
                PersonalPresetBundle(
                    presets = snapshot.previousPersonal,
                    environments = snapshot.previousPersonalEnvironments,
                    workflows = snapshot.previousPersonalWorkflows,
                )
            }
            personalPresets = restoredBundle.presets
            personalEnvironments = restoredBundle.environments
            personalWorkflows = restoredBundle.workflows
            selectionData = pruneMissingSelections(
                data = snapshot.previousSelections,
                personal = personalPresets,
                managed = managedPresets,
                personalEnvironments = personalEnvironments,
                managedEnvironments = managedEnvironments,
                pruneManaged = true,
            )
            selectionStore.write(selectionData)
            lastImportUndo = null
            _canUndoLastImport.value = false
            publishLocked()
            Result.success(Unit)
        }
    }

    suspend fun loadSamplePack(): Result<Int> {
        initialized.await()
        return mutex.withLock {
            val now = clockMillis()
            val samples = SamplePresetsProvider.buildSamplePresets(now)
            val nextPersonal = personalPresets.toMutableList()
            var added = 0
            samples.forEach { sample ->
                val alreadyExists = (managedPresets + nextPersonal).any { existing ->
                    existing.feature == sample.feature &&
                        existing.name == sample.name &&
                        existing.configuration.matchesNormalized(sample.configuration)
                }
                if (alreadyExists) return@forEach

                val usedIds = (managedPresets + nextPersonal)
                    .filter { it.feature == sample.feature }
                    .map { it.id }
                    .toSet()
                val finalId = if (sample.id !in usedIds) sample.id else PresetIdGenerator.generate(usedIds)
                val validated = PresetValidator.validate(sample.copy(id = finalId)).getOrElse {
                    return@withLock Result.failure(it)
                }
                nextPersonal.add(validated)
                added++
            }
            if (added > 0) {
                store.saveBundle(nextPersonal, personalEnvironments, personalWorkflows)
                personalPresets = nextPersonal
                clearUndoLocked()
                publishLocked()
            }
            Result.success(added)
        }
    }

    suspend fun loadSampleEnvironment(): Result<SampleEnvironmentLoadResult> {
        initialized.await()
        return mutex.withLock {
            val now = clockMillis()
            val sampleEnvs = SamplePresetsProvider.buildSampleEnvironments(now)
            val samplePresetsByPair = SamplePresetsProvider.buildSamplePresets(now)
                .associateBy { it.feature to it.id }

            val nextPersonal = personalPresets.toMutableList()
            val nextEnvs = personalEnvironments.toMutableList()
            var addedPresets = 0
            var addedEnvs = 0

            sampleEnvs.forEach { sampleEnv ->
                sampleEnv.selections.forEach { (feature, presetId) ->
                    val hasId = (managedPresets + nextPersonal).any {
                        it.feature == feature && it.id == presetId
                    }
                    if (!hasId) {
                        val samplePreset = samplePresetsByPair[feature to presetId] ?: return@forEach
                        val validatedPreset = PresetValidator.validate(samplePreset).getOrElse {
                            return@withLock Result.failure(it)
                        }
                        nextPersonal.add(validatedPreset)
                        addedPresets++
                    }
                }

                val envExists = (managedEnvironments + nextEnvs).any { existing ->
                    existing.id == sampleEnv.id || (
                        existing.name == sampleEnv.name &&
                            existing.description == sampleEnv.description &&
                            existing.selections == sampleEnv.selections
                        )
                }
                if (!envExists) {
                    val usedIds = (managedEnvironments + nextEnvs).map { it.id }.toSet()
                    val finalId = if (sampleEnv.id !in usedIds) {
                        sampleEnv.id
                    } else {
                        PresetIdGenerator.generateEnvironment(usedIds)
                    }
                    val validatedEnv = PresetValidator.validateEnvironment(sampleEnv.copy(id = finalId)).getOrElse {
                        return@withLock Result.failure(it)
                    }
                    nextEnvs.add(validatedEnv)
                    addedEnvs++
                }
            }

            if (addedPresets > 0 || addedEnvs > 0) {
                store.saveBundle(nextPersonal, nextEnvs, personalWorkflows)
                personalPresets = nextPersonal
                personalEnvironments = nextEnvs
                clearUndoLocked()
                publishLocked()
            }
            Result.success(SampleEnvironmentLoadResult(addedPresets = addedPresets, addedEnvironments = addedEnvs))
        }
    }

    suspend fun loadSampleWorkflow(): Result<SampleWorkflowLoadResult> {
        initialized.await()
        return mutex.withLock {
            val now = clockMillis()
            val sampleWorkflows = SamplePresetsProvider.buildSampleWorkflows(now)
            val samplePresetsByPair = SamplePresetsProvider.buildSamplePresets(now)
                .associateBy { it.feature to it.id }

            val nextPersonal = personalPresets.toMutableList()
            val nextWorkflows = personalWorkflows.toMutableList()
            var addedPresets = 0
            var addedWorkflows = 0

            sampleWorkflows.forEach { sampleWf ->
                sampleWf.referencedPresetPairs().forEach { (feature, presetId) ->
                    val hasId = (managedPresets + nextPersonal).any {
                        it.feature == feature && it.id == presetId
                    }
                    if (!hasId) {
                        val samplePreset = samplePresetsByPair[feature to presetId] ?: return@forEach
                        val validatedPreset = PresetValidator.validate(samplePreset).getOrElse {
                            return@withLock Result.failure(it)
                        }
                        nextPersonal.add(validatedPreset)
                        addedPresets++
                    }
                }

                val wfExists = (managedWorkflows + nextWorkflows).any { existing ->
                    existing.id == sampleWf.id || (
                        existing.name == sampleWf.name &&
                            existing.description == sampleWf.description &&
                            existing.tags == sampleWf.tags &&
                            existing.steps == sampleWf.steps
                        )
                }
                if (!wfExists) {
                    val usedIds = (managedWorkflows + nextWorkflows).map { it.id }.toSet()
                    val finalId = if (sampleWf.id !in usedIds) {
                        sampleWf.id
                    } else {
                        PresetIdGenerator.generateWorkflow(usedIds)
                    }
                    val validatedWf = PresetValidator.validateWorkflow(sampleWf.copy(id = finalId)).getOrElse {
                        return@withLock Result.failure(it)
                    }
                    nextWorkflows.add(validatedWf)
                    addedWorkflows++
                }
            }

            if (addedPresets > 0 || addedWorkflows > 0) {
                store.saveBundle(nextPersonal, personalEnvironments, nextWorkflows)
                personalPresets = nextPersonal
                personalWorkflows = nextWorkflows
                clearUndoLocked()
                publishLocked()
            }
            Result.success(SampleWorkflowLoadResult(addedPresets = addedPresets, addedWorkflows = addedWorkflows))
        }
    }

    private fun clearUndoLocked() {
        lastImportUndo = null
        _canUndoLastImport.value = false
    }

    private fun allPresetsLocked(): List<Preset> =
        managedPresets + personalPresets

    private fun allEnvironmentsLocked(): List<PresetEnvironment> =
        managedEnvironments + personalEnvironments

    private fun allWorkflowsLocked(): List<PresetWorkflow> =
        managedWorkflows + personalWorkflows

    private fun publishLocked() {
        _catalog.value = PresetCatalog(
            presets = allPresetsLocked(),
            selections = selectionData.selections,
            pinned = selectionData.pinned,
            recentOrder = selectionData.recentOrder,
            removedMdmNotices = removedMdmNotices,
            environments = allEnvironmentsLocked(),
            activeEnvironment = selectionData.activeEnvironment,
            dirtyFeatures = dirtyFeatures,
            featureReapplyVersions = featureReapplyVersions,
            workflows = allWorkflowsLocked(),
        )
    }

    private fun updateSelectionData(
        current: PresetSelectionData,
        feature: PresetFeature,
        ref: PresetRef,
    ): PresetSelectionData {
        val nextRecent = (listOf(ref) + current.recentOrder.filterNot { it == ref })
        return current.copy(
            selections = current.selections + (feature to ref),
            recentOrder = nextRecent,
        )
    }

    private fun pruneMissingSelections(
        data: PresetSelectionData,
        personal: List<Preset>,
        managed: List<Preset>,
        personalEnvironments: List<PresetEnvironment>,
        managedEnvironments: List<PresetEnvironment>,
        pruneManaged: Boolean,
    ): PresetSelectionData {
        val validRefs = buildSet {
            personal.forEach { add(it.ref) }
            managed.forEach { add(it.ref) }
        }
        fun isKept(feature: PresetFeature?, ref: PresetRef): Boolean {
            if (ref.source == PresetSource.MDM && !pruneManaged) return true
            if (ref !in validRefs) return false
            if (feature == null) return true
            val match = (personal + managed).firstOrNull { it.ref == ref } ?: return false
            return match.feature == feature
        }

        val validEnvRefs = buildSet {
            personalEnvironments.forEach { add(it.ref) }
            managedEnvironments.forEach { add(it.ref) }
        }
        val keptActiveEnv = data.activeEnvironment?.takeIf { envRef ->
            (envRef.source == PresetSource.MDM && !pruneManaged) || envRef in validEnvRefs
        }

        val nextSelections = data.selections.filter { (feat, ref) -> isKept(feat, ref) }
        val nextPinned = data.pinned.filter { ref -> isKept(null, ref) }.toSet()
        val nextRecent = data.recentOrder.filter { ref -> isKept(null, ref) }
        return PresetSelectionData(
            selections = nextSelections,
            pinned = nextPinned,
            recentOrder = nextRecent,
            activeEnvironment = keptActiveEnv,
        )
    }

    companion object {
        @Volatile
        private var instance: PresetRepository? = null

        fun getInstance(context: Context): PresetRepository {
            val appContext = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: PresetRepository(
                    store = PresetStore(appContext),
                    selectionStore = PresetSelectionStore(appContext),
                ).also { instance = it }
            }
        }

        internal fun resetInstance() {
            synchronized(this) {
                instance = null
            }
        }
    }
}
