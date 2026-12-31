package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.snapshots.SnapshotStateMap
import io.github.mobilutils.ntp_dig_ping_more.DigRecordType
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.SensitiveHeaderHelper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Serialization helpers and Compose [Saver]s for preserving Preset, Environment, Workflow,
 * and tool-screen modal states across configuration changes (e.g. screen rotation).
 *
 * Unlike [PresetStore]'s persisted disk format, these codecs:
 * - Preserve [PresetSource.MDM] alongside `LOCAL` and `IMPORTED`.
 * - Preserve in-progress draft fields (e.g. empty workflow comment text or `seconds = 0`).
 * - Encrypt sensitive cURL header values via [PresetHeaderCipher] so plaintext secrets are
 *   never written into Android's `onSaveInstanceState` [android.os.Bundle].
 */
internal object PresetUiCodec {
    private const val DRAFT_HEADER_AAD_ID = "__ui_draft__"

    fun encodeConfiguration(
        cfg: PresetConfiguration,
        aadId: String = DRAFT_HEADER_AAD_ID,
        cipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    ): JSONObject = JSONObject().apply {
        put("feature", cfg.feature.canonicalKey)
        when (cfg) {
            is NtpPresetConfig -> {
                put("server", cfg.server)
                put("port", cfg.port)
            }
            is DigPresetConfig -> {
                put("server", cfg.server)
                put("fqdn", cfg.fqdn)
                put("recordTypes", JSONArray(cfg.recordTypes.map { it.name }))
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
                if (cfg.maxHops != null) put("maxHops", cfg.maxHops)
            }
            is CurlPresetConfig -> {
                put("target", cfg.target)
                put("https", cfg.https)
                put("options", JSONArray(cfg.options.map { it.name }))
                put("resolveTargetMode", cfg.resolveTargetMode)
                if (cfg.resolveRules.isNotEmpty()) {
                    put("resolve", JSONArray(cfg.resolveRules))
                }
                if (cfg.headers.isNotEmpty()) {
                    val headersArr = JSONArray()
                    cfg.headers.forEach { (name, value) ->
                        val headerObj = JSONObject().put("name", name)
                        if (value.isNotEmpty() && SensitiveHeaderHelper.isSensitiveHeaderName(name)) {
                            val aad = PresetHeaderCipher.buildHeaderAad(aadId, name)
                            val encrypted = runCatching { cipher.encrypt(value, aad) }.getOrNull()
                            if (encrypted != null) {
                                headerObj.put("encryptedValue", encrypted)
                            } else {
                                headerObj.put("value", "")
                            }
                        } else {
                            headerObj.put("value", value)
                        }
                        headersArr.put(headerObj)
                    }
                    put("headers", headersArr)
                }
                if (cfg.userAgent != null) put("userAgent", cfg.userAgent)
            }
        }
    }

    fun decodeConfiguration(
        obj: JSONObject,
        aadId: String = DRAFT_HEADER_AAD_ID,
        cipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    ): PresetConfiguration? {
        val feature = PresetFeature.fromKey(obj.optString("feature", "")) ?: return null
        return when (feature) {
            PresetFeature.NTP -> NtpPresetConfig(
                server = obj.optString("server", ""),
                port = obj.optInt("port", 123),
            )
            PresetFeature.DIG -> {
                val parsedTypes = obj.optJSONArray("recordTypes")?.let { arr ->
                    (0 until arr.length()).mapNotNull { idx ->
                        DigRecordType.parseOrNull(arr.optString(idx, ""))
                    }
                }.orEmpty()
                DigPresetConfig(
                    server = obj.optString("server", ""),
                    fqdn = obj.optString("fqdn", ""),
                    recordTypes = if (parsedTypes.isEmpty()) {
                        DigRecordType.DEFAULT_SELECTION
                    } else {
                        DigRecordType.canonicalOrder(parsedTypes)
                    },
                )
            }
            PresetFeature.PING -> PingPresetConfig(host = obj.optString("host", ""))
            PresetFeature.PORT_SCANNER -> PortScanPresetConfig(
                host = obj.optString("host", ""),
                ports = obj.optString("ports", "1-1024"),
                protocol = runCatching {
                    PortScannerProtocol.valueOf(obj.optString("protocol", PortScannerProtocol.TCP.name))
                }.getOrDefault(PortScannerProtocol.TCP),
            )
            PresetFeature.HTTPS_CERT -> HttpsCertPresetConfig(
                host = obj.optString("host", ""),
                port = obj.optInt("port", 443),
            )
            PresetFeature.TRACEROUTE -> TraceroutePresetConfig(
                target = obj.optString("target", ""),
                maxHops = if (obj.has("maxHops") && !obj.isNull("maxHops")) obj.optInt("maxHops") else null,
            )
            PresetFeature.CURL -> {
                val options = buildSet {
                    val optArr = obj.optJSONArray("options")
                    if (optArr != null) {
                        for (i in 0 until optArr.length()) {
                            runCatching { CurlOption.valueOf(optArr.optString(i, "")) }.getOrNull()?.let { add(it) }
                        }
                    }
                }
                val resolveRules = buildList {
                    val arr = obj.optJSONArray("resolve")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            arr.optString(i, "").takeIf { it.isNotEmpty() }?.let { add(it) }
                        }
                    }
                }
                val headers = buildList {
                    val arr = obj.optJSONArray("headers")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val hObj = arr.optJSONObject(i) ?: continue
                            val name = hObj.optString("name", "")
                            if (name.isEmpty()) continue
                            val value = if (hObj.has("encryptedValue")) {
                                val aad = PresetHeaderCipher.buildHeaderAad(aadId, name)
                                runCatching { cipher.decrypt(hObj.optString("encryptedValue", ""), aad) }
                                    .getOrDefault("")
                            } else {
                                hObj.optString("value", "")
                            }
                            add(name to value)
                        }
                    }
                }
                CurlPresetConfig(
                    target = obj.optString("target", ""),
                    https = obj.optBoolean("https", true),
                    options = options,
                    resolveTargetMode = obj.optBoolean("resolveTargetMode", false),
                    resolveRules = resolveRules,
                    headers = headers,
                    userAgent = if (obj.has("userAgent") && !obj.isNull("userAgent")) {
                        obj.optString("userAgent", "")
                    } else {
                        null
                    },
                )
            }
        }
    }

    fun encodePreset(
        preset: Preset,
        cipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    ): String = encodePresetJson(preset, cipher).toString()

    internal fun encodePresetJson(
        preset: Preset,
        cipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    ): JSONObject = JSONObject().apply {
        put("id", preset.id)
        put("name", preset.name)
        put("feature", preset.feature.canonicalKey)
        put("source", preset.source.name)
        put("config", encodeConfiguration(preset.configuration, aadId = preset.id, cipher = cipher))
        if (preset.ipv6 != null) put("ipv6", preset.ipv6)
        if (preset.description != null) put("description", preset.description)
        if (preset.tags.isNotEmpty()) put("tags", JSONArray(preset.tags))
        put("exportable", preset.exportable)
        if (preset.createdAt != null) put("createdAt", preset.createdAt)
        if (preset.updatedAt != null) put("updatedAt", preset.updatedAt)
    }

    fun decodePreset(
        raw: String,
        cipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    ): Preset? = runCatching {
        decodePresetJson(JSONObject(raw), cipher)
    }.getOrNull()

    internal fun decodePresetJson(
        obj: JSONObject,
        cipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    ): Preset? {
        val id = obj.optString("id", "").takeIf { it.isNotEmpty() } ?: return null
        val name = obj.optString("name", "")
        val feature = PresetFeature.fromKey(obj.optString("feature", "")) ?: return null
        val source = runCatching {
            PresetSource.valueOf(obj.optString("source", PresetSource.LOCAL.name))
        }.getOrDefault(PresetSource.LOCAL)
        val cfgObj = obj.optJSONObject("config") ?: return null
        val config = decodeConfiguration(cfgObj, aadId = id, cipher = cipher) ?: return null
        val ipv6 = if (obj.has("ipv6") && !obj.isNull("ipv6")) obj.optBoolean("ipv6") else null
        val description = if (obj.has("description") && !obj.isNull("description")) {
            obj.optString("description", "")
        } else {
            null
        }
        val tags = buildList {
            val arr = obj.optJSONArray("tags")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    add(arr.optString(i, ""))
                }
            }
        }
        val exportable = obj.optBoolean("exportable", true)
        val createdAt = if (obj.has("createdAt") && !obj.isNull("createdAt")) obj.optLong("createdAt") else null
        val updatedAt = if (obj.has("updatedAt") && !obj.isNull("updatedAt")) obj.optLong("updatedAt") else null
        return Preset(
            id = id,
            name = name,
            feature = feature,
            source = source,
            configuration = config,
            ipv6 = ipv6,
            description = description,
            tags = tags,
            exportable = exportable,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }

    fun encodeEnvironment(env: PresetEnvironment): String = JSONObject().apply {
        put("id", env.id)
        put("name", env.name)
        put("source", env.source.name)
        if (env.description != null) put("description", env.description)
        put("selections", encodeSelectionsJson(env.selections))
        if (env.createdAt != null) put("createdAt", env.createdAt)
        if (env.updatedAt != null) put("updatedAt", env.updatedAt)
    }.toString()

    fun decodeEnvironment(raw: String): PresetEnvironment? = runCatching {
        val obj = JSONObject(raw)
        val id = obj.optString("id", "").takeIf { it.isNotEmpty() } ?: return@runCatching null
        val name = obj.optString("name", "")
        val source = runCatching {
            PresetSource.valueOf(obj.optString("source", PresetSource.LOCAL.name))
        }.getOrDefault(PresetSource.LOCAL)
        val description = if (obj.has("description") && !obj.isNull("description")) {
            obj.optString("description", "")
        } else {
            null
        }
        val selections = obj.optJSONObject("selections")?.let(::decodeSelectionsJson).orEmpty()
        val createdAt = if (obj.has("createdAt") && !obj.isNull("createdAt")) obj.optLong("createdAt") else null
        val updatedAt = if (obj.has("updatedAt") && !obj.isNull("updatedAt")) obj.optLong("updatedAt") else null
        PresetEnvironment(
            id = id,
            name = name,
            description = description,
            selections = selections,
            source = source,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }.getOrNull()

    fun encodeSelectionsJson(map: Map<PresetFeature, String>): JSONObject = JSONObject().apply {
        map.forEach { (feature, presetId) ->
            put(feature.canonicalKey, presetId)
        }
    }

    fun decodeSelectionsJson(obj: JSONObject): Map<PresetFeature, String> = linkedMapOf<PresetFeature, String>().apply {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val rawKey = keys.next()
            val feature = PresetFeature.fromKey(rawKey) ?: continue
            val value = obj.optString(rawKey, "")
            if (value.isNotEmpty()) put(feature, value)
        }
    }

    fun encodeWorkflowStepJson(step: WorkflowStep): JSONObject = JSONObject().apply {
        if (step.label != null) put("label", step.label)
        when (step) {
            is WorkflowStep.PresetCommand -> {
                put("type", "preset")
                put("feature", step.feature.canonicalKey)
                put("presetId", step.presetId)
                if (step.extraArgs != null) put("args", step.extraArgs)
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

    fun decodeWorkflowStepJson(obj: JSONObject): WorkflowStep? {
        val label = if (obj.has("label") && !obj.isNull("label")) obj.optString("label", "") else null
        return when (obj.optString("type", "")) {
            "preset" -> {
                val feature = PresetFeature.fromKey(obj.optString("feature", "")) ?: return null
                val presetId = obj.optString("presetId", "")
                val args = if (obj.has("args") && !obj.isNull("args")) obj.optString("args", "") else null
                WorkflowStep.PresetCommand(
                    feature = feature,
                    presetId = presetId,
                    label = label,
                    extraArgs = args,
                )
            }
            "sleep" -> WorkflowStep.Sleep(
                seconds = obj.optInt("seconds", 0),
                label = label,
            )
            "comment" -> WorkflowStep.Comment(
                text = obj.optString("text", ""),
                label = label,
            )
            else -> null
        }
    }

    fun encodeWorkflowSteps(steps: List<WorkflowStep>): String =
        JSONArray().apply { steps.forEach { put(encodeWorkflowStepJson(it)) } }.toString()

    fun decodeWorkflowSteps(raw: String): List<WorkflowStep> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let(::decodeWorkflowStepJson)?.let { add(it) }
            }
        }
    }.getOrDefault(emptyList())

    fun encodeWorkflow(wf: PresetWorkflow): String = encodeWorkflowJson(wf).toString()

    internal fun encodeWorkflowJson(wf: PresetWorkflow): JSONObject = JSONObject().apply {
        put("id", wf.id)
        put("name", wf.name)
        put("source", wf.source.name)
        if (wf.description != null) put("description", wf.description)
        if (wf.tags.isNotEmpty()) put("tags", JSONArray(wf.tags))
        put("steps", JSONArray().apply { wf.steps.forEach { put(encodeWorkflowStepJson(it)) } })
        if (wf.createdAt != null) put("createdAt", wf.createdAt)
        if (wf.updatedAt != null) put("updatedAt", wf.updatedAt)
    }

    fun decodeWorkflow(raw: String): PresetWorkflow? = runCatching {
        decodeWorkflowJson(JSONObject(raw))
    }.getOrNull()

    internal fun decodeWorkflowJson(obj: JSONObject): PresetWorkflow? {
        val id = obj.optString("id", "").takeIf { it.isNotEmpty() } ?: return null
        val name = obj.optString("name", "")
        val source = runCatching {
            PresetSource.valueOf(obj.optString("source", PresetSource.LOCAL.name))
        }.getOrDefault(PresetSource.LOCAL)
        val description = if (obj.has("description") && !obj.isNull("description")) {
            obj.optString("description", "")
        } else {
            null
        }
        val tags = buildList {
            val arr = obj.optJSONArray("tags")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    add(arr.optString(i, ""))
                }
            }
        }
        val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
        val steps = buildList {
            for (i in 0 until stepsArr.length()) {
                stepsArr.optJSONObject(i)?.let(::decodeWorkflowStepJson)?.let { add(it) }
            }
        }
        val createdAt = if (obj.has("createdAt") && !obj.isNull("createdAt")) obj.optLong("createdAt") else null
        val updatedAt = if (obj.has("updatedAt") && !obj.isNull("updatedAt")) obj.optLong("updatedAt") else null
        return PresetWorkflow(
            id = id,
            name = name,
            description = description,
            tags = tags,
            steps = steps,
            source = source,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }

    fun encodeExplicitPresetsMap(
        map: Map<Int, Preset>,
        cipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    ): String = JSONObject().apply {
        map.forEach { (idx, preset) ->
            put(idx.toString(), encodePresetJson(preset, cipher))
        }
    }.toString()

    fun decodeExplicitPresetsMap(
        raw: String,
        cipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    ): Map<Int, Preset> = runCatching {
        val obj = JSONObject(raw)
        linkedMapOf<Int, Preset>().apply {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val idx = key.toIntOrNull() ?: continue
                val presetObj = obj.optJSONObject(key) ?: continue
                decodePresetJson(presetObj, cipher)?.let { put(idx, it) }
            }
        }
    }.getOrDefault(emptyMap())

    fun encodeWorkflowDraftInit(
        init: WorkflowDraftInit,
        cipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    ): String = JSONObject().apply {
        init.editingWorkflow?.let { put("editingWorkflow", encodeWorkflowJson(it)) }
        if (init.initialSteps.isNotEmpty()) {
            put("initialSteps", JSONArray().apply {
                init.initialSteps.forEach { put(encodeWorkflowStepJson(it)) }
            })
        }
        if (init.initialSelectedPresetsByStep.isNotEmpty()) {
            put(
                "initialSelectedPresetsByStep",
                JSONObject(encodeExplicitPresetsMap(init.initialSelectedPresetsByStep, cipher)),
            )
        }
    }.toString()

    fun decodeWorkflowDraftInit(
        raw: String,
        cipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    ): WorkflowDraftInit? = runCatching {
        val obj = JSONObject(raw)
        val editing = obj.optJSONObject("editingWorkflow")?.let(::decodeWorkflowJson)
        val steps = obj.optJSONArray("initialSteps")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(::decodeWorkflowStepJson)?.let { add(it) }
                }
            }
        }.orEmpty()
        val selectedMap = obj.optJSONObject("initialSelectedPresetsByStep")
            ?.let { decodeExplicitPresetsMap(it.toString(), cipher) }
            .orEmpty()
        WorkflowDraftInit(
            editingWorkflow = editing,
            initialSteps = steps,
            initialSelectedPresetsByStep = selectedMap,
        )
    }.getOrNull()
}

internal val NullablePresetSaver: Saver<Preset?, String> = Saver(
    save = { it?.let(PresetUiCodec::encodePreset) ?: "" },
    restore = { raw -> if (raw.isEmpty()) null else PresetUiCodec.decodePreset(raw) },
)

internal val NullablePresetEnvironmentSaver: Saver<PresetEnvironment?, String> = Saver(
    save = { it?.let(PresetUiCodec::encodeEnvironment) ?: "" },
    restore = { raw -> if (raw.isEmpty()) null else PresetUiCodec.decodeEnvironment(raw) },
)

internal val NullablePresetWorkflowSaver: Saver<PresetWorkflow?, String> = Saver(
    save = { it?.let(PresetUiCodec::encodeWorkflow) ?: "" },
    restore = { raw -> if (raw.isEmpty()) null else PresetUiCodec.decodeWorkflow(raw) },
)

internal val NullableWorkflowDraftInitSaver: Saver<WorkflowDraftInit?, String> = Saver(
    save = { it?.let(PresetUiCodec::encodeWorkflowDraftInit) ?: "" },
    restore = { raw -> if (raw.isEmpty()) null else PresetUiCodec.decodeWorkflowDraftInit(raw) },
)

internal val NullableStringTripleSaver: Saver<Triple<String, String, String>?, ArrayList<String>> = Saver(
    save = { triple ->
        if (triple == null) {
            arrayListOf()
        } else {
            arrayListOf(triple.first, triple.second, triple.third)
        }
    },
    restore = { list ->
        if (list.size == 3) Triple(list[0], list[1], list[2]) else null
    },
)

internal val PresetRefListSaver: Saver<List<PresetRef>, ArrayList<String>> = Saver(
    save = { refs -> ArrayList(refs.map { it.toStorageKey() }) },
    restore = { raw -> raw.mapNotNull(PresetRef::fromStorageKey) },
)

internal val DigRecordTypesSaver: Saver<List<DigRecordType>, ArrayList<String>> = Saver(
    save = { types -> ArrayList(types.map { it.name }) },
    restore = { raw ->
        val parsed = raw.mapNotNull(DigRecordType::parseOrNull)
        if (parsed.isEmpty()) DigRecordType.DEFAULT_SELECTION else DigRecordType.canonicalOrder(parsed)
    },
)

internal val CurlOptionsSaver: Saver<Set<CurlOption>, ArrayList<String>> = Saver(
    save = { opts -> ArrayList(opts.map { it.name }) },
    restore = { raw ->
        raw.mapNotNull { name -> runCatching { CurlOption.valueOf(name) }.getOrNull() }.toSet()
    },
)

internal val FeatureSelectionsMapSaver: Saver<Map<PresetFeature, String>, String> = Saver(
    save = { map -> PresetUiCodec.encodeSelectionsJson(map).toString() },
    restore = { raw -> runCatching { PresetUiCodec.decodeSelectionsJson(JSONObject(raw)) }.getOrDefault(emptyMap()) },
)

internal val WorkflowStepStateListSaver: Saver<SnapshotStateList<WorkflowStep>, String> = Saver(
    save = { steps -> PresetUiCodec.encodeWorkflowSteps(steps.toList()) },
    restore = { raw ->
        mutableStateListOf<WorkflowStep>().apply {
            addAll(PresetUiCodec.decodeWorkflowSteps(raw))
        }
    },
)

internal val ExplicitPresetsStateMapSaver: Saver<SnapshotStateMap<Int, Preset>, String> = Saver(
    save = { map -> PresetUiCodec.encodeExplicitPresetsMap(map.toMap()) },
    restore = { raw ->
        mutableStateMapOf<Int, Preset>().apply {
            putAll(PresetUiCodec.decodeExplicitPresetsMap(raw))
        }
    },
)

internal val ToolPresetModalStateSaver: Saver<ToolPresetModalState, Any> = listSaver<ToolPresetModalState, Any>(
    save = { state ->
        listOf(
            state.showPickerSheet,
            state.showQuickActionsDialog,
            state.showSaveDialog,
            state.editingPreset?.let(PresetUiCodec::encodePreset) ?: "",
            state.saveOverrideConfig?.let { PresetUiCodec.encodeConfiguration(it).toString() } ?: "",
            when (state.saveInitialIpv6) {
                true -> 1
                false -> 0
                null -> -1
            },
            state.selectAfterCreate,
        )
    },
    restore = { saved ->
        ToolPresetModalState().apply {
            showPickerSheet = saved.getOrNull(0) as? Boolean ?: false
            showQuickActionsDialog = saved.getOrNull(1) as? Boolean ?: false
            showSaveDialog = saved.getOrNull(2) as? Boolean ?: false
            editingPreset = (saved.getOrNull(3) as? String)
                ?.takeIf { it.isNotEmpty() }
                ?.let(PresetUiCodec::decodePreset)
            saveOverrideConfig = (saved.getOrNull(4) as? String)
                ?.takeIf { it.isNotEmpty() }
                ?.let { raw -> runCatching { PresetUiCodec.decodeConfiguration(JSONObject(raw)) }.getOrNull() }
            saveInitialIpv6 = when (saved.getOrNull(5) as? Int) {
                1 -> true
                0 -> false
                else -> null
            }
            selectAfterCreate = saved.getOrNull(6) as? Boolean ?: true
        }
    },
)
