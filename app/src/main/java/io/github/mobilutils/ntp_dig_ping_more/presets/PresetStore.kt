package io.github.mobilutils.ntp_dig_ping_more.presets

import android.content.Context
import io.github.mobilutils.ntp_dig_ping_more.DigRecordType
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.SensitiveHeaderHelper
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class PersonalPresetBundle(
    val presets: List<Preset> = emptyList(),
    val environments: List<PresetEnvironment> = emptyList(),
    val workflows: List<PresetWorkflow> = emptyList(),
)

/**
 * Persists user-owned ([PresetSource.LOCAL] and [PresetSource.IMPORTED]) presets and environments
 * as versioned JSON inside app-private `filesDir/presets/personal.json`.
 *
 * Sensitive HTTP header values in cURL presets (`Authorization`, `Cookie`, `X-Api-Key`, tokens,
 * secrets, etc.) are encrypted at rest via [PresetHeaderCipher] (`AES-256-GCM` backed by
 * `AndroidKeyStore` on Android, with AAD bound to `presetId + headerName`) and transparently
 * migrated from any legacy plaintext JSON files (including `.bak`).
 *
 * Uses temp-file + sync + `.bak` backup + atomic move so partial writes never corrupt
 * saved presets, and falls back to `.bak` automatically if the main file is corrupt.
 */
class PresetStore(
    internal val file: File,
    private val headerCipher: PresetHeaderCipher = PresetHeaderCipher.default(),
    private val atomicWriter: (tempFile: File, targetFile: File, content: String) -> Unit = ::defaultWriteAtomically,
) {
    constructor(
        file: File,
        atomicWriter: (tempFile: File, targetFile: File, content: String) -> Unit,
    ) : this(
        file = file,
        headerCipher = PresetHeaderCipher.default(),
        atomicWriter = atomicWriter,
    )

    constructor(context: Context) : this(
        file = File(File(context.applicationContext.filesDir, "presets"), "personal.json"),
        headerCipher = PresetHeaderCipher.default(),
    )

    internal val backupFile: File
        get() = File(file.parentFile, "${file.name}.bak")

    internal val tempFile: File
        get() = File(file.parentFile, "${file.name}.tmp")

    private val backupTempFile: File
        get() = File(file.parentFile, "${file.name}.bak.tmp")

    fun load(): List<Preset> = loadBundle().presets

    fun loadBundle(): PersonalPresetBundle {
        if (file.exists()) {
            try {
                val parsed = parsePersonalBundleJsonInternal(file.readText(Charsets.UTF_8), headerCipher)
                if (parsed.hadPlaintextSensitiveHeaders) {
                    migrateFileToEncrypted(file, tempFile, parsed.bundle)
                }
                migrateBackupFileIfNeeded()
                return parsed.bundle
            } catch (e: Exception) {
                AppLogger.w(
                    LogCategory.APP,
                    "Failed to read ${file.name}; falling back to backup: ${e.message}",
                )
            }
        }
        if (backupFile.exists()) {
            try {
                val parsed = parsePersonalBundleJsonInternal(backupFile.readText(Charsets.UTF_8), headerCipher)
                if (parsed.hadPlaintextSensitiveHeaders) {
                    migrateFileToEncrypted(backupFile, backupTempFile, parsed.bundle)
                }
                return parsed.bundle
            } catch (e: Exception) {
                AppLogger.w(
                    LogCategory.APP,
                    "Failed to read preset backup ${backupFile.name}: ${e.message}",
                )
            }
        }
        return PersonalPresetBundle()
    }

    fun save(presets: List<Preset>) {
        val existingBundle = if (file.exists() || backupFile.exists()) loadBundle() else PersonalPresetBundle()
        saveBundle(presets, existingBundle.environments, existingBundle.workflows)
    }

    fun saveBundle(
        presets: List<Preset>,
        environments: List<PresetEnvironment>,
        workflows: List<PresetWorkflow> = emptyList(),
    ) {
        val personalPresets = presets.filter { it.source == PresetSource.LOCAL || it.source == PresetSource.IMPORTED }
        val personalEnvs = environments.filter { it.source == PresetSource.LOCAL || it.source == PresetSource.IMPORTED }
        val personalWorkflows = workflows.filter { it.source == PresetSource.LOCAL || it.source == PresetSource.IMPORTED }
        val json = serializePersonalJson(
            presets = personalPresets,
            environments = personalEnvs,
            workflows = personalWorkflows,
            headerCipher = headerCipher,
        )
        file.parentFile?.mkdirs()

        if (file.exists()) {
            try {
                val existingRaw = file.readText(Charsets.UTF_8)
                val existingParsed = runCatching {
                    parsePersonalBundleJsonInternal(existingRaw, headerCipher)
                }.getOrNull()
                if (existingParsed != null && existingParsed.hadPlaintextSensitiveHeaders) {
                    val encryptedExisting = serializePersonalJson(
                        presets = existingParsed.bundle.presets,
                        environments = existingParsed.bundle.environments,
                        workflows = existingParsed.bundle.workflows,
                        headerCipher = headerCipher,
                    )
                    atomicWriter(backupTempFile, backupFile, encryptedExisting)
                } else {
                    file.copyTo(backupFile, overwrite = true)
                }
            } catch (e: Exception) {
                AppLogger.w(LogCategory.APP, "Failed to refresh preset backup: ${e.message}")
            }
        }
        atomicWriter(tempFile, file, json)
    }

    fun hasBackup(): Boolean = backupFile.exists()

    fun restoreFromBackup(): List<Preset> = restoreBundleFromBackup().presets

    fun restoreBundleFromBackup(): PersonalPresetBundle {
        if (!backupFile.exists()) {
            return loadBundle()
        }
        val content = backupFile.readText(Charsets.UTF_8)
        val parsed = parsePersonalBundleJsonInternal(content, headerCipher)
        file.parentFile?.mkdirs()
        if (parsed.hadPlaintextSensitiveHeaders) {
            val encryptedContent = serializePersonalJson(
                presets = parsed.bundle.presets,
                environments = parsed.bundle.environments,
                workflows = parsed.bundle.workflows,
                headerCipher = headerCipher,
            )
            runCatching { atomicWriter(backupTempFile, backupFile, encryptedContent) }
            atomicWriter(tempFile, file, encryptedContent)
        } else {
            atomicWriter(tempFile, file, content)
        }
        return parsed.bundle
    }

    fun clearToEmpty() {
        runCatching { if (file.exists()) file.delete() }
        runCatching { if (backupFile.exists()) backupFile.delete() }
        runCatching { if (tempFile.exists()) tempFile.delete() }
        runCatching { if (backupTempFile.exists()) backupTempFile.delete() }
    }

    private fun migrateFileToEncrypted(target: File, stagingTemp: File, bundle: PersonalPresetBundle) {
        try {
            target.parentFile?.mkdirs()
            val encryptedJson = serializePersonalJson(
                presets = bundle.presets,
                environments = bundle.environments,
                workflows = bundle.workflows,
                headerCipher = headerCipher,
            )
            atomicWriter(stagingTemp, target, encryptedJson)
        } catch (e: Exception) {
            AppLogger.w(LogCategory.APP, "Failed to migrate ${target.name} to encrypted headers: ${e.message}")
        }
    }

    private fun migrateBackupFileIfNeeded() {
        if (!backupFile.exists()) return
        try {
            val bakParsed = parsePersonalBundleJsonInternal(backupFile.readText(Charsets.UTF_8), headerCipher)
            if (bakParsed.hadPlaintextSensitiveHeaders) {
                migrateFileToEncrypted(backupFile, backupTempFile, bakParsed.bundle)
            }
        } catch (_: Exception) {
            // Leave corrupt backup untouched unless fallback recovery is explicitly invoked.
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1

        private fun defaultWriteAtomically(tempFile: File, targetFile: File, content: String) {
            FileOutputStream(tempFile).use { fos ->
                fos.write(content.toByteArray(Charsets.UTF_8))
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            try {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        }

        private data class ParsedPersonalBundle(
            val bundle: PersonalPresetBundle,
            val hadPlaintextSensitiveHeaders: Boolean,
        )

        internal fun serializePersonalJson(
            presets: List<Preset>,
            environments: List<PresetEnvironment> = emptyList(),
            workflows: List<PresetWorkflow> = emptyList(),
            headerCipher: PresetHeaderCipher = PresetHeaderCipher.default(),
        ): String {
            val presetsObj = JSONObject()
            PresetFeature.entries.forEach { feature ->
                val list = presets.filter { it.feature == feature }
                if (list.isNotEmpty()) {
                    val arr = JSONArray()
                    list.forEach { preset ->
                        arr.put(serializePreset(preset, headerCipher))
                    }
                    presetsObj.put(feature.canonicalKey, arr)
                }
            }
            return JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("presets", presetsObj)
                if (environments.isNotEmpty()) {
                    val envArr = JSONArray()
                    environments.forEach { env ->
                        envArr.put(serializeEnvironment(env))
                    }
                    put("environments", envArr)
                }
                if (workflows.isNotEmpty()) {
                    val wfArr = JSONArray()
                    workflows.forEach { wf ->
                        wfArr.put(serializeWorkflow(wf))
                    }
                    put("workflows", wfArr)
                }
            }.toString(2)
        }

        private fun serializeWorkflow(workflow: PresetWorkflow): JSONObject = JSONObject().apply {
            put("id", workflow.id)
            put("name", workflow.name)
            put("origin", workflow.source.name)
            if (!workflow.description.isNullOrBlank()) put("description", workflow.description)
            if (workflow.tags.isNotEmpty()) put("tags", JSONArray(workflow.tags))
            val stepsArr = JSONArray()
            workflow.steps.forEach { step ->
                stepsArr.put(serializeWorkflowStep(step))
            }
            put("steps", stepsArr)
            if (workflow.createdAt != null) put("createdAt", workflow.createdAt)
            if (workflow.updatedAt != null) put("updatedAt", workflow.updatedAt)
        }

        private fun serializeWorkflowStep(step: WorkflowStep): JSONObject = JSONObject().apply {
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

        private fun serializeEnvironment(env: PresetEnvironment): JSONObject = JSONObject().apply {
            put("id", env.id)
            put("name", env.name)
            put("origin", env.source.name)
            if (!env.description.isNullOrBlank()) put("description", env.description)
            val selectionsObj = JSONObject()
            PresetFeature.entries.forEach { feature ->
                env.selections[feature]?.let { presetId ->
                    selectionsObj.put(feature.canonicalKey, presetId)
                }
            }
            put("selections", selectionsObj)
            if (env.createdAt != null) put("createdAt", env.createdAt)
            if (env.updatedAt != null) put("updatedAt", env.updatedAt)
        }

        private fun serializePreset(
            preset: Preset,
            headerCipher: PresetHeaderCipher,
        ): JSONObject = JSONObject().apply {
            put("id", preset.id)
            put("name", preset.name)
            // Internal storage marker distinguishing LOCAL vs IMPORTED (shared export strips source).
            put("origin", preset.source.name)
            if (preset.ipv6 != null) put("ipv6", preset.ipv6)
            if (!preset.description.isNullOrBlank()) put("description", preset.description)
            if (preset.tags.isNotEmpty()) put("tags", JSONArray(preset.tags))
            if (!preset.exportable) put("exportable", false)
            if (preset.createdAt != null) put("createdAt", preset.createdAt)
            if (preset.updatedAt != null) put("updatedAt", preset.updatedAt)

            when (val cfg = preset.configuration) {
                is NtpPresetConfig -> {
                    put("server", cfg.server)
                    put("port", cfg.port)
                }
                is DigPresetConfig -> {
                    put("server", cfg.server)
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
                            val headerObj = JSONObject().put("name", name)
                            if (value.isNotEmpty() && SensitiveHeaderHelper.isSensitiveHeaderName(name)) {
                                val aad = PresetHeaderCipher.buildHeaderAad(preset.id, name)
                                headerObj.put("encryptedValue", headerCipher.encrypt(value, aad))
                            } else {
                                headerObj.put("value", value)
                            }
                            headersArr.put(headerObj)
                        }
                        put("headers", headersArr)
                    }
                    if (!cfg.userAgent.isNullOrBlank()) put("userAgent", cfg.userAgent)
                }
            }
        }

        internal fun parsePersonalJson(
            raw: String,
            headerCipher: PresetHeaderCipher = PresetHeaderCipher.default(),
        ): List<Preset> =
            parsePersonalBundleJson(raw, headerCipher).presets

        internal fun parsePersonalBundleJson(
            raw: String,
            headerCipher: PresetHeaderCipher = PresetHeaderCipher.default(),
        ): PersonalPresetBundle =
            parsePersonalBundleJsonInternal(raw, headerCipher).bundle

        private fun parsePersonalBundleJsonInternal(
            raw: String,
            headerCipher: PresetHeaderCipher,
        ): ParsedPersonalBundle {
            val root = JSONObject(raw)
            val version = root.optInt("schemaVersion", -1)
            require(version in 1..SCHEMA_VERSION) {
                "Unsupported personal presets schemaVersion: $version"
            }
            var hadPlaintextSensitiveHeaders = false
            val presets = mutableListOf<Preset>()
            val presetsObj = root.optJSONObject("presets")
            if (presetsObj != null) {
                val keys = presetsObj.keys()
                while (keys.hasNext()) {
                    val featureKey = keys.next()
                    val feature = PresetFeature.fromKey(featureKey) ?: continue
                    val arr = presetsObj.optJSONArray(featureKey) ?: continue
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        parsePreset(
                            feature = feature,
                            obj = item,
                            headerCipher = headerCipher,
                            onPlaintextSensitiveHeader = { hadPlaintextSensitiveHeaders = true },
                        )?.let { preset ->
                            PresetValidator.validate(preset).getOrNull()?.let { presets.add(it) }
                        }
                    }
                }
            }
            val environments = mutableListOf<PresetEnvironment>()
            val envArr = root.optJSONArray("environments")
            if (envArr != null) {
                for (i in 0 until envArr.length()) {
                    val item = envArr.optJSONObject(i) ?: continue
                    parseEnvironment(item)?.let { env ->
                        PresetValidator.validateEnvironment(env).getOrNull()?.let { environments.add(it) }
                    }
                }
            }
            val workflows = mutableListOf<PresetWorkflow>()
            val wfArr = root.optJSONArray("workflows")
            if (wfArr != null) {
                for (i in 0 until wfArr.length()) {
                    val item = wfArr.optJSONObject(i) ?: continue
                    parseWorkflow(item)?.let { wf ->
                        PresetValidator.validateWorkflow(wf).getOrNull()?.let { workflows.add(it) }
                    }
                }
            }
            return ParsedPersonalBundle(
                bundle = PersonalPresetBundle(presets = presets, environments = environments, workflows = workflows),
                hadPlaintextSensitiveHeaders = hadPlaintextSensitiveHeaders,
            )
        }

        private fun parseWorkflow(obj: JSONObject): PresetWorkflow? {
            val id = obj.optString("id", "").trim()
            val name = obj.optString("name", "").trim()
            if (id.isEmpty() || name.isEmpty()) return null
            val origin = when (obj.optString("origin", "LOCAL")) {
                PresetSource.IMPORTED.name -> PresetSource.IMPORTED
                else -> PresetSource.LOCAL
            }
            val description = obj.optString("description", "").takeIf { it.isNotBlank() }
            val tags = buildList {
                val arr = obj.optJSONArray("tags")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                }
            }
            val stepsArr = obj.optJSONArray("steps") ?: return null
            val steps = mutableListOf<WorkflowStep>()
            for (i in 0 until stepsArr.length()) {
                val sObj = stepsArr.optJSONObject(i) ?: return null
                val step = parseWorkflowStep(sObj) ?: return null
                steps.add(step)
            }
            if (steps.isEmpty()) return null
            val createdAt = if (obj.has("createdAt") && !obj.isNull("createdAt")) obj.optLong("createdAt") else null
            val updatedAt = if (obj.has("updatedAt") && !obj.isNull("updatedAt")) obj.optLong("updatedAt") else null
            return PresetWorkflow(
                id = id,
                name = name,
                description = description,
                tags = tags,
                steps = steps,
                source = origin,
                createdAt = createdAt,
                updatedAt = updatedAt,
            )
        }

        private fun parseWorkflowStep(obj: JSONObject): WorkflowStep? {
            val label = obj.optString("label", "").trim().ifEmpty { null }
            val explicitType = obj.optString("type", "").trim().lowercase()
            val type = when {
                explicitType.isNotEmpty() -> explicitType
                obj.has("feature") || obj.has("presetId") -> "preset"
                obj.has("seconds") -> "sleep"
                obj.has("text") -> "comment"
                else -> return null
            }
            return when (type) {
                "preset" -> {
                    val feature = PresetFeature.fromKey(obj.optString("feature", "")) ?: return null
                    val presetId = obj.optString("presetId", "").trim()
                    if (presetId.isEmpty()) return null
                    val args = obj.optString("args", "").trim().ifEmpty { null }
                    WorkflowStep.PresetCommand(
                        feature = feature,
                        presetId = presetId,
                        label = label,
                        extraArgs = args,
                    )
                }
                "sleep" -> {
                    val seconds = obj.optInt("seconds", -1)
                    if (seconds <= 0) return null
                    WorkflowStep.Sleep(seconds = seconds, label = label)
                }
                "comment" -> {
                    val text = obj.optString("text", "").trim()
                    if (text.isEmpty()) return null
                    WorkflowStep.Comment(text = text, label = label)
                }
                else -> null
            }
        }

        private fun parseEnvironment(obj: JSONObject): PresetEnvironment? {
            val id = obj.optString("id", "").trim()
            val name = obj.optString("name", "").trim()
            if (id.isEmpty() || name.isEmpty()) return null
            val origin = when (obj.optString("origin", "LOCAL")) {
                PresetSource.IMPORTED.name -> PresetSource.IMPORTED
                else -> PresetSource.LOCAL
            }
            val description = obj.optString("description", "").takeIf { it.isNotBlank() }
            val selectionsObj = obj.optJSONObject("selections") ?: return null
            val selections = linkedMapOf<PresetFeature, String>()
            val selKeys = selectionsObj.keys()
            while (selKeys.hasNext()) {
                val rawFeature = selKeys.next()
                val feature = PresetFeature.fromKey(rawFeature) ?: continue
                val presetId = selectionsObj.optString(rawFeature, "").trim()
                if (presetId.isNotEmpty()) {
                    selections[feature] = presetId
                }
            }
            val createdAt = if (obj.has("createdAt") && !obj.isNull("createdAt")) obj.optLong("createdAt") else null
            val updatedAt = if (obj.has("updatedAt") && !obj.isNull("updatedAt")) obj.optLong("updatedAt") else null
            return PresetEnvironment(
                id = id,
                name = name,
                description = description,
                selections = selections.toMap(),
                source = origin,
                createdAt = createdAt,
                updatedAt = updatedAt,
            )
        }

        private fun parsePreset(
            feature: PresetFeature,
            obj: JSONObject,
            headerCipher: PresetHeaderCipher,
            onPlaintextSensitiveHeader: () -> Unit,
        ): Preset? {
            val id = obj.optString("id", "").trim()
            val name = obj.optString("name", "").trim()
            if (id.isEmpty() || name.isEmpty()) return null

            val origin = when (obj.optString("origin", "LOCAL")) {
                PresetSource.IMPORTED.name -> PresetSource.IMPORTED
                else -> PresetSource.LOCAL
            }
            val ipv6 = if (obj.has("ipv6") && !obj.isNull("ipv6")) obj.optBoolean("ipv6") else null
            val description = obj.optString("description", "").takeIf { it.isNotBlank() }
            val tags = buildList {
                val arr = obj.optJSONArray("tags")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                }
            }
            val createdAt = if (obj.has("createdAt") && !obj.isNull("createdAt")) obj.optLong("createdAt") else null
            val updatedAt = if (obj.has("updatedAt") && !obj.isNull("updatedAt")) obj.optLong("updatedAt") else null

            val config: PresetConfiguration = when (feature) {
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
                PresetFeature.PING -> PingPresetConfig(
                    host = obj.optString("host", ""),
                )
                PresetFeature.PORT_SCANNER -> PortScanPresetConfig(
                    host = obj.optString("host", ""),
                    ports = obj.optString("ports", "1-1024"),
                    protocol = runCatching {
                        PortScannerProtocol.valueOf(obj.optString("protocol", "TCP"))
                    }.getOrDefault(PortScannerProtocol.TCP),
                )
                PresetFeature.HTTPS_CERT -> HttpsCertPresetConfig(
                    host = obj.optString("host", ""),
                    port = obj.optInt("port", 443),
                )
                PresetFeature.TRACEROUTE -> {
                    val rawMaxHops = if (obj.has("maxHops") && !obj.isNull("maxHops")) {
                        obj.optInt("maxHops", -1)
                    } else {
                        null
                    }
                    TraceroutePresetConfig(
                        target = obj.optString("target", ""),
                        maxHops = rawMaxHops?.takeIf { it != TraceroutePresetConfig.DEFAULT_MAX_HOPS },
                    )
                }
                PresetFeature.CURL -> {
                    val options = buildSet {
                        val optArr = obj.optJSONArray("options")
                        if (optArr != null) {
                            for (i in 0 until optArr.length()) {
                                runCatching { CurlOption.valueOf(optArr.optString(i, "")) }
                                    .getOrNull()
                                    ?.let { add(it) }
                            }
                        }
                    }
                    val resolveRules = buildList {
                        val rulesArr = obj.optJSONArray("resolve")
                        if (rulesArr != null) {
                            for (i in 0 until rulesArr.length()) {
                                rulesArr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                            }
                        }
                    }
                    val headers = buildList {
                        val headersArr = obj.optJSONArray("headers")
                        val headersObj = obj.optJSONObject("headers")
                        if (headersArr != null) {
                            for (i in 0 until headersArr.length()) {
                                val entry = headersArr.optJSONObject(i) ?: continue
                                val hName = entry.optString("name", "").trim()
                                if (hName.isEmpty()) continue
                                if (entry.has("encryptedValue") && !entry.isNull("encryptedValue")) {
                                    val encVal = entry.optString("encryptedValue", "").trim()
                                    val decrypted = runCatching {
                                        headerCipher.decrypt(encVal, PresetHeaderCipher.buildHeaderAad(id, hName))
                                    }.onFailure { err ->
                                        AppLogger.w(
                                            LogCategory.APP,
                                            "Failed to decrypt sensitive header '$hName' in preset '$id': ${err.javaClass.simpleName}",
                                        )
                                    }.getOrDefault("")
                                    add(hName to decrypted.trim())
                                } else {
                                    val hVal = entry.optString("value", "").trim()
                                    if (hVal.isNotEmpty() && SensitiveHeaderHelper.isSensitiveHeaderName(hName)) {
                                        onPlaintextSensitiveHeader()
                                    }
                                    add(hName to hVal)
                                }
                            }
                        } else if (headersObj != null) {
                            val hKeys = headersObj.keys()
                            while (hKeys.hasNext()) {
                                val hName = hKeys.next().trim()
                                if (hName.isNotEmpty()) {
                                    val hVal = headersObj.optString(hName, "").trim()
                                    if (hVal.isNotEmpty() && SensitiveHeaderHelper.isSensitiveHeaderName(hName)) {
                                        onPlaintextSensitiveHeader()
                                    }
                                    add(hName to hVal)
                                }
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
                        userAgent = obj.optString("userAgent", "").takeIf { it.isNotBlank() },
                    )
                }
            }

            return Preset(
                id = id,
                name = name,
                feature = feature,
                source = origin,
                configuration = config,
                ipv6 = ipv6,
                description = description,
                tags = tags,
                exportable = obj.optBoolean("exportable", true),
                createdAt = createdAt,
                updatedAt = updatedAt,
            )
        }
    }
}
