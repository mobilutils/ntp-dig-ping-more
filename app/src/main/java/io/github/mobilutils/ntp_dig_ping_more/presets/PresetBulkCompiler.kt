package io.github.mobilutils.ntp_dig_ping_more.presets

import io.github.mobilutils.ntp_dig_ping_more.BulkConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class CompiledBulkLaunch(
    val config: BulkConfig,
    val sourceLabel: String,
    val autoRun: Boolean = true,
)

/**
 * In-memory handoff channel from Presets/Picker screens to [io.github.mobilutils.ntp_dig_ping_more.BulkActionsViewModel].
 */
object PendingBulkLaunchStore {
    private val lock = Any()
    private val _pending = MutableStateFlow<CompiledBulkLaunch?>(null)
    val pending: StateFlow<CompiledBulkLaunch?> = _pending.asStateFlow()

    fun post(launch: CompiledBulkLaunch) {
        synchronized(lock) {
            _pending.value = launch
        }
    }

    fun consume(): CompiledBulkLaunch? = synchronized(lock) {
        val current = _pending.value
        _pending.value = null
        current
    }

    fun clear() {
        synchronized(lock) {
            _pending.value = null
        }
    }
}

/**
 * Compiles multi-preset selections, environments, and ordered [PresetWorkflow] definitions into
 * standard [BulkConfig] objects so the existing Bulk Actions execution and reporting engine is reused.
 */
object PresetBulkCompiler {

    fun compileMultiPresetRun(
        presets: List<Preset>,
        catalog: PresetCatalog,
        extraArgs: String? = null,
    ): BulkConfig {
        require(presets.isNotEmpty()) { "At least one preset is required to compile a Bulk run" }
        val cleanArgs = extraArgs?.trim()?.ifEmpty { null }
        val commands = linkedMapOf<String, String>()
        val usedKeys = mutableSetOf<String>()

        presets.forEachIndexed { index, preset ->
            val key = uniqueStepKey(index = index + 1, rawLabel = preset.name, usedKeys = usedKeys)
            val resolved = catalog.resolvePresetById(preset.feature, preset.id)
            val command = if (resolved != null && resolved.ref == preset.ref) {
                buildPresetRefCommand(preset.feature, preset.id, cleanArgs)
            } else {
                // Directly expand when the user explicitly selected a personal preset shadowed by an MDM ID.
                BulkPresetExpander.expandPreset(preset, cleanArgs)
                    .getOrElse { buildPresetRefCommand(preset.feature, preset.id, cleanArgs) }
            }
            commands[key] = command
        }

        return BulkConfig(
            outputFile = null,
            commands = commands,
        )
    }

    fun compileEnvironmentRun(
        environment: PresetEnvironment,
        catalog: PresetCatalog,
    ): BulkConfig {
        require(environment.selections.isNotEmpty()) { "Environment must assign at least one preset" }
        val commands = linkedMapOf<String, String>()
        val usedKeys = mutableSetOf<String>()
        var stepNum = 0

        PresetFeature.entries.forEach { feature ->
            val presetId = environment.selections[feature] ?: return@forEach
            stepNum++
            val resolvedName = catalog.resolvePresetById(feature, presetId)?.name
            val label = resolvedName ?: "${feature.canonicalKey}_$presetId"
            val key = uniqueStepKey(index = stepNum, rawLabel = label, usedKeys = usedKeys)
            commands[key] = buildPresetRefCommand(feature, presetId, extraArgs = null)
        }

        return BulkConfig(
            outputFile = null,
            commands = commands,
        )
    }

    fun compileWorkflowRun(
        workflow: PresetWorkflow,
        catalog: PresetCatalog,
    ): BulkConfig {
        require(workflow.steps.isNotEmpty()) { "Workflow must contain at least one step" }
        val commands = linkedMapOf<String, String>()
        val usedKeys = mutableSetOf<String>()

        workflow.steps.forEachIndexed { index, step ->
            val stepNum = index + 1
            when (step) {
                is WorkflowStep.PresetCommand -> {
                    val fallbackLabel = catalog.resolvePresetById(step.feature, step.presetId)?.name ?: step.presetId
                    val rawLabel = step.label?.takeIf { it.isNotBlank() } ?: fallbackLabel
                    val key = uniqueStepKey(index = stepNum, rawLabel = rawLabel, usedKeys = usedKeys)
                    commands[key] = buildPresetRefCommand(step.feature, step.presetId, step.extraArgs)
                }
                is WorkflowStep.Sleep -> {
                    val rawLabel = step.label?.takeIf { it.isNotBlank() } ?: "sleep_${step.seconds}s"
                    val key = uniqueStepKey(index = stepNum, rawLabel = rawLabel, usedKeys = usedKeys)
                    commands[key] = "sleep ${step.seconds}"
                }
                is WorkflowStep.Comment -> {
                    val rawLabel = step.label?.takeIf { it.isNotBlank() } ?: "note"
                    val key = uniqueStepKey(index = stepNum, rawLabel = rawLabel, usedKeys = usedKeys)
                    commands[key] = formatCommentCommand(step.text)
                }
            }
        }

        return BulkConfig(
            outputFile = null,
            commands = commands,
        )
    }

    fun toBulkJson(config: BulkConfig): String {
        val runObj = JSONObject()
        config.commands.forEach { (key, cmd) ->
            runObj.put(key, cmd)
        }
        return JSONObject().apply {
            config.timeoutMs?.let { put("timeout", (it / 1000L).coerceAtLeast(1L)) }
            if (config.outputAsCsv) put("output-as-csv", true)
            config.dnsServer?.takeIf { it.isNotBlank() }?.let { put("dns-server", it) }
            put("run", runObj)
        }.toString(2)
    }

    private fun buildPresetRefCommand(
        feature: PresetFeature,
        presetId: String,
        extraArgs: String?,
    ): String {
        val cleanArgs = extraArgs?.trim()?.ifEmpty { null }
        return if (cleanArgs == null) {
            "${feature.canonicalKey} --preset $presetId"
        } else {
            "${feature.canonicalKey} --preset $presetId $cleanArgs"
        }
    }

    private fun formatCommentCommand(rawText: String): String {
        val trimmed = rawText.trim()
        val quoted = when {
            trimmed.startsWith("\"") -> "'$trimmed'"
            trimmed.startsWith("'") -> "\"$trimmed\""
            else -> "\"$trimmed\""
        }
        return "comment $quoted"
    }

    private fun uniqueStepKey(
        index: Int,
        rawLabel: String,
        usedKeys: MutableSet<String>,
    ): String {
        val prefix = index.toString().padStart(2, '0')
        val slug = rawLabel.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9._-]+"), "_")
            .trim('_')
            .take(40)
            .ifEmpty { "step" }
        val base = "${prefix}_$slug"
        if (usedKeys.add(base)) return base
        var suffix = 2
        while (true) {
            val candidate = "${base}_$suffix"
            if (usedKeys.add(candidate)) return candidate
            suffix++
        }
    }
}
