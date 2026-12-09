package io.github.mobilutils.ntp_dig_ping_more.presets

import android.content.Context
import io.github.mobilutils.ntp_dig_ping_more.CurlResolveRule
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.PortSpecParseResult
import io.github.mobilutils.ntp_dig_ping_more.PortSpecParser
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
import org.json.JSONArray
import org.json.JSONObject

data class MdmPresetDiff(
    val added: Int = 0,
    val updated: Int = 0,
    val removed: Int = 0,
    val timestampMillis: Long = 0L,
)

data class MdmPresetDiagnostics(
    val managedCount: Int = 0,
    val schemaVersion: Int? = null,
    val lastAppliedTimestamp: Long? = null,
    val lastParseError: String? = null,
    val lastDiff: MdmPresetDiff? = null,
)

sealed interface ManagedPresetParseResult {
    data class Success(
        val presets: List<Preset>,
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
            val removed = lastValidPresets.size
            lastValidPresets = emptyList()
            presetRepository.replaceManagedPresets(emptyList())
            val now = if (removed > 0) clockMillis() else _diagnostics.value.lastAppliedTimestamp
            val diff = if (removed > 0) MdmPresetDiff(removed = removed, timestampMillis = now ?: 0L) else null
            _diagnostics.value = MdmPresetDiagnostics(
                managedCount = 0,
                schemaVersion = null,
                lastAppliedTimestamp = now,
                lastParseError = null,
                lastDiff = diff,
            )
            if (removed > 0) {
                AppLogger.i(LogCategory.MDM, "Cleared $removed managed preset(s) (presets_json empty/removed)")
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
                val diff = computeDiff(lastValidPresets, parsed.presets, clockMillis())
                lastValidPresets = parsed.presets
                presetRepository.replaceManagedPresets(parsed.presets)
                _diagnostics.value = MdmPresetDiagnostics(
                    managedCount = parsed.presets.size,
                    schemaVersion = parsed.schemaVersion,
                    lastAppliedTimestamp = diff.timestampMillis,
                    lastParseError = null,
                    lastDiff = diff,
                )
                AppLogger.i(
                    LogCategory.MDM,
                    "Applied ${parsed.presets.size} managed preset(s) (added=${diff.added}, updated=${diff.updated}, removed=${diff.removed})",
                )
            }
        }
    }

    fun close() {
        scope.cancel()
        managedConfigRepository.unregister()
    }

    companion object {
        const val SUPPORTED_SCHEMA_VERSION = 1

        @Volatile
        private var instance: ManagedPresetProvider? = null

        fun getInstance(context: Context): ManagedPresetProvider {
            val appContext = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: ManagedPresetProvider(
                    managedConfigRepository = ManagedConfigRepository(appContext),
                    presetRepository = PresetRepository.getInstance(appContext),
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
            previous: List<Preset>,
            next: List<Preset>,
            timestampMillis: Long,
        ): MdmPresetDiff {
            val prevMap = previous.associateBy { it.feature to it.id }
            val nextMap = next.associateBy { it.feature to it.id }
            var added = 0
            var updated = 0
            var removed = 0
            nextMap.forEach { (key, preset) ->
                val old = prevMap[key]
                if (old == null) {
                    added++
                } else if (old != preset) {
                    updated++
                }
            }
            prevMap.keys.forEach { key ->
                if (key !in nextMap) {
                    removed++
                }
            }
            return MdmPresetDiff(
                added = added,
                updated = updated,
                removed = removed,
                timestampMillis = timestampMillis,
            )
        }

        fun parsePayload(rawJson: String): ManagedPresetParseResult {
            val root = try {
                JSONObject(rawJson)
            } catch (e: Exception) {
                return ManagedPresetParseResult.Failure("presets_json: invalid JSON (${e.message})")
            }

            if (!root.has("schemaVersion") || root.isNull("schemaVersion")) {
                return ManagedPresetParseResult.Failure("schemaVersion: required integer")
            }
            val rawVersion = root.opt("schemaVersion")
            val schemaVersion = (rawVersion as? Number)?.toInt()?.takeIf { rawVersion !is Double && rawVersion !is Float }
                ?: return ManagedPresetParseResult.Failure("schemaVersion: must be an integer")
            if (schemaVersion !in 1..SUPPORTED_SCHEMA_VERSION) {
                return ManagedPresetParseResult.Failure(
                    "schemaVersion: unsupported version $schemaVersion (update the app)"
                )
            }

            val warnings = mutableListOf<String>()
            val knownTopKeys = setOf("\$schema", "schemaVersion", "presets", "environments")
            val topKeys = root.keys()
            while (topKeys.hasNext()) {
                val key = topKeys.next()
                if (key !in knownTopKeys) {
                    warnings.add("Unknown top-level field '$key'")
                }
            }

            if (!root.has("presets") || root.isNull("presets")) {
                return ManagedPresetParseResult.Failure("presets: required object")
            }
            val presetsObj = root.optJSONObject("presets")
                ?: return ManagedPresetParseResult.Failure("presets: expected object")

            val parsedPresets = mutableListOf<Preset>()
            val featureKeys = presetsObj.keys()
            while (featureKeys.hasNext()) {
                val featureKey = featureKeys.next()
                val feature = PresetFeature.fromKey(featureKey)
                if (feature == null) {
                    warnings.add("presets.$featureKey: unrecognized feature key")
                    continue
                }
                val arr = presetsObj.optJSONArray(featureKey)
                    ?: return ManagedPresetParseResult.Failure("presets.$featureKey: expected array")
                val seenIds = mutableSetOf<String>()

                for (i in 0 until arr.length()) {
                    val pathPrefix = "presets.$featureKey[$i]"
                    val item = arr.optJSONObject(i)
                        ?: return ManagedPresetParseResult.Failure("$pathPrefix: expected object")

                    val id = (item.opt("id") as? String)?.trim().orEmpty()
                    if (id.isEmpty()) {
                        return ManagedPresetParseResult.Failure("$pathPrefix.id: missing required id")
                    }
                    if (!PresetValidator.isValidId(id)) {
                        return ManagedPresetParseResult.Failure("$pathPrefix.id: invalid id '$id'")
                    }
                    if (!seenIds.add(id)) {
                        return ManagedPresetParseResult.Failure("$pathPrefix.id: duplicate id '$id'")
                    }

                    val name = (item.opt("name") as? String)?.trim().orEmpty()
                    if (name.isEmpty() || name.length > PresetValidator.MAX_NAME_LENGTH) {
                        return ManagedPresetParseResult.Failure(
                            "$pathPrefix.name: must be 1..${PresetValidator.MAX_NAME_LENGTH} characters"
                        )
                    }

                    val description = if (item.has("description") && !item.isNull("description")) {
                        val d = item.opt("description") as? String
                            ?: return ManagedPresetParseResult.Failure("$pathPrefix.description: expected string")
                        val trimmed = d.trim()
                        if (trimmed.length > PresetValidator.MAX_DESCRIPTION_LENGTH) {
                            return ManagedPresetParseResult.Failure(
                                "$pathPrefix.description: exceeds ${PresetValidator.MAX_DESCRIPTION_LENGTH} characters"
                            )
                        }
                        trimmed.ifEmpty { null }
                    } else null

                    val tags = if (item.has("tags") && !item.isNull("tags")) {
                        val tagsArr = item.optJSONArray("tags")
                            ?: return ManagedPresetParseResult.Failure("$pathPrefix.tags: expected array")
                        if (tagsArr.length() > PresetValidator.MAX_TAGS) {
                            return ManagedPresetParseResult.Failure(
                                "$pathPrefix.tags: exceeds max ${PresetValidator.MAX_TAGS} tags"
                            )
                        }
                        buildList {
                            for (tIdx in 0 until tagsArr.length()) {
                                val t = (tagsArr.opt(tIdx) as? String)?.trim()
                                    ?: return ManagedPresetParseResult.Failure("$pathPrefix.tags[$tIdx]: expected string")
                                if (t.length > PresetValidator.MAX_TAG_LENGTH) {
                                    return ManagedPresetParseResult.Failure(
                                        "$pathPrefix.tags[$tIdx]: exceeds ${PresetValidator.MAX_TAG_LENGTH} characters"
                                    )
                                }
                                if (t.isNotEmpty() && t !in this) add(t)
                            }
                        }
                    } else emptyList()

                    val exportable = if (item.has("exportable") && !item.isNull("exportable")) {
                        item.opt("exportable") as? Boolean
                            ?: return ManagedPresetParseResult.Failure("$pathPrefix.exportable: expected boolean")
                    } else true

                    val ipv6 = if (item.has("ipv6") && !item.isNull("ipv6")) {
                        val b = item.opt("ipv6") as? Boolean
                            ?: return ManagedPresetParseResult.Failure("$pathPrefix.ipv6: expected boolean")
                        if (feature.supportsIpv6Override) b else null
                    } else null

                    val configResult = parseFeatureConfiguration(feature, item, pathPrefix, warnings)
                    val configuration = configResult.getOrElse { err ->
                        return ManagedPresetParseResult.Failure(err.message ?: "$pathPrefix: invalid configuration")
                    }

                    val preset = Preset(
                        id = id,
                        name = name,
                        feature = feature,
                        source = PresetSource.MDM,
                        configuration = configuration,
                        ipv6 = ipv6,
                        description = description,
                        tags = tags,
                        exportable = exportable,
                    )
                    val validated = PresetValidator.validate(preset).getOrElse { err ->
                        return ManagedPresetParseResult.Failure("$pathPrefix: ${err.message}")
                    }
                    parsedPresets.add(validated)
                }
            }

            return ManagedPresetParseResult.Success(
                presets = parsedPresets,
                schemaVersion = schemaVersion,
                warnings = warnings,
            )
        }

        private fun parseFeatureConfiguration(
            feature: PresetFeature,
            item: JSONObject,
            pathPrefix: String,
            warnings: MutableList<String>,
        ): Result<PresetConfiguration> {
            val commonKeys = setOf("id", "name", "description", "tags", "exportable", "ipv6", "source")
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
                    specificKnownKeys = setOf("server", "fqdn")
                    val server = parseHostField(item, "server", "$pathPrefix.server", required = false)
                        .getOrElse { return Result.failure(it) }
                    val fqdn = parseHostField(item, "fqdn", "$pathPrefix.fqdn", required = true)
                        .getOrElse { return Result.failure(it) }
                    DigPresetConfig(server = server, fqdn = fqdn)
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
                    specificKnownKeys = setOf("target", "host")
                    val keyName = if (item.has("target")) "target" else "host"
                    val target = parseHostField(item, keyName, "$pathPrefix.target", required = true)
                        .getOrElse { return Result.failure(it) }
                    TraceroutePresetConfig(target = target)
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
                    val target = (item.opt("target") as? String)?.trim().orEmpty()
                    if (target.isEmpty() || target.any { it.isWhitespace() }) {
                        return Result.failure(IllegalArgumentException("$pathPrefix.target: invalid Curl target"))
                    }
                    val https = if (item.has("https") && !item.isNull("https")) {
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
}
