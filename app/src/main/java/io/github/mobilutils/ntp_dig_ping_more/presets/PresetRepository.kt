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
)

private data class ImportUndoSnapshot(
    val fileExistedBefore: Boolean,
    val previousPersonal: List<Preset>,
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
    private var selectionData: PresetSelectionData = PresetSelectionData()
    private var removedMdmNotices: Map<PresetFeature, String> = emptyMap()
    private var lastImportUndo: ImportUndoSnapshot? = null

    private val _catalog = MutableStateFlow(PresetCatalog())
    val catalog: StateFlow<PresetCatalog> = _catalog.asStateFlow()

    private val _canUndoLastImport = MutableStateFlow(false)
    val canUndoLastImport: StateFlow<Boolean> = _canUndoLastImport.asStateFlow()

    init {
        scope.launch {
            try {
                mutex.withLock {
                    personalPresets = store.load()
                    val loadedSelections = selectionStore.read()
                    selectionData = pruneMissingSelections(
                        data = loadedSelections,
                        personal = personalPresets,
                        managed = managedPresets,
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
            store.save(nextPersonal)
            personalPresets = nextPersonal
            clearUndoLocked()

            if (selectAfterCreate) {
                removedMdmNotices = removedMdmNotices - feature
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
            store.save(nextPersonal)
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
            store.save(nextPersonal)
            personalPresets = nextPersonal
            clearUndoLocked()

            if (selectCopy) {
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
            store.save(nextPersonal)
            personalPresets = nextPersonal
            clearUndoLocked()

            val cleanedSelections = selectionData.selections.filterValues { it != ref }
            val cleanedPinned = selectionData.pinned - ref
            val cleanedRecent = selectionData.recentOrder.filterNot { it == ref }
            selectionData = PresetSelectionData(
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
                selectionData = updateSelectionData(selectionData, feature, target.ref)
            } else {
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
        initialized.await()
        mutex.withLock {
            val validManaged = managed.mapNotNull { candidate ->
                PresetValidator.validate(candidate.copy(source = PresetSource.MDM)).getOrNull()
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
            val pruned = pruneMissingSelections(
                data = selectionData,
                personal = personalPresets,
                managed = managedPresets,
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
            val previousSelectionData = selectionData

            val now = clockMillis()
            val nextPersonal = if (preview.mode == PresetImportMode.REPLACE_PERSONAL) {
                mutableListOf()
            } else {
                personalPresets.toMutableList()
            }

            fun usedIdsFor(feature: PresetFeature): MutableSet<String> = buildSet {
                nextPersonal.filter { it.feature == feature }.forEach { add(it.id) }
                managedPresets.filter { it.feature == feature }.forEach { add(it.id) }
            }.toMutableSet()

            var addedCount = 0
            var updatedCount = 0
            var skippedCount = 0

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

            if (addedCount > 0 || updatedCount > 0 || preview.mode == PresetImportMode.REPLACE_PERSONAL) {
                store.save(nextPersonal)
                personalPresets = nextPersonal
                val pruned = pruneMissingSelections(
                    data = selectionData,
                    personal = personalPresets,
                    managed = managedPresets,
                    pruneManaged = true,
                )
                if (pruned != selectionData) {
                    selectionData = pruned
                    selectionStore.write(selectionData)
                }
                lastImportUndo = ImportUndoSnapshot(
                    fileExistedBefore = fileExistedBefore,
                    previousPersonal = previousPersonal,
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
                )
            )
        }
    }

    suspend fun undoLastImport(): Result<Unit> {
        initialized.await()
        return mutex.withLock {
            val snapshot = lastImportUndo
                ?: return@withLock Result.failure(IllegalStateException("Nothing to undo"))
            val restoredPersonal = if (snapshot.fileExistedBefore && store.hasBackup()) {
                store.restoreFromBackup()
            } else {
                if (snapshot.previousPersonal.isEmpty()) {
                    store.clearToEmpty()
                } else {
                    store.save(snapshot.previousPersonal)
                }
                snapshot.previousPersonal
            }
            personalPresets = restoredPersonal
            selectionData = pruneMissingSelections(
                data = snapshot.previousSelections,
                personal = personalPresets,
                managed = managedPresets,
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
                store.save(nextPersonal)
                personalPresets = nextPersonal
                clearUndoLocked()
                publishLocked()
            }
            Result.success(added)
        }
    }

    private fun clearUndoLocked() {
        lastImportUndo = null
        _canUndoLastImport.value = false
    }

    private fun allPresetsLocked(): List<Preset> =
        managedPresets + personalPresets

    private fun publishLocked() {
        _catalog.value = PresetCatalog(
            presets = allPresetsLocked(),
            selections = selectionData.selections,
            pinned = selectionData.pinned,
            recentOrder = selectionData.recentOrder,
            removedMdmNotices = removedMdmNotices,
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

        val nextSelections = data.selections.filter { (feat, ref) -> isKept(feat, ref) }
        val nextPinned = data.pinned.filter { ref -> isKept(null, ref) }.toSet()
        val nextRecent = data.recentOrder.filter { ref -> isKept(null, ref) }
        return PresetSelectionData(
            selections = nextSelections,
            pinned = nextPinned,
            recentOrder = nextRecent,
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
