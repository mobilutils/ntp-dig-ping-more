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

    private val _catalog = MutableStateFlow(PresetCatalog())
    val catalog: StateFlow<PresetCatalog> = _catalog.asStateFlow()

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
