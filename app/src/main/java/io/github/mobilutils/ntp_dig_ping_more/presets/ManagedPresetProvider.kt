package io.github.mobilutils.ntp_dig_ping_more.presets

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class MdmPresetDiff(
    val added: Int = 0,
    val updated: Int = 0,
    val removed: Int = 0,
    val envAdded: Int = 0,
    val envUpdated: Int = 0,
    val envRemoved: Int = 0,
    val workflowAdded: Int = 0,
    val workflowUpdated: Int = 0,
    val workflowRemoved: Int = 0,
    val timestampMillis: Long = 0L,
)

data class MdmPresetDiagnostics(
    val managedCount: Int = 0,
    val managedEnvironmentCount: Int = 0,
    val managedWorkflowCount: Int = 0,
    val schemaVersion: Int? = null,
    val lastAppliedTimestamp: Long? = null,
    val lastParseError: String? = null,
    val lastDiff: MdmPresetDiff? = null,
)

sealed interface ManagedPresetParseResult {
    data class Success(
        val presets: List<Preset>,
        val environments: List<PresetEnvironment> = emptyList(),
        val workflows: List<PresetWorkflow> = emptyList(),
        val schemaVersion: Int,
        val warnings: List<String> = emptyList(),
    ) : ManagedPresetParseResult

    data class Failure(
        val errorMessage: String,
    ) : ManagedPresetParseResult
}

/**
 * Observes `presets_json` from [ManagedConfigRepository], validates and parses managed
 * preset payloads, atomically replaces the `MDM` collection in [PresetRepository],
 * retains the last valid collection on invalid payloads, and publishes [diagnostics].
 */
class ManagedPresetProvider(
    private val managedConfigRepository: ManagedConfigRepository,
    private val presetRepository: PresetRepository,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var lastValidPresets: List<Preset> = emptyList()
    private var lastValidEnvironments: List<PresetEnvironment> = emptyList()
    private var lastValidWorkflows: List<PresetWorkflow> = emptyList()

    private val _diagnostics = MutableStateFlow(MdmPresetDiagnostics())
    val diagnostics: StateFlow<MdmPresetDiagnostics> = _diagnostics.asStateFlow()

    init {
        presetRepository.beginInitialManagedSync()
        scope.launch {
            var isFirstEmission = true
            try {
                managedConfigRepository.configFlow
                    .map { it.presetsJson }
                    .distinctUntilChanged()
                    .collect { rawJson ->
                        try {
                            applyPresetsJson(rawJson)
                        } finally {
                            if (isFirstEmission) {
                                isFirstEmission = false
                                presetRepository.markInitialManagedSyncComplete()
                            }
                        }
                    }
            } finally {
                presetRepository.markInitialManagedSyncComplete()
            }
        }
    }

    private suspend fun applyPresetsJson(rawJson: String?) {
        if (rawJson.isNullOrBlank()) {
            val removedPresets = lastValidPresets.size
            val removedEnvs = lastValidEnvironments.size
            val removedWorkflows = lastValidWorkflows.size
            lastValidPresets = emptyList()
            lastValidEnvironments = emptyList()
            lastValidWorkflows = emptyList()
            presetRepository.replaceManagedCatalog(emptyList(), emptyList(), emptyList())
            val hadAny = removedPresets > 0 || removedEnvs > 0 || removedWorkflows > 0
            val now = if (hadAny) clockMillis() else _diagnostics.value.lastAppliedTimestamp
            val diff = if (hadAny) {
                MdmPresetDiff(
                    removed = removedPresets,
                    envRemoved = removedEnvs,
                    workflowRemoved = removedWorkflows,
                    timestampMillis = now ?: 0L,
                )
            } else {
                null
            }
            _diagnostics.value = MdmPresetDiagnostics(
                managedCount = 0,
                managedEnvironmentCount = 0,
                managedWorkflowCount = 0,
                schemaVersion = null,
                lastAppliedTimestamp = now,
                lastParseError = null,
                lastDiff = diff,
            )
            if (hadAny) {
                AppLogger.i(
                    LogCategory.MDM,
                    "Cleared $removedPresets managed preset(s), $removedEnvs environment(s), and $removedWorkflows workflow(s) (presets_json empty/removed)",
                )
            }
            return
        }

        when (val parsed = parsePayload(rawJson)) {
            is ManagedPresetParseResult.Failure -> {
                AppLogger.e(LogCategory.MDM, "Failed to parse MDM presets_json: ${parsed.errorMessage}")
                _diagnostics.value = _diagnostics.value.copy(
                    lastParseError = parsed.errorMessage,
                )
            }
            is ManagedPresetParseResult.Success -> {
                parsed.warnings.forEach { warning ->
                    AppLogger.w(LogCategory.MDM, "MDM presets_json warning: $warning")
                }
                val diff = computeDiff(
                    previousPresets = lastValidPresets,
                    nextPresets = parsed.presets,
                    previousEnvironments = lastValidEnvironments,
                    nextEnvironments = parsed.environments,
                    previousWorkflows = lastValidWorkflows,
                    nextWorkflows = parsed.workflows,
                    timestampMillis = clockMillis(),
                )
                lastValidPresets = parsed.presets
                lastValidEnvironments = parsed.environments
                lastValidWorkflows = parsed.workflows
                presetRepository.replaceManagedCatalog(parsed.presets, parsed.environments, parsed.workflows)
                _diagnostics.value = MdmPresetDiagnostics(
                    managedCount = parsed.presets.size,
                    managedEnvironmentCount = parsed.environments.size,
                    managedWorkflowCount = parsed.workflows.size,
                    schemaVersion = parsed.schemaVersion,
                    lastAppliedTimestamp = diff.timestampMillis,
                    lastParseError = null,
                    lastDiff = diff,
                )
                AppLogger.i(
                    LogCategory.MDM,
                    "Applied ${parsed.presets.size} managed preset(s) (+${diff.added}/~${diff.updated}/-${diff.removed}), ${parsed.environments.size} environment(s) (+${diff.envAdded}/~${diff.envUpdated}/-${diff.envRemoved}), and ${parsed.workflows.size} workflow(s) (+${diff.workflowAdded}/~${diff.workflowUpdated}/-${diff.workflowRemoved})",
                )
            }
        }
    }

    fun close() {
        scope.cancel()
        managedConfigRepository.unregister()
    }

    companion object {
        const val SUPPORTED_SCHEMA_VERSION = PresetJsonCodec.SUPPORTED_SCHEMA_VERSION

        @Volatile
        private var instance: ManagedPresetProvider? = null

        fun getInstance(context: Context): ManagedPresetProvider {
            val appContext = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: ManagedPresetProvider(
                    managedConfigRepository = AppContainer.getInstance(appContext).managedConfigRepository,
                    presetRepository = AppContainer.getInstance(appContext).presetRepository,
                ).also { instance = it }
            }
        }

        fun getInstanceOrNull(): ManagedPresetProvider? = instance

        internal fun resetInstance() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }

        internal fun computeDiff(
            previousPresets: List<Preset>,
            nextPresets: List<Preset>,
            timestampMillis: Long,
            previousEnvironments: List<PresetEnvironment> = emptyList(),
            nextEnvironments: List<PresetEnvironment> = emptyList(),
            previousWorkflows: List<PresetWorkflow> = emptyList(),
            nextWorkflows: List<PresetWorkflow> = emptyList(),
        ): MdmPresetDiff {
            val (added, updated, removed) = countMapChanges(
                previous = previousPresets.associateBy { it.feature to it.id },
                next = nextPresets.associateBy { it.feature to it.id },
            )
            val (envAdded, envUpdated, envRemoved) = countMapChanges(
                previous = previousEnvironments.associateBy { it.id },
                next = nextEnvironments.associateBy { it.id },
            )
            val (wfAdded, wfUpdated, wfRemoved) = countMapChanges(
                previous = previousWorkflows.associateBy { it.id },
                next = nextWorkflows.associateBy { it.id },
            )
            return MdmPresetDiff(
                added = added,
                updated = updated,
                removed = removed,
                envAdded = envAdded,
                envUpdated = envUpdated,
                envRemoved = envRemoved,
                workflowAdded = wfAdded,
                workflowUpdated = wfUpdated,
                workflowRemoved = wfRemoved,
                timestampMillis = timestampMillis,
            )
        }

        private fun <K, V> countMapChanges(
            previous: Map<K, V>,
            next: Map<K, V>,
        ): Triple<Int, Int, Int> {
            var added = 0
            var updated = 0
            var removed = 0
            next.forEach { (key, value) ->
                val old = previous[key]
                if (old == null) {
                    added++
                } else if (old != value) {
                    updated++
                }
            }
            previous.keys.forEach { key ->
                if (key !in next) {
                    removed++
                }
            }
            return Triple(added, updated, removed)
        }

        fun parsePayload(rawJson: String): ManagedPresetParseResult =
            PresetJsonCodec.parseMdmPayload(rawJson)
    }
}
