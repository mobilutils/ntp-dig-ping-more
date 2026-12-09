package io.github.mobilutils.ntp_dig_ping_more.presets

import android.content.Context
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Persists user-owned ([PresetSource.LOCAL] and [PresetSource.IMPORTED]) presets
 * as versioned JSON inside app-private `filesDir/presets/personal.json`.
 *
 * Uses temp-file + sync + `.bak` backup + atomic move so partial writes never corrupt
 * saved presets, and falls back to `.bak` automatically if the main file is corrupt.
 */
class PresetStore(
    internal val file: File,
    private val atomicWriter: (tempFile: File, targetFile: File, content: String) -> Unit = ::defaultWriteAtomically,
) {
    constructor(context: Context) : this(
        file = File(File(context.applicationContext.filesDir, "presets"), "personal.json"),
    )

    internal val backupFile: File
        get() = File(file.parentFile, "${file.name}.bak")

    internal val tempFile: File
        get() = File(file.parentFile, "${file.name}.tmp")

    fun load(): List<Preset> {
        if (file.exists()) {
            try {
                return parsePersonalJson(file.readText(Charsets.UTF_8))
            } catch (e: Exception) {
                AppLogger.w(
                    LogCategory.APP,
                    "Failed to read ${file.name}; falling back to backup: ${e.message}",
                )
            }
        }
        if (backupFile.exists()) {
            try {
                return parsePersonalJson(backupFile.readText(Charsets.UTF_8))
            } catch (e: Exception) {
                AppLogger.w(
                    LogCategory.APP,
                    "Failed to read preset backup ${backupFile.name}: ${e.message}",
                )
            }
        }
        return emptyList()
    }

    fun save(presets: List<Preset>) {
        val personal = presets.filter { it.source == PresetSource.LOCAL || it.source == PresetSource.IMPORTED }
        val json = serializePersonalJson(personal)
        file.parentFile?.mkdirs()

        if (file.exists()) {
            try {
                file.copyTo(backupFile, overwrite = true)
            } catch (e: Exception) {
                AppLogger.w(LogCategory.APP, "Failed to refresh preset backup: ${e.message}")
            }
        }
        atomicWriter(tempFile, file, json)
    }

    fun hasBackup(): Boolean = backupFile.exists()

    fun restoreFromBackup(): List<Preset> {
        if (!backupFile.exists()) {
            return load()
        }
        val content = backupFile.readText(Charsets.UTF_8)
        val restored = parsePersonalJson(content)
        file.parentFile?.mkdirs()
        atomicWriter(tempFile, file, content)
        return restored
    }

    fun clearToEmpty() {
        runCatching { if (file.exists()) file.delete() }
        runCatching { if (backupFile.exists()) backupFile.delete() }
        runCatching { if (tempFile.exists()) tempFile.delete() }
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

        internal fun serializePersonalJson(presets: List<Preset>): String {
            val presetsObj = JSONObject()
            PresetFeature.entries.forEach { feature ->
                val list = presets.filter { it.feature == feature }
                if (list.isNotEmpty()) {
                    val arr = JSONArray()
                    list.forEach { preset ->
                        arr.put(serializePreset(preset))
                    }
                    presetsObj.put(feature.canonicalKey, arr)
                }
            }
            return JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("presets", presetsObj)
            }.toString(2)
        }

        private fun serializePreset(preset: Preset): JSONObject = JSONObject().apply {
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

        internal fun parsePersonalJson(raw: String): List<Preset> {
            val root = JSONObject(raw)
            val version = root.optInt("schemaVersion", -1)
            require(version in 1..SCHEMA_VERSION) {
                "Unsupported personal presets schemaVersion: $version"
            }
            val presetsObj = root.optJSONObject("presets") ?: return emptyList()
            val result = mutableListOf<Preset>()
            val keys = presetsObj.keys()
            while (keys.hasNext()) {
                val featureKey = keys.next()
                val feature = PresetFeature.fromKey(featureKey) ?: continue
                val arr = presetsObj.optJSONArray(featureKey) ?: continue
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    parsePreset(feature, item)?.let { preset ->
                        PresetValidator.validate(preset).getOrNull()?.let { result.add(it) }
                    }
                }
            }
            return result
        }

        private fun parsePreset(feature: PresetFeature, obj: JSONObject): Preset? {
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
                PresetFeature.DIG -> DigPresetConfig(
                    server = obj.optString("server", ""),
                    fqdn = obj.optString("fqdn", ""),
                )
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
                PresetFeature.TRACEROUTE -> TraceroutePresetConfig(
                    target = obj.optString("target", ""),
                )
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
                                val hVal = entry.optString("value", "").trim()
                                if (hName.isNotEmpty()) add(hName to hVal)
                            }
                        } else if (headersObj != null) {
                            val hKeys = headersObj.keys()
                            while (hKeys.hasNext()) {
                                val hName = hKeys.next().trim()
                                if (hName.isNotEmpty()) add(hName to headersObj.optString(hName, "").trim())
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
