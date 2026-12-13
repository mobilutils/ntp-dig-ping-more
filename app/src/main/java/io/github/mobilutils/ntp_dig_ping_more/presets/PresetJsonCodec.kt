package io.github.mobilutils.ntp_dig_ping_more.presets

import io.github.mobilutils.ntp_dig_ping_more.CurlRepository
import io.github.mobilutils.ntp_dig_ping_more.CurlResolveRule
import io.github.mobilutils.ntp_dig_ping_more.DigRecordType
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.PortSpecParseResult
import io.github.mobilutils.ntp_dig_ping_more.PortSpecParser
import io.github.mobilutils.ntp_dig_ping_more.ResolveTargetParseResult
import io.github.mobilutils.ntp_dig_ping_more.SensitiveHeaderHelper
import org.json.JSONArray
import org.json.JSONObject

enum class PresetImportMode {
    MERGE,
    REPLACE_PERSONAL,
}

enum class ConflictResolution {
    KEEP_BOTH,
    UPDATE_EXISTING,
}

enum class ImportItemStatus {
    NEW,
    IDENTICAL_SKIPPED,
    CONFLICT,
}

data class ParsedImportItem(
    val explicitId: String?,
    val preset: Preset,
    val indexInFeature: Int,
)

data class ParsedImportEnvironment(
    val explicitId: String?,
    val environment: PresetEnvironment,
    val index: Int,
)

data class ParsedImportWorkflow(
    val explicitId: String?,
    val workflow: PresetWorkflow,
    val index: Int,
)

sealed interface PresetImportParseResult {
    data class Success(
        val items: List<ParsedImportItem>,
        val environments: List<ParsedImportEnvironment> = emptyList(),
        val workflows: List<ParsedImportWorkflow> = emptyList(),
        val schemaVersion: Int,
        val warnings: List<String>,
    ) : PresetImportParseResult

    data class Failure(
        val errorMessage: String,
    ) : PresetImportParseResult
}

data class PresetImportPreviewItem(
    val key: String,
    val parsed: ParsedImportItem,
    val status: ImportItemStatus,
    val existingConflict: Preset? = null,
    val resolution: ConflictResolution = ConflictResolution.KEEP_BOTH,
    val hasInsecureTls: Boolean = false,
    val maskedHeaders: List<String> = emptyList(),
) {
    val conflictIsMdm: Boolean
        get() = existingConflict?.source == PresetSource.MDM

    val effectiveResolution: ConflictResolution
        get() = if (conflictIsMdm) ConflictResolution.KEEP_BOTH else resolution
}

data class PresetImportEnvironmentPreviewItem(
    val key: String,
    val parsed: ParsedImportEnvironment,
    val status: ImportItemStatus,
    val existingConflict: PresetEnvironment? = null,
    val resolution: ConflictResolution = ConflictResolution.KEEP_BOTH,
    val missingReferences: Map<PresetFeature, String> = emptyMap(),
) {
    val conflictIsMdm: Boolean
        get() = existingConflict?.source == PresetSource.MDM

    val effectiveResolution: ConflictResolution
        get() = if (conflictIsMdm) ConflictResolution.KEEP_BOTH else resolution
}

data class PresetImportWorkflowPreviewItem(
    val key: String,
    val parsed: ParsedImportWorkflow,
    val status: ImportItemStatus,
    val existingConflict: PresetWorkflow? = null,
    val resolution: ConflictResolution = ConflictResolution.KEEP_BOTH,
    val missingReferences: List<MissingWorkflowRef> = emptyList(),
) {
    val conflictIsMdm: Boolean
        get() = existingConflict?.source == PresetSource.MDM

    val effectiveResolution: ConflictResolution
        get() = if (conflictIsMdm) ConflictResolution.KEEP_BOTH else resolution
}

data class PresetImportPreview(
    val schemaVersion: Int,
    val mode: PresetImportMode,
    val globalConflictResolution: ConflictResolution,
    val items: List<PresetImportPreviewItem>,
    val environments: List<PresetImportEnvironmentPreviewItem> = emptyList(),
    val workflows: List<PresetImportWorkflowPreviewItem> = emptyList(),
    val warnings: List<String>,
) {
    val perFeatureCounts: Map<PresetFeature, Int> =
        items.groupingBy { it.parsed.preset.feature }.eachCount()

    val newCount: Int
        get() = items.count { it.status == ImportItemStatus.NEW }

    val skippedCount: Int
        get() = items.count { it.status == ImportItemStatus.IDENTICAL_SKIPPED }

    val conflictCount: Int
        get() = items.count { it.status == ImportItemStatus.CONFLICT }

    val personalConflictCount: Int
        get() = items.count { it.status == ImportItemStatus.CONFLICT && !it.conflictIsMdm }

    val environmentCount: Int
        get() = environments.size

    val newEnvironmentCount: Int
        get() = environments.count { it.status == ImportItemStatus.NEW }

    val skippedEnvironmentCount: Int
        get() = environments.count { it.status == ImportItemStatus.IDENTICAL_SKIPPED }

    val conflictEnvironmentCount: Int
        get() = environments.count { it.status == ImportItemStatus.CONFLICT }

    val personalEnvironmentConflictCount: Int
        get() = environments.count { it.status == ImportItemStatus.CONFLICT && !it.conflictIsMdm }

    val workflowCount: Int
        get() = workflows.size

    val newWorkflowCount: Int
        get() = workflows.count { it.status == ImportItemStatus.NEW }

    val skippedWorkflowCount: Int
        get() = workflows.count { it.status == ImportItemStatus.IDENTICAL_SKIPPED }

    val conflictWorkflowCount: Int
        get() = workflows.count { it.status == ImportItemStatus.CONFLICT }

    val personalWorkflowConflictCount: Int
        get() = workflows.count { it.status == ImportItemStatus.CONFLICT && !it.conflictIsMdm }

    val actionableCount: Int
        get() = items.count { it.status != ImportItemStatus.IDENTICAL_SKIPPED } +
            environments.count { it.status != ImportItemStatus.IDENTICAL_SKIPPED } +
            workflows.count { it.status != ImportItemStatus.IDENTICAL_SKIPPED }
}

data class ExportPayloadResult(
    val json: String,
    val exportedCount: Int,
    val excludedMdmCount: Int,
    val curlWithHeadersCount: Int,
    val exportedEnvironmentCount: Int = 0,
    val exportedWorkflowCount: Int = 0,
)

/**
 * Shared JSON parser, preview builder, and exporter for both user import/export
 * (`schemaVersion: 1`) and enterprise MDM `presets_json` payloads.
 */
object PresetJsonCodec {
    const val SUPPORTED_SCHEMA_VERSION = 1
    const val MAX_IMPORT_BYTES = 1_048_576
    const val SCHEMA_URI = "https://mobilutils.github.io/ntp-dig-ping-more/presets.schema.json"
    private const val PREVIEW_HEADER_MASK = "••••••"

    fun parseMdmPayload(rawJson: String): ManagedPresetParseResult {
        val internal = parseDocument(
            rawJson = rawJson,
            requireIds = true,
            enforceMaxBytes = false,
            assignedSource = PresetSource.MDM,
            rootLabel = "presets_json",
        )
        return when (internal) {
            is PresetImportParseResult.Failure -> ManagedPresetParseResult.Failure(internal.errorMessage)
            is PresetImportParseResult.Success -> ManagedPresetParseResult.Success(
                presets = internal.items.map { it.preset },
                environments = internal.environments.map { it.environment },
                workflows = internal.workflows.map { it.workflow },
                schemaVersion = internal.schemaVersion,
                warnings = internal.warnings,
            )
        }
    }

    fun parseImportPayload(rawJson: String): PresetImportParseResult =
        parseDocument(
            rawJson = rawJson,
            requireIds = false,
            enforceMaxBytes = true,
            assignedSource = PresetSource.IMPORTED,
            rootLabel = "JSON",
        )

    private fun parseDocument(
        rawJson: String,
        requireIds: Boolean,
        enforceMaxBytes: Boolean,
        assignedSource: PresetSource,
        rootLabel: String,
    ): PresetImportParseResult {
        if (enforceMaxBytes) {
            val bytes = rawJson.toByteArray(Charsets.UTF_8).size
            if (bytes > MAX_IMPORT_BYTES) {
                return PresetImportParseResult.Failure(
                    "Import exceeds 1 MB limit ($bytes bytes > $MAX_IMPORT_BYTES bytes)"
                )
            }
        }
        val trimmedJson = rawJson.trim()
        if (trimmedJson.isEmpty()) {
            return PresetImportParseResult.Failure("JSON input is empty")
        }

        val root = try {
            JSONObject(trimmedJson)
        } catch (e: Exception) {
            val message = if (rootLabel == "JSON") {
                "Invalid JSON (${e.message})"
            } else {
                "$rootLabel: invalid JSON (${e.message})"
            }
            return PresetImportParseResult.Failure(message)
        }

        if (!root.has("schemaVersion") || root.isNull("schemaVersion")) {
            return PresetImportParseResult.Failure("schemaVersion: required integer")
        }
        val rawVersion = root.opt("schemaVersion")
        val schemaVersion = (rawVersion as? Number)?.toInt()?.takeIf { rawVersion !is Double && rawVersion !is Float }
            ?: return PresetImportParseResult.Failure("schemaVersion: must be an integer")
        if (schemaVersion !in 1..SUPPORTED_SCHEMA_VERSION) {
            return PresetImportParseResult.Failure(
                "schemaVersion: unsupported version $schemaVersion (update the app)"
            )
        }

        val warnings = mutableListOf<String>()
        val knownTopKeys = setOf("\$schema", "schemaVersion", "presets", "environments", "workflows")
        val topKeys = root.keys()
        while (topKeys.hasNext()) {
            val key = topKeys.next()
            if (key !in knownTopKeys) {
                warnings.add("Unknown top-level field '$key'")
            }
        }

        val parsedItems = mutableListOf<ParsedImportItem>()
        val seenIdsByFeature = mutableMapOf<PresetFeature, MutableSet<String>>()
        val hasPresets = root.has("presets")
        val hasEnvironments = root.has("environments") && !root.isNull("environments")
        val hasWorkflows = root.has("workflows") && !root.isNull("workflows")
        if (!hasPresets && !hasEnvironments && !hasWorkflows) {
            return PresetImportParseResult.Failure("presets: required object")
        }
        val presetsObj = if (hasPresets) {
            if (root.isNull("presets")) {
                return PresetImportParseResult.Failure("presets: required object")
            }
            root.optJSONObject("presets")
                ?: return PresetImportParseResult.Failure("presets: expected object")
        } else {
            null
        }
        val featureKeys = presetsObj?.keys() ?: emptyList<String>().iterator()
        while (featureKeys.hasNext()) {
            val featureKey = featureKeys.next()
            val feature = PresetFeature.fromKey(featureKey)
            if (feature == null) {
                warnings.add("presets.$featureKey: unrecognized feature key")
                continue
            }
            val arr = presetsObj?.optJSONArray(featureKey)
                ?: return PresetImportParseResult.Failure("presets.$featureKey: expected array")
            val seenIds = seenIdsByFeature.getOrPut(feature) { mutableSetOf() }

            for (i in 0 until arr.length()) {
                val pathPrefix = "presets.$featureKey[$i]"
                val item = arr.optJSONObject(i)
                    ?: return PresetImportParseResult.Failure("$pathPrefix: expected object")

                val hasIdKey = item.has("id") && !item.isNull("id")
                val explicitId: String? = if (hasIdKey) {
                    val rawId = item.opt("id") as? String
                        ?: return PresetImportParseResult.Failure("$pathPrefix.id: expected string")
                    val cleanId = rawId.trim()
                    if (cleanId.isEmpty() || !PresetValidator.isValidId(cleanId)) {
                        return PresetImportParseResult.Failure("$pathPrefix.id: invalid id '$cleanId'")
                    }
                    if (!seenIds.add(cleanId)) {
                        return PresetImportParseResult.Failure(
                            "$pathPrefix.id: duplicate id '$cleanId' for ${feature.canonicalKey}"
                        )
                    }
                    cleanId
                } else {
                    if (requireIds) {
                        return PresetImportParseResult.Failure("$pathPrefix.id: missing required id")
                    }
                    null
                }

                val name = if (item.has("name") && !item.isNull("name")) {
                    val n = item.opt("name") as? String
                        ?: return PresetImportParseResult.Failure("$pathPrefix.name: expected string")
                    n.trim()
                } else ""
                if (name.isEmpty() || name.length > PresetValidator.MAX_NAME_LENGTH) {
                    return PresetImportParseResult.Failure(
                        "$pathPrefix.name: must be 1..${PresetValidator.MAX_NAME_LENGTH} characters"
                    )
                }

                val description = if (item.has("description") && !item.isNull("description")) {
                    val d = item.opt("description") as? String
                        ?: return PresetImportParseResult.Failure("$pathPrefix.description: expected string")
                    val trimmed = d.trim()
                    if (trimmed.length > PresetValidator.MAX_DESCRIPTION_LENGTH) {
                        return PresetImportParseResult.Failure(
                            "$pathPrefix.description: exceeds ${PresetValidator.MAX_DESCRIPTION_LENGTH} characters"
                        )
                    }
                    trimmed.ifEmpty { null }
                } else null

                val tags = if (item.has("tags") && !item.isNull("tags")) {
                    val tagsArr = item.optJSONArray("tags")
                        ?: return PresetImportParseResult.Failure("$pathPrefix.tags: expected array")
                    if (tagsArr.length() > PresetValidator.MAX_TAGS) {
                        return PresetImportParseResult.Failure(
                            "$pathPrefix.tags: exceeds max ${PresetValidator.MAX_TAGS} tags"
                        )
                    }
                    buildList {
                        for (tIdx in 0 until tagsArr.length()) {
                            val t = (tagsArr.opt(tIdx) as? String)?.trim()
                                ?: return PresetImportParseResult.Failure("$pathPrefix.tags[$tIdx]: expected string")
                            if (t.length > PresetValidator.MAX_TAG_LENGTH) {
                                return PresetImportParseResult.Failure(
                                    "$pathPrefix.tags[$tIdx]: exceeds ${PresetValidator.MAX_TAG_LENGTH} characters"
                                )
                            }
                            if (t.isNotEmpty() && t !in this) add(t)
                        }
                    }
                } else emptyList()

                val exportable = if (item.has("exportable") && !item.isNull("exportable")) {
                    val b = item.opt("exportable") as? Boolean
                        ?: return PresetImportParseResult.Failure("$pathPrefix.exportable: expected boolean")
                    if (assignedSource == PresetSource.MDM) b else true
                } else true

                val ipv6 = if (item.has("ipv6") && !item.isNull("ipv6")) {
                    val b = item.opt("ipv6") as? Boolean
                        ?: return PresetImportParseResult.Failure("$pathPrefix.ipv6: expected boolean")
                    if (feature.supportsIpv6Override) {
                        b
                    } else {
                        warnings.add("$pathPrefix.ipv6: ignored because ${feature.canonicalKey} does not support ipv6 override")
                        null
                    }
                } else null

                val configResult = parseFeatureConfiguration(feature, item, pathPrefix, warnings)
                val configuration = configResult.getOrElse { err ->
                    return PresetImportParseResult.Failure(err.message ?: "$pathPrefix: invalid configuration")
                }

                // Temporary synthetic ID used purely for PresetValidator when JSON omits `id`;
                // repository replaces it cleanly with PresetIdGenerator at apply time.
                val candidate = Preset(
                    id = explicitId ?: "tmp-$i",
                    name = name,
                    feature = feature,
                    source = assignedSource,
                    configuration = configuration,
                    ipv6 = ipv6,
                    description = description,
                    tags = tags,
                    exportable = exportable,
                )
                val validated = PresetValidator.validate(candidate).getOrElse { err ->
                    return PresetImportParseResult.Failure("$pathPrefix: ${err.message}")
                }
                parsedItems.add(
                    ParsedImportItem(
                        explicitId = explicitId,
                        preset = validated,
                        indexInFeature = i,
                    )
                )
            }
        }

        val parsedEnvironments = parseEnvironmentsSection(
            root = root,
            requireIds = requireIds,
            assignedSource = assignedSource,
            warnings = warnings,
        ).getOrElse { err ->
            return PresetImportParseResult.Failure(err.message ?: "environments: invalid payload")
        }

        val parsedWorkflows = parseWorkflowsSection(
            root = root,
            requireIds = requireIds,
            assignedSource = assignedSource,
            warnings = warnings,
        ).getOrElse { err ->
            return PresetImportParseResult.Failure(err.message ?: "workflows: invalid payload")
        }

        return PresetImportParseResult.Success(
            items = parsedItems,
            environments = parsedEnvironments,
            workflows = parsedWorkflows,
            schemaVersion = schemaVersion,
            warnings = warnings,
        )
    }

    private fun parseEnvironmentsSection(
        root: JSONObject,
        requireIds: Boolean,
        assignedSource: PresetSource,
        warnings: MutableList<String>,
    ): Result<List<ParsedImportEnvironment>> {
        if (!root.has("environments") || root.isNull("environments")) {
            return Result.success(emptyList())
        }
        val envArr = root.optJSONArray("environments")
            ?: return Result.failure(IllegalArgumentException("environments: expected array"))
        val knownEnvKeys = setOf("id", "name", "description", "selections", "source", "origin", "createdAt", "updatedAt")
        val seenIds = mutableSetOf<String>()
        val result = mutableListOf<ParsedImportEnvironment>()

        for (i in 0 until envArr.length()) {
            val pathPrefix = "environments[$i]"
            val obj = envArr.optJSONObject(i)
                ?: return Result.failure(IllegalArgumentException("$pathPrefix: expected object"))

            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key !in knownEnvKeys) {
                    warnings.add("$pathPrefix: unknown field '$key'")
                }
            }

            val explicitId: String? = if (obj.has("id") && !obj.isNull("id")) {
                val rawId = obj.opt("id") as? String
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.id: expected string"))
                val cleanId = rawId.trim()
                if (cleanId.isEmpty() || !PresetValidator.isValidId(cleanId)) {
                    return Result.failure(IllegalArgumentException("$pathPrefix.id: invalid id '$cleanId'"))
                }
                if (!seenIds.add(cleanId)) {
                    return Result.failure(IllegalArgumentException("$pathPrefix.id: duplicate id '$cleanId'"))
                }
                cleanId
            } else {
                if (requireIds) {
                    return Result.failure(IllegalArgumentException("$pathPrefix.id: missing required id"))
                }
                null
            }

            val name = if (obj.has("name") && !obj.isNull("name")) {
                val n = obj.opt("name") as? String
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.name: expected string"))
                n.trim()
            } else ""
            if (name.isEmpty() || name.length > PresetValidator.MAX_NAME_LENGTH) {
                return Result.failure(
                    IllegalArgumentException("$pathPrefix.name: must be 1..${PresetValidator.MAX_NAME_LENGTH} characters")
                )
            }

            val description = if (obj.has("description") && !obj.isNull("description")) {
                val d = obj.opt("description") as? String
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.description: expected string"))
                val trimmed = d.trim()
                if (trimmed.length > PresetValidator.MAX_DESCRIPTION_LENGTH) {
                    return Result.failure(
                        IllegalArgumentException("$pathPrefix.description: exceeds ${PresetValidator.MAX_DESCRIPTION_LENGTH} characters")
                    )
                }
                trimmed.ifEmpty { null }
            } else null

            if (!obj.has("selections") || obj.isNull("selections")) {
                return Result.failure(IllegalArgumentException("$pathPrefix.selections: required object"))
            }
            val selectionsObj = obj.optJSONObject("selections")
                ?: return Result.failure(IllegalArgumentException("$pathPrefix.selections: expected object"))
            val selections = linkedMapOf<PresetFeature, String>()
            val selKeys = selectionsObj.keys()
            while (selKeys.hasNext()) {
                val featureKey = selKeys.next()
                val feature = PresetFeature.fromKey(featureKey)
                if (feature == null) {
                    warnings.add("$pathPrefix.selections.$featureKey: unrecognized feature key")
                    continue
                }
                val rawPresetId = selectionsObj.opt(featureKey) as? String
                    ?: return Result.failure(
                        IllegalArgumentException("$pathPrefix.selections.$featureKey: expected preset id string")
                    )
                val cleanPresetId = rawPresetId.trim()
                if (cleanPresetId.isEmpty() || !PresetValidator.isValidId(cleanPresetId)) {
                    return Result.failure(
                        IllegalArgumentException("$pathPrefix.selections.$featureKey: invalid preset id '$cleanPresetId'")
                    )
                }
                if (feature in selections) {
                    return Result.failure(
                        IllegalArgumentException(
                            "$pathPrefix.selections.$featureKey: duplicate selection for ${feature.canonicalKey}"
                        )
                    )
                }
                selections[feature] = cleanPresetId
            }
            if (selections.isEmpty()) {
                return Result.failure(
                    IllegalArgumentException("$pathPrefix.selections: must assign at least one tool preset")
                )
            }

            val candidate = PresetEnvironment(
                id = explicitId ?: "tmp-env-$i",
                name = name,
                description = description,
                selections = selections.toMap(),
                source = assignedSource,
            )
            val validated = PresetValidator.validateEnvironment(candidate).getOrElse { err ->
                return Result.failure(IllegalArgumentException("$pathPrefix: ${err.message}"))
            }
            result.add(
                ParsedImportEnvironment(
                    explicitId = explicitId,
                    environment = validated,
                    index = i,
                )
            )
        }
        return Result.success(result)
    }

    private fun parseWorkflowsSection(
        root: JSONObject,
        requireIds: Boolean,
        assignedSource: PresetSource,
        warnings: MutableList<String>,
    ): Result<List<ParsedImportWorkflow>> {
        if (!root.has("workflows") || root.isNull("workflows")) {
            return Result.success(emptyList())
        }
        val wfArr = root.optJSONArray("workflows")
            ?: return Result.failure(IllegalArgumentException("workflows: expected array"))
        val knownWfKeys = setOf("id", "name", "description", "tags", "steps", "source", "origin", "createdAt", "updatedAt")
        val seenIds = mutableSetOf<String>()
        val result = mutableListOf<ParsedImportWorkflow>()

        for (i in 0 until wfArr.length()) {
            val pathPrefix = "workflows[$i]"
            val obj = wfArr.optJSONObject(i)
                ?: return Result.failure(IllegalArgumentException("$pathPrefix: expected object"))

            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key !in knownWfKeys) {
                    warnings.add("$pathPrefix: unknown field '$key'")
                }
            }

            val explicitId: String? = if (obj.has("id") && !obj.isNull("id")) {
                val rawId = obj.opt("id") as? String
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.id: expected string"))
                val cleanId = rawId.trim()
                if (cleanId.isEmpty() || !PresetValidator.isValidId(cleanId)) {
                    return Result.failure(IllegalArgumentException("$pathPrefix.id: invalid id '$cleanId'"))
                }
                if (!seenIds.add(cleanId)) {
                    return Result.failure(IllegalArgumentException("$pathPrefix.id: duplicate id '$cleanId'"))
                }
                cleanId
            } else {
                if (requireIds) {
                    return Result.failure(IllegalArgumentException("$pathPrefix.id: missing required id"))
                }
                null
            }

            val name = if (obj.has("name") && !obj.isNull("name")) {
                val n = obj.opt("name") as? String
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.name: expected string"))
                n.trim()
            } else ""
            if (name.isEmpty() || name.length > PresetValidator.MAX_NAME_LENGTH) {
                return Result.failure(
                    IllegalArgumentException("$pathPrefix.name: must be 1..${PresetValidator.MAX_NAME_LENGTH} characters")
                )
            }

            val description = if (obj.has("description") && !obj.isNull("description")) {
                val d = obj.opt("description") as? String
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.description: expected string"))
                val trimmed = d.trim()
                if (trimmed.length > PresetValidator.MAX_DESCRIPTION_LENGTH) {
                    return Result.failure(
                        IllegalArgumentException("$pathPrefix.description: exceeds ${PresetValidator.MAX_DESCRIPTION_LENGTH} characters")
                    )
                }
                trimmed.ifEmpty { null }
            } else null

            val tags = if (obj.has("tags") && !obj.isNull("tags")) {
                val tagsArr = obj.optJSONArray("tags")
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.tags: expected array"))
                if (tagsArr.length() > PresetValidator.MAX_TAGS) {
                    return Result.failure(
                        IllegalArgumentException("$pathPrefix.tags: exceeds max ${PresetValidator.MAX_TAGS} tags")
                    )
                }
                buildList {
                    for (tIdx in 0 until tagsArr.length()) {
                        val t = (tagsArr.opt(tIdx) as? String)?.trim()
                            ?: return Result.failure(IllegalArgumentException("$pathPrefix.tags[$tIdx]: expected string"))
                        if (t.length > PresetValidator.MAX_TAG_LENGTH) {
                            return Result.failure(
                                IllegalArgumentException("$pathPrefix.tags[$tIdx]: exceeds ${PresetValidator.MAX_TAG_LENGTH} characters")
                            )
                        }
                        if (t.isNotEmpty() && t !in this) add(t)
                    }
                }
            } else emptyList()

            if (!obj.has("steps") || obj.isNull("steps")) {
                return Result.failure(IllegalArgumentException("$pathPrefix.steps: required array"))
            }
            val stepsArr = obj.optJSONArray("steps")
                ?: return Result.failure(IllegalArgumentException("$pathPrefix.steps: expected array"))
            if (stepsArr.length() == 0 || stepsArr.length() > PresetValidator.MAX_WORKFLOW_STEPS) {
                return Result.failure(
                    IllegalArgumentException("$pathPrefix.steps: must contain 1..${PresetValidator.MAX_WORKFLOW_STEPS} steps")
                )
            }

            val steps = mutableListOf<WorkflowStep>()
            for (sIdx in 0 until stepsArr.length()) {
                val stepPath = "$pathPrefix.steps[$sIdx]"
                val stepObj = stepsArr.optJSONObject(sIdx)
                    ?: return Result.failure(IllegalArgumentException("$stepPath: expected object"))
                val step = parseWorkflowStepJson(stepObj, stepPath, warnings).getOrElse {
                    return Result.failure(it)
                }
                steps.add(step)
            }

            val candidate = PresetWorkflow(
                id = explicitId ?: "tmp-wf-$i",
                name = name,
                description = description,
                tags = tags,
                steps = steps.toList(),
                source = assignedSource,
            )
            val validated = PresetValidator.validateWorkflow(candidate).getOrElse { err ->
                return Result.failure(IllegalArgumentException("$pathPrefix: ${err.message}"))
            }
            result.add(
                ParsedImportWorkflow(
                    explicitId = explicitId,
                    workflow = validated,
                    index = i,
                )
            )
        }
        return Result.success(result)
    }

    private fun parseWorkflowStepJson(
        obj: JSONObject,
        pathPrefix: String,
        warnings: MutableList<String>,
    ): Result<WorkflowStep> {
        val label = if (obj.has("label") && !obj.isNull("label")) {
            val l = obj.opt("label") as? String
                ?: return Result.failure(IllegalArgumentException("$pathPrefix.label: expected string"))
            l.trim().ifEmpty { null }
        } else null

        val explicitType = if (obj.has("type") && !obj.isNull("type")) {
            val raw = obj.opt("type") as? String
                ?: return Result.failure(IllegalArgumentException("$pathPrefix.type: expected string"))
            raw.trim().lowercase()
        } else ""

        val effectiveType = when {
            explicitType.isNotEmpty() -> explicitType
            obj.has("feature") || obj.has("presetId") -> "preset"
            obj.has("seconds") -> "sleep"
            obj.has("text") -> "comment"
            else -> return Result.failure(IllegalArgumentException("$pathPrefix.type: required step type"))
        }

        val knownKeys: Set<String>
        val step: WorkflowStep = when (effectiveType) {
            "preset" -> {
                knownKeys = setOf("type", "feature", "presetId", "label", "args")
                val featureKey = (obj.opt("feature") as? String)?.trim()
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.feature: required string"))
                val feature = PresetFeature.fromKey(featureKey)
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.feature: unsupported feature '$featureKey'"))
                val rawPresetId = (obj.opt("presetId") as? String)?.trim()
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.presetId: required string"))
                if (rawPresetId.isEmpty() || !PresetValidator.isValidId(rawPresetId)) {
                    return Result.failure(IllegalArgumentException("$pathPrefix.presetId: invalid preset id '$rawPresetId'"))
                }
                val extraArgs = if (obj.has("args") && !obj.isNull("args")) {
                    val rawArgs = obj.opt("args") as? String
                        ?: return Result.failure(IllegalArgumentException("$pathPrefix.args: expected string"))
                    rawArgs.trim().ifEmpty { null }
                } else null
                WorkflowStep.PresetCommand(
                    feature = feature,
                    presetId = rawPresetId,
                    label = label,
                    extraArgs = extraArgs,
                )
            }
            "sleep" -> {
                knownKeys = setOf("type", "seconds", "label")
                if (!obj.has("seconds") || obj.isNull("seconds")) {
                    return Result.failure(IllegalArgumentException("$pathPrefix.seconds: required integer"))
                }
                val rawSec = obj.opt("seconds")
                val seconds = (rawSec as? Number)?.toInt()?.takeIf { rawSec !is Double && rawSec !is Float }
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.seconds: must be an integer"))
                WorkflowStep.Sleep(seconds = seconds, label = label)
            }
            "comment" -> {
                knownKeys = setOf("type", "text", "label")
                val text = (obj.opt("text") as? String)?.trim()
                    ?: return Result.failure(IllegalArgumentException("$pathPrefix.text: required string"))
                WorkflowStep.Comment(text = text, label = label)
            }
            else -> return Result.failure(IllegalArgumentException("$pathPrefix.type: unsupported step type '$effectiveType'"))
        }

        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k !in knownKeys) {
                warnings.add("$pathPrefix.$k: unrecognized step field")
            }
        }
        return Result.success(step)
    }

    fun buildImportPreview(
        parsed: PresetImportParseResult.Success,
        existingCatalog: PresetCatalog,
        mode: PresetImportMode,
        globalConflictResolution: ConflictResolution = ConflictResolution.KEEP_BOTH,
    ): PresetImportPreview {
        val mdmByFeatureAndId = existingCatalog.presets
            .filter { it.source == PresetSource.MDM }
            .associateBy { it.feature to it.id }
        val personalByFeatureAndId = existingCatalog.presets
            .filter { it.source != PresetSource.MDM }
            .associateBy { it.feature to it.id }

        val seenIdLessPresets = mutableListOf<Preset>()
        val previewItems = parsed.items.mapIndexed { idx, item ->
            val p = item.preset
            val incomingHeaders = (p.configuration as? CurlPresetConfig)?.headers.orEmpty()
            val maskedHeaders = incomingHeaders.map { (hName, hVal) ->
                if (SensitiveHeaderHelper.isSensitiveHeaderName(hName) && hVal.isNotBlank()) {
                    "$hName: $PREVIEW_HEADER_MASK"
                } else {
                    "$hName: $hVal"
                }
            }
            val hasInsecureTls = (p.configuration as? CurlPresetConfig)?.hasInsecureFlag == true

            val mdmMatch = item.explicitId?.let { mdmByFeatureAndId[p.feature to it] }
            val personalMatch = if (mode == PresetImportMode.MERGE) {
                item.explicitId?.let { personalByFeatureAndId[p.feature to it] }
            } else {
                null
            }

            val idLessMatch = if (item.explicitId == null) {
                val pool = if (mode == PresetImportMode.MERGE) {
                    existingCatalog.presets + seenIdLessPresets
                } else {
                    existingCatalog.presets.filter { it.source == PresetSource.MDM } + seenIdLessPresets
                }
                pool.firstOrNull { existing -> matchesContentForDedup(existing, p) }
                    .also { match ->
                        if (match == null) {
                            seenIdLessPresets.add(p)
                        }
                    }
            } else {
                null
            }

            val status: ImportItemStatus
            val existingConflict: Preset?
            when {
                idLessMatch != null -> {
                    status = ImportItemStatus.IDENTICAL_SKIPPED
                    existingConflict = null
                }
                mdmMatch != null -> {
                    if (matchesContentForDedup(mdmMatch, p)) {
                        status = ImportItemStatus.IDENTICAL_SKIPPED
                        existingConflict = null
                    } else {
                        status = ImportItemStatus.CONFLICT
                        existingConflict = mdmMatch
                    }
                }
                personalMatch != null -> {
                    if (matchesContentForDedup(personalMatch, p)) {
                        status = ImportItemStatus.IDENTICAL_SKIPPED
                        existingConflict = null
                    } else {
                        status = ImportItemStatus.CONFLICT
                        existingConflict = personalMatch
                    }
                }
                else -> {
                    status = ImportItemStatus.NEW
                    existingConflict = null
                }
            }

            PresetImportPreviewItem(
                key = "${p.feature.canonicalKey}_${item.indexInFeature}_$idx",
                parsed = item,
                status = status,
                existingConflict = existingConflict,
                resolution = if (existingConflict?.source == PresetSource.MDM) {
                    ConflictResolution.KEEP_BOTH
                } else {
                    globalConflictResolution
                },
                hasInsecureTls = hasInsecureTls,
                maskedHeaders = maskedHeaders,
            )
        }

        val mdmEnvsById = existingCatalog.environments
            .filter { it.source == PresetSource.MDM }
            .associateBy { it.id }
        val personalEnvsById = existingCatalog.environments
            .filter { it.source != PresetSource.MDM }
            .associateBy { it.id }

        val availablePresetsByFeatureAndId = buildSet {
            val basePool = if (mode == PresetImportMode.MERGE) {
                existingCatalog.presets
            } else {
                existingCatalog.presets.filter { it.source == PresetSource.MDM }
            }
            basePool.forEach { add(it.feature to it.id) }
            parsed.items.forEach { parsedItem ->
                parsedItem.explicitId?.let { id ->
                    add(parsedItem.preset.feature to id)
                }
            }
        }

        val seenIdLessEnvironments = mutableListOf<PresetEnvironment>()
        val previewEnvironments = parsed.environments.mapIndexed { idx, envItem ->
            val env = envItem.environment
            val mdmMatch = envItem.explicitId?.let { mdmEnvsById[it] }
            val personalMatch = if (mode == PresetImportMode.MERGE) {
                envItem.explicitId?.let { personalEnvsById[it] }
            } else {
                null
            }
            val idLessMatch = if (envItem.explicitId == null) {
                val pool = if (mode == PresetImportMode.MERGE) {
                    existingCatalog.environments + seenIdLessEnvironments
                } else {
                    existingCatalog.environments.filter { it.source == PresetSource.MDM } + seenIdLessEnvironments
                }
                pool.firstOrNull { existing -> matchesEnvContentForDedup(existing, env) }
                    .also { match ->
                        if (match == null) {
                            seenIdLessEnvironments.add(env)
                        }
                    }
            } else {
                null
            }

            val status: ImportItemStatus
            val existingConflict: PresetEnvironment?
            when {
                idLessMatch != null -> {
                    status = ImportItemStatus.IDENTICAL_SKIPPED
                    existingConflict = null
                }
                mdmMatch != null -> {
                    if (matchesEnvContentForDedup(mdmMatch, env)) {
                        status = ImportItemStatus.IDENTICAL_SKIPPED
                        existingConflict = null
                    } else {
                        status = ImportItemStatus.CONFLICT
                        existingConflict = mdmMatch
                    }
                }
                personalMatch != null -> {
                    if (matchesEnvContentForDedup(personalMatch, env)) {
                        status = ImportItemStatus.IDENTICAL_SKIPPED
                        existingConflict = null
                    } else {
                        status = ImportItemStatus.CONFLICT
                        existingConflict = personalMatch
                    }
                }
                else -> {
                    status = ImportItemStatus.NEW
                    existingConflict = null
                }
            }

            val missingRefs = env.selections.filter { (feature, presetId) ->
                (feature to presetId) !in availablePresetsByFeatureAndId
            }

            PresetImportEnvironmentPreviewItem(
                key = "env_${envItem.index}_$idx",
                parsed = envItem,
                status = status,
                existingConflict = existingConflict,
                resolution = if (existingConflict?.source == PresetSource.MDM) {
                    ConflictResolution.KEEP_BOTH
                } else {
                    globalConflictResolution
                },
                missingReferences = missingRefs,
            )
        }

        val mdmWorkflowsById = existingCatalog.workflows
            .filter { it.source == PresetSource.MDM }
            .associateBy { it.id }
        val personalWorkflowsById = existingCatalog.workflows
            .filter { it.source != PresetSource.MDM }
            .associateBy { it.id }

        val seenIdLessWorkflows = mutableListOf<PresetWorkflow>()
        val previewWorkflows = parsed.workflows.mapIndexed { idx, wfItem ->
            val wf = wfItem.workflow
            val mdmMatch = wfItem.explicitId?.let { mdmWorkflowsById[it] }
            val personalMatch = if (mode == PresetImportMode.MERGE) {
                wfItem.explicitId?.let { personalWorkflowsById[it] }
            } else {
                null
            }
            val idLessMatch = if (wfItem.explicitId == null) {
                val pool = if (mode == PresetImportMode.MERGE) {
                    existingCatalog.workflows + seenIdLessWorkflows
                } else {
                    existingCatalog.workflows.filter { it.source == PresetSource.MDM } + seenIdLessWorkflows
                }
                pool.firstOrNull { existing -> matchesWorkflowContentForDedup(existing, wf) }
                    .also { match ->
                        if (match == null) {
                            seenIdLessWorkflows.add(wf)
                        }
                    }
            } else {
                null
            }

            val status: ImportItemStatus
            val existingConflict: PresetWorkflow?
            when {
                idLessMatch != null -> {
                    status = ImportItemStatus.IDENTICAL_SKIPPED
                    existingConflict = null
                }
                mdmMatch != null -> {
                    if (matchesWorkflowContentForDedup(mdmMatch, wf)) {
                        status = ImportItemStatus.IDENTICAL_SKIPPED
                        existingConflict = null
                    } else {
                        status = ImportItemStatus.CONFLICT
                        existingConflict = mdmMatch
                    }
                }
                personalMatch != null -> {
                    if (matchesWorkflowContentForDedup(personalMatch, wf)) {
                        status = ImportItemStatus.IDENTICAL_SKIPPED
                        existingConflict = null
                    } else {
                        status = ImportItemStatus.CONFLICT
                        existingConflict = personalMatch
                    }
                }
                else -> {
                    status = ImportItemStatus.NEW
                    existingConflict = null
                }
            }

            val missingRefs = wf.steps.mapIndexedNotNull { stepIdx, step ->
                if (step is WorkflowStep.PresetCommand &&
                    (step.feature to step.presetId) !in availablePresetsByFeatureAndId
                ) {
                    MissingWorkflowRef(stepIndex = stepIdx, feature = step.feature, presetId = step.presetId)
                } else {
                    null
                }
            }

            PresetImportWorkflowPreviewItem(
                key = "wf_${wfItem.index}_$idx",
                parsed = wfItem,
                status = status,
                existingConflict = existingConflict,
                resolution = if (existingConflict?.source == PresetSource.MDM) {
                    ConflictResolution.KEEP_BOTH
                } else {
                    globalConflictResolution
                },
                missingReferences = missingRefs,
            )
        }

        return PresetImportPreview(
            schemaVersion = parsed.schemaVersion,
            mode = mode,
            globalConflictResolution = globalConflictResolution,
            items = previewItems,
            environments = previewEnvironments,
            workflows = previewWorkflows,
            warnings = parsed.warnings,
        )
    }

    fun applyGlobalConflictResolution(
        preview: PresetImportPreview,
        resolution: ConflictResolution,
    ): PresetImportPreview {
        return preview.copy(
            globalConflictResolution = resolution,
            items = preview.items.map { item ->
                if (item.status == ImportItemStatus.CONFLICT && !item.conflictIsMdm) {
                    item.copy(resolution = resolution)
                } else {
                    item
                }
            },
            environments = preview.environments.map { envItem ->
                if (envItem.status == ImportItemStatus.CONFLICT && !envItem.conflictIsMdm) {
                    envItem.copy(resolution = resolution)
                } else {
                    envItem
                }
            },
            workflows = preview.workflows.map { wfItem ->
                if (wfItem.status == ImportItemStatus.CONFLICT && !wfItem.conflictIsMdm) {
                    wfItem.copy(resolution = resolution)
                } else {
                    wfItem
                }
            },
        )
    }

    fun overrideItemConflictResolution(
        preview: PresetImportPreview,
        itemKey: String,
        resolution: ConflictResolution,
    ): PresetImportPreview {
        return preview.copy(
            items = preview.items.map { item ->
                if (item.key == itemKey && item.status == ImportItemStatus.CONFLICT && !item.conflictIsMdm) {
                    item.copy(resolution = resolution)
                } else {
                    item
                }
            },
        )
    }

    fun overrideEnvironmentConflictResolution(
        preview: PresetImportPreview,
        envKey: String,
        resolution: ConflictResolution,
    ): PresetImportPreview {
        return preview.copy(
            environments = preview.environments.map { envItem ->
                if (envItem.key == envKey && envItem.status == ImportItemStatus.CONFLICT && !envItem.conflictIsMdm) {
                    envItem.copy(resolution = resolution)
                } else {
                    envItem
                }
            },
        )
    }

    fun overrideWorkflowConflictResolution(
        preview: PresetImportPreview,
        workflowKey: String,
        resolution: ConflictResolution,
    ): PresetImportPreview {
        return preview.copy(
            workflows = preview.workflows.map { wfItem ->
                if (wfItem.key == workflowKey && wfItem.status == ImportItemStatus.CONFLICT && !wfItem.conflictIsMdm) {
                    wfItem.copy(resolution = resolution)
                } else {
                    wfItem
                }
            },
        )
    }

    fun exportToJson(
        allPresets: List<Preset>,
        includeManaged: Boolean,
        allEnvironments: List<PresetEnvironment> = emptyList(),
        selectedEnvironments: List<PresetEnvironment>? = null,
        includeReferencedPresets: Boolean = true,
        allWorkflows: List<PresetWorkflow> = emptyList(),
        selectedWorkflows: List<PresetWorkflow>? = null,
    ): ExportPayloadResult {
        val exportedEnvironments = when {
            selectedEnvironments != null ->
                if (includeManaged) selectedEnvironments else selectedEnvironments.filter { it.source != PresetSource.MDM }
            selectedWorkflows != null -> emptyList()
            else ->
                if (includeManaged) allEnvironments else allEnvironments.filter { it.source != PresetSource.MDM }
        }
        val exportedWorkflows = when {
            selectedWorkflows != null ->
                if (includeManaged) selectedWorkflows else selectedWorkflows.filter { it.source != PresetSource.MDM }
            selectedEnvironments != null -> emptyList()
            else ->
                if (includeManaged) allWorkflows else allWorkflows.filter { it.source != PresetSource.MDM }
        }

        val presetCandidates: List<Preset> = if (selectedEnvironments != null || selectedWorkflows != null) {
            if (!includeReferencedPresets) {
                emptyList()
            } else {
                val referencedPairs = buildSet {
                    exportedEnvironments.forEach { env ->
                        env.selections.entries.forEach { add(it.key to it.value) }
                    }
                    exportedWorkflows.forEach { wf ->
                        addAll(wf.referencedPresetPairs())
                    }
                }
                referencedPairs.mapNotNull { (feature, presetId) ->
                    allPresets
                        .filter { it.feature == feature && it.id == presetId }
                        .let { matches ->
                            matches.firstOrNull { it.source == PresetSource.MDM }
                                ?: matches.firstOrNull { it.source == PresetSource.LOCAL }
                                ?: matches.firstOrNull { it.source == PresetSource.IMPORTED }
                        }
                }
            }
        } else if (includeManaged) {
            allPresets
        } else {
            allPresets.filter { it.source != PresetSource.MDM }
        }

        val excludedMdmCount = presetCandidates.count { it.source == PresetSource.MDM && !it.exportable }
        val exportable = presetCandidates.filterNot { it.source == PresetSource.MDM && !it.exportable }

        val curlWithHeadersCount = exportable.count { preset ->
            (preset.configuration as? CurlPresetConfig)?.headers?.isNotEmpty() == true
        }

        val presetsObj = JSONObject()
        PresetFeature.entries.forEach { feature ->
            val list = exportable.filter { it.feature == feature }
            if (list.isNotEmpty()) {
                val arr = JSONArray()
                list.forEach { preset ->
                    arr.put(serializeSharedPreset(preset))
                }
                presetsObj.put(feature.canonicalKey, arr)
            }
        }

        val root = JSONObject().apply {
            put("\$schema", SCHEMA_URI)
            put("schemaVersion", SUPPORTED_SCHEMA_VERSION)
            put("presets", presetsObj)
            if (exportedEnvironments.isNotEmpty()) {
                val envArr = JSONArray()
                exportedEnvironments.forEach { env ->
                    envArr.put(serializeSharedEnvironment(env))
                }
                put("environments", envArr)
            }
            if (exportedWorkflows.isNotEmpty()) {
                val wfArr = JSONArray()
                exportedWorkflows.forEach { wf ->
                    wfArr.put(serializeSharedWorkflow(wf))
                }
                put("workflows", wfArr)
            }
        }

        return ExportPayloadResult(
            json = root.toString(2),
            exportedCount = exportable.size,
            excludedMdmCount = excludedMdmCount,
            curlWithHeadersCount = curlWithHeadersCount,
            exportedEnvironmentCount = exportedEnvironments.size,
            exportedWorkflowCount = exportedWorkflows.size,
        )
    }

    private fun serializeSharedWorkflow(workflow: PresetWorkflow): JSONObject = JSONObject().apply {
        put("id", workflow.id)
        put("name", workflow.name)
        if (!workflow.description.isNullOrBlank()) put("description", workflow.description)
        if (workflow.tags.isNotEmpty()) put("tags", JSONArray(workflow.tags))
        val stepsArr = JSONArray()
        workflow.steps.forEach { step ->
            stepsArr.put(
                JSONObject().apply {
                    if (!step.label.isNullOrBlank()) put("label", step.label)
                    when (step) {
                        is WorkflowStep.PresetCommand -> {
                            put("type", "preset")
                            put("feature", step.feature.canonicalKey)
                            put("presetId", step.presetId)
                            if (!step.extraArgs.isNullOrBlank()) put("args", step.extraArgs)
                        }
                        is WorkflowStep.Sleep -> {
                            put("type", "sleep")
                            put("seconds", step.seconds)
                        }
                        is WorkflowStep.Comment -> {
                            put("type", "comment")
                            put("text", step.text)
                        }
                    }
                }
            )
        }
        put("steps", stepsArr)
    }

    private fun matchesWorkflowContentForDedup(existing: PresetWorkflow, incoming: PresetWorkflow): Boolean =
        existing.name == incoming.name &&
            existing.description == incoming.description &&
            existing.tags == incoming.tags &&
            existing.steps == incoming.steps

    private fun serializeSharedEnvironment(env: PresetEnvironment): JSONObject = JSONObject().apply {
        put("id", env.id)
        put("name", env.name)
        if (!env.description.isNullOrBlank()) put("description", env.description)
        val selectionsObj = JSONObject()
        PresetFeature.entries.forEach { feature ->
            env.selections[feature]?.let { presetId ->
                selectionsObj.put(feature.canonicalKey, presetId)
            }
        }
        put("selections", selectionsObj)
    }

    private fun matchesEnvContentForDedup(existing: PresetEnvironment, incoming: PresetEnvironment): Boolean =
        existing.name == incoming.name &&
            existing.description == incoming.description &&
            existing.selections == incoming.selections

    private fun serializeSharedPreset(preset: Preset): JSONObject = JSONObject().apply {
        put("id", preset.id)
        put("name", preset.name)
        // Intentionally omits `source` / `origin` and `exportable`: shared files are portable and user-owned on import.
        if (preset.ipv6 != null) put("ipv6", preset.ipv6)
        if (!preset.description.isNullOrBlank()) put("description", preset.description)
        if (preset.tags.isNotEmpty()) put("tags", JSONArray(preset.tags))

        when (val cfg = preset.configuration) {
            is NtpPresetConfig -> {
                put("server", cfg.server)
                put("port", cfg.port)
            }
            is DigPresetConfig -> {
                if (cfg.server.isNotBlank()) put("server", cfg.server)
                put("fqdn", cfg.fqdn)
                val canonicalTypes = DigRecordType.canonicalOrder(cfg.recordTypes)
                if (canonicalTypes != DigRecordType.DEFAULT_SELECTION) {
                    put("recordTypes", JSONArray().apply { canonicalTypes.forEach { put(it.name) } })
                }
            }
            is PingPresetConfig -> {
                put("host", cfg.host)
            }
            is PortScanPresetConfig -> {
                put("host", cfg.host)
                put("ports", cfg.ports)
                put("protocol", cfg.protocol.name)
            }
            is HttpsCertPresetConfig -> {
                put("host", cfg.host)
                put("port", cfg.port)
            }
            is TraceroutePresetConfig -> {
                put("target", cfg.target)
                cfg.normalizedMaxHops()?.let { put("maxHops", it) }
            }
            is CurlPresetConfig -> {
                put("target", cfg.target)
                put("https", cfg.https)
                if (cfg.options.isNotEmpty()) {
                    put("options", JSONArray(cfg.options.map { it.name }))
                }
                if (cfg.resolveTargetMode) put("resolveTargetMode", true)
                if (cfg.resolveRules.isNotEmpty()) {
                    put("resolve", JSONArray(cfg.resolveRules))
                }
                if (cfg.headers.isNotEmpty()) {
                    val headersArr = JSONArray()
                    cfg.headers.forEach { (name, value) ->
                        headersArr.put(JSONObject().put("name", name).put("value", value))
                    }
                    put("headers", headersArr)
                }
                if (!cfg.userAgent.isNullOrBlank()) put("userAgent", cfg.userAgent)
            }
        }
    }

    private fun matchesContentForDedup(existing: Preset, incoming: Preset): Boolean =
        existing.feature == incoming.feature &&
            existing.name == incoming.name &&
            existing.ipv6 == incoming.ipv6 &&
            existing.description == incoming.description &&
            existing.tags == incoming.tags &&
            existing.configuration.matchesNormalized(incoming.configuration)

    private fun parseFeatureConfiguration(
        feature: PresetFeature,
        item: JSONObject,
        pathPrefix: String,
        warnings: MutableList<String>,
    ): Result<PresetConfiguration> {
        val commonKeys = setOf("id", "name", "description", "tags", "exportable", "ipv6", "source", "origin", "createdAt", "updatedAt")
        val specificKnownKeys: Set<String>
        val config: PresetConfiguration = when (feature) {
            PresetFeature.NTP -> {
                specificKnownKeys = setOf("server", "port")
                val server = parseHostField(item, "server", "$pathPrefix.server", required = true)
                    .getOrElse { return Result.failure(it) }
                val port = parsePortField(item, "port", "$pathPrefix.port", defaultPort = 123)
                    .getOrElse { return Result.failure(it) }
                NtpPresetConfig(server = server, port = port)
            }
            PresetFeature.DIG -> {
                specificKnownKeys = setOf("server", "fqdn", "recordTypes")
                val server = parseHostField(item, "server", "$pathPrefix.server", required = false)
                    .getOrElse { return Result.failure(it) }
                val fqdn = parseHostField(item, "fqdn", "$pathPrefix.fqdn", required = true)
                    .getOrElse { return Result.failure(it) }
                val recordTypes = if (item.has("recordTypes") && !item.isNull("recordTypes")) {
                    val typesArr = item.optJSONArray("recordTypes")
                        ?: return Result.failure(IllegalArgumentException("$pathPrefix.recordTypes: expected array"))
                    if (typesArr.length() == 0) {
                        return Result.failure(IllegalArgumentException("$pathPrefix.recordTypes: must contain at least one record type"))
                    }
                    val parsedTypes = buildList {
                        for (tIdx in 0 until typesArr.length()) {
                            val rawType = (typesArr.opt(tIdx) as? String)?.trim()
                                ?: return Result.failure(IllegalArgumentException("$pathPrefix.recordTypes[$tIdx]: expected string"))
                            val mapped = DigRecordType.parseOrNull(rawType)
                                ?: return Result.failure(
                                    IllegalArgumentException("$pathPrefix.recordTypes[$tIdx]: unsupported DIG record type '$rawType'")
                                )
                            add(mapped)
                        }
                    }
                    DigRecordType.canonicalOrder(parsedTypes)
                } else {
                    DigRecordType.DEFAULT_SELECTION
                }
                DigPresetConfig(server = server, fqdn = fqdn, recordTypes = recordTypes)
            }
            PresetFeature.PING -> {
                specificKnownKeys = setOf("host")
                val host = parseHostField(item, "host", "$pathPrefix.host", required = true)
                    .getOrElse { return Result.failure(it) }
                PingPresetConfig(host = host)
            }
            PresetFeature.PORT_SCANNER -> {
                specificKnownKeys = setOf("host", "ports", "protocol")
                val host = parseHostField(item, "host", "$pathPrefix.host", required = true)
                    .getOrElse { return Result.failure(it) }
                val portsRaw = if (item.has("ports") && !item.isNull("ports")) {
                    (item.opt("ports") as? String)?.trim()
                        ?: return Result.failure(IllegalArgumentException("$pathPrefix.ports: expected string"))
                } else "1-1024"
                val parsedPorts = PortSpecParser.parse(portsRaw)
                if (parsedPorts !is PortSpecParseResult.Valid) {
                    return Result.failure(IllegalArgumentException("$pathPrefix.ports: invalid port spec '$portsRaw'"))
                }
                val protocol = if (item.has("protocol") && !item.isNull("protocol")) {
                    val rawProto = (item.opt("protocol") as? String)?.trim()?.uppercase()
                        ?: return Result.failure(IllegalArgumentException("$pathPrefix.protocol: expected string"))
                    runCatching { PortScannerProtocol.valueOf(rawProto) }.getOrElse {
                        return Result.failure(IllegalArgumentException("$pathPrefix.protocol: unsupported protocol '$rawProto'"))
                    }
                } else PortScannerProtocol.TCP
                PortScanPresetConfig(host = host, ports = parsedPorts.canonicalSpec, protocol = protocol)
            }
            PresetFeature.HTTPS_CERT -> {
                specificKnownKeys = setOf("host", "port")
                val host = parseHostField(item, "host", "$pathPrefix.host", required = true)
                    .getOrElse { return Result.failure(it) }
                val port = parsePortField(item, "port", "$pathPrefix.port", defaultPort = 443)
                    .getOrElse { return Result.failure(it) }
                HttpsCertPresetConfig(host = host, port = port)
            }
            PresetFeature.TRACEROUTE -> {
                specificKnownKeys = setOf("target", "host", "maxHops")
                val keyName = if (item.has("target")) "target" else "host"
                val target = parseHostField(item, keyName, "$pathPrefix.$keyName", required = true)
                    .getOrElse { return Result.failure(it) }
                val maxHops = parseOptionalMaxHopsField(item, "maxHops", "$pathPrefix.maxHops")
                    .getOrElse { return Result.failure(it) }
                TraceroutePresetConfig(target = target, maxHops = maxHops)
            }
            PresetFeature.CURL -> {
                specificKnownKeys = setOf(
                    "target",
                    "https",
                    "options",
                    "resolveTargetMode",
                    "resolve",
                    "headers",
                    "userAgent",
                )
                val rawTarget = (item.opt("target") as? String)?.trim().orEmpty()
                if (rawTarget.isEmpty() || rawTarget.any { it.isWhitespace() }) {
                    return Result.failure(IllegalArgumentException("$pathPrefix.target: invalid Curl target"))
                }
                val hasExplicitHttps = item.has("https") && !item.isNull("https")
                var https = if (hasExplicitHttps) {
                    item.opt("https") as? Boolean
                        ?: return Result.failure(IllegalArgumentException("$pathPrefix.https: expected boolean"))
                } else true
                val options = if (item.has("options") && !item.isNull("options")) {
                    val optArr = item.optJSONArray("options")
                        ?: return Result.failure(IllegalArgumentException("$pathPrefix.options: expected array"))
                    buildSet {
                        for (oIdx in 0 until optArr.length()) {
                            val rawOpt = (optArr.opt(oIdx) as? String)?.trim()?.uppercase()
                                ?: return Result.failure(IllegalArgumentException("$pathPrefix.options[$oIdx]: expected string"))
                            val mapped = runCatching { CurlOption.valueOf(rawOpt) }.getOrNull()
                            if (mapped != null) {
                                add(mapped)
                            } else {
                                warnings.add("$pathPrefix.options[$oIdx]: unknown Curl option '$rawOpt'")
                            }
                        }
                    }
                } else emptySet()
                val resolveTargetMode = if (item.has("resolveTargetMode") && !item.isNull("resolveTargetMode")) {
                    item.opt("resolveTargetMode") as? Boolean
                        ?: return Result.failure(IllegalArgumentException("$pathPrefix.resolveTargetMode: expected boolean"))
                } else false
                val target = if (resolveTargetMode) {
                    when (val parsedResolve = CurlRepository.parseResolveTarget(rawTarget)) {
                        is ResolveTargetParseResult.Error -> {
                            return Result.failure(
                                IllegalArgumentException(
                                    "$pathPrefix.target: invalid Curl --resolve target (expected host[:/path]:port:ip[,ip2]): $rawTarget"
                                )
                            )
                        }
                        is ResolveTargetParseResult.Success -> {
                            if (!hasExplicitHttps && parsedResolve.httpsFromScheme != null) {
                                https = parsedResolve.httpsFromScheme
                            }
                            rawTarget.replaceFirst(Regex("^(?i)https?://"), "")
                        }
                    }
                } else {
                    rawTarget
                }
                val resolveRules = if (item.has("resolve") && !item.isNull("resolve")) {
                    val rulesArr = item.optJSONArray("resolve")
                        ?: return Result.failure(IllegalArgumentException("$pathPrefix.resolve: expected array"))
                    buildList {
                        for (rIdx in 0 until rulesArr.length()) {
                            val rawSpec = (rulesArr.opt(rIdx) as? String)?.trim()
                                ?: return Result.failure(IllegalArgumentException("$pathPrefix.resolve[$rIdx]: expected string"))
                            val parsed = runCatching { CurlResolveRule.parse(rawSpec) }.getOrNull()
                                ?: return Result.failure(IllegalArgumentException("$pathPrefix.resolve[$rIdx]: invalid --resolve rule '$rawSpec'"))
                            add(parsed.toCliSpec())
                        }
                    }
                } else emptyList()
                val headers = if (item.has("headers") && !item.isNull("headers")) {
                    parseCurlHeaders(item.opt("headers"), "$pathPrefix.headers")
                        .getOrElse { return Result.failure(it) }
                } else emptyList()
                val userAgent = if (item.has("userAgent") && !item.isNull("userAgent")) {
                    (item.opt("userAgent") as? String)?.trim()?.ifEmpty { null }
                        ?: return Result.failure(IllegalArgumentException("$pathPrefix.userAgent: expected string"))
                } else null

                CurlPresetConfig(
                    target = target,
                    https = https,
                    options = options,
                    resolveTargetMode = resolveTargetMode,
                    resolveRules = resolveRules,
                    headers = headers,
                    userAgent = userAgent,
                )
            }
        }

        val keys = item.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k !in commonKeys && k !in specificKnownKeys) {
                warnings.add("$pathPrefix.$k: unrecognized preset field")
            }
        }
        return Result.success(config)
    }

    private fun parseHostField(
        obj: JSONObject,
        key: String,
        path: String,
        required: Boolean,
    ): Result<String> {
        if (!obj.has(key) || obj.isNull(key)) {
            return if (required) {
                Result.failure(IllegalArgumentException("$path: required host"))
            } else {
                Result.success("")
            }
        }
        val value = (obj.opt(key) as? String)?.trim()
            ?: return Result.failure(IllegalArgumentException("$path: expected string"))
        if (value.isEmpty()) {
            return if (required) {
                Result.failure(IllegalArgumentException("$path: must not be blank"))
            } else {
                Result.success("")
            }
        }
        if (value.contains("://") || value.any { it.isWhitespace() }) {
            return Result.failure(IllegalArgumentException("$path: invalid host '$value'"))
        }
        return Result.success(value)
    }

    private fun parsePortField(
        obj: JSONObject,
        key: String,
        path: String,
        defaultPort: Int,
    ): Result<Int> {
        if (!obj.has(key) || obj.isNull(key)) return Result.success(defaultPort)
        val raw = obj.opt(key)
        val port = when (raw) {
            is Number -> if (raw is Double || raw is Float) null else raw.toInt()
            is String -> raw.trim().toIntOrNull()
            else -> null
        }
        if (port == null || port !in 1..65535) {
            return Result.failure(IllegalArgumentException("$path: invalid port '$raw' (must be 1..65535)"))
        }
        return Result.success(port)
    }

    private fun parseOptionalMaxHopsField(
        obj: JSONObject,
        key: String,
        path: String,
    ): Result<Int?> {
        if (!obj.has(key) || obj.isNull(key)) return Result.success(null)
        val raw = obj.opt(key)
        val hops = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
            is Short -> raw.toInt()
            is Byte -> raw.toInt()
            is java.math.BigInteger -> raw.takeIf {
                it >= java.math.BigInteger.valueOf(Int.MIN_VALUE.toLong()) &&
                    it <= java.math.BigInteger.valueOf(Int.MAX_VALUE.toLong())
            }?.toInt()
            is java.math.BigDecimal -> runCatching { raw.intValueExact() }.getOrNull()
            is String -> raw.trim().toIntOrNull()
            else -> null
        }
        if (hops == null || hops !in TraceroutePresetConfig.MIN_MAX_HOPS..TraceroutePresetConfig.MAX_MAX_HOPS) {
            return Result.failure(
                IllegalArgumentException(
                    "$path: invalid maxHops '$raw' (must be ${TraceroutePresetConfig.MIN_MAX_HOPS}..${TraceroutePresetConfig.MAX_MAX_HOPS})"
                )
            )
        }
        return Result.success(hops.takeIf { it != TraceroutePresetConfig.DEFAULT_MAX_HOPS })
    }

    private fun parseCurlHeaders(raw: Any?, path: String): Result<List<Pair<String, String>>> {
        return when (raw) {
            is JSONObject -> {
                val out = mutableListOf<Pair<String, String>>()
                val keys = raw.keys()
                while (keys.hasNext()) {
                    val name = keys.next().trim()
                    val value = raw.opt(name) as? String
                        ?: return Result.failure(IllegalArgumentException("$path.$name: expected string"))
                    if (name.isEmpty()) {
                        return Result.failure(IllegalArgumentException("$path: blank header name"))
                    }
                    out.add(name to value.trim())
                }
                Result.success(out)
            }
            is JSONArray -> {
                val out = mutableListOf<Pair<String, String>>()
                for (i in 0 until raw.length()) {
                    when (val entry = raw.opt(i)) {
                        is JSONObject -> {
                            val hName = (entry.opt("name") as? String)?.trim().orEmpty()
                            val hVal = (entry.opt("value") as? String)?.trim()
                                ?: return Result.failure(IllegalArgumentException("$path[$i].value: expected string"))
                            if (hName.isEmpty()) {
                                return Result.failure(IllegalArgumentException("$path[$i].name: blank header name"))
                            }
                            out.add(hName to hVal)
                        }
                        is String -> {
                            val colon = entry.indexOf(':')
                            if (colon <= 0) {
                                return Result.failure(IllegalArgumentException("$path[$i]: expected 'Name: value'"))
                            }
                            val hName = entry.substring(0, colon).trim()
                            val hVal = entry.substring(colon + 1).trim()
                            if (hName.isEmpty()) {
                                return Result.failure(IllegalArgumentException("$path[$i]: blank header name"))
                            }
                            out.add(hName to hVal)
                        }
                        else -> return Result.failure(IllegalArgumentException("$path[$i]: expected object or string"))
                    }
                }
                Result.success(out)
            }
            else -> Result.failure(IllegalArgumentException("$path: expected object or array"))
        }
    }
}
