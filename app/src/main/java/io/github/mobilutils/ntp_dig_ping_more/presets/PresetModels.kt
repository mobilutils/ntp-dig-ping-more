package io.github.mobilutils.ntp_dig_ping_more.presets

import io.github.mobilutils.ntp_dig_ping_more.BulkCurlCommandParser
import io.github.mobilutils.ntp_dig_ping_more.CurlRepository
import io.github.mobilutils.ntp_dig_ping_more.CurlResolveRule
import io.github.mobilutils.ntp_dig_ping_more.DigRecordType
import io.github.mobilutils.ntp_dig_ping_more.HostValidationException
import io.github.mobilutils.ntp_dig_ping_more.HostValidator
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.PortSpecParseResult
import io.github.mobilutils.ntp_dig_ping_more.PortSpecParser
import io.github.mobilutils.ntp_dig_ping_more.ResolveTargetParseResult
import io.github.mobilutils.ntp_dig_ping_more.SensitiveHeaderHelper
import io.github.mobilutils.ntp_dig_ping_more.UiText
import java.security.SecureRandom

enum class PresetSource {
    MDM,
    LOCAL,
    IMPORTED,
}

enum class PresetFeature(
    val canonicalKey: String,
    val aliases: Set<String> = emptySet(),
) {
    NTP("ntp"),
    DIG("dig"),
    PING("ping"),
    PORT_SCANNER("port-scan", aliases = setOf("port_scanner", "portscan")),
    HTTPS_CERT("checkcert", aliases = setOf("https_cert", "httpscert")),
    CURL("curl"),
    TRACEROUTE("tracert", aliases = setOf("traceroute")),
    ;

    val supportsIpv6Override: Boolean
        get() = this != DIG

    companion object {
        fun fromKey(rawKey: String): PresetFeature? {
            val normalized = rawKey.trim().lowercase()
            return entries.firstOrNull { feature ->
                feature.canonicalKey == normalized || normalized in feature.aliases
            }
        }
    }
}

/**
 * Internal-only compound preset reference so a user-created [PresetSource.LOCAL]
 * or [PresetSource.IMPORTED] preset with the same ID as an [PresetSource.MDM]
 * preset is never confused. Never written to shared export JSON.
 */
data class PresetRef(
    val source: PresetSource,
    val id: String,
) {
    fun toStorageKey(): String = "${source.name}:$id"

    companion object {
        fun fromStorageKey(raw: String): PresetRef? {
            val sep = raw.indexOf(':')
            if (sep <= 0 || sep >= raw.lastIndex) return null
            val source = runCatching { PresetSource.valueOf(raw.substring(0, sep)) }.getOrNull() ?: return null
            val id = raw.substring(sep + 1)
            if (!PresetValidator.isValidId(id)) return null
            return PresetRef(source = source, id = id)
        }
    }
}

enum class CurlOption {
    VERBOSE,
    HEAD,
    INCLUDE_HEADERS,
    FOLLOW_REDIRECTS,
    INSECURE,
    TIMING,
    COMPRESSED,
}

sealed interface PresetConfiguration {
    val feature: PresetFeature

    fun targetPreview(): String

    fun suggestedName(): String

    fun matchesNormalized(other: PresetConfiguration): Boolean
}

data class NtpPresetConfig(
    val server: String,
    val port: Int = 123,
) : PresetConfiguration {
    override val feature: PresetFeature = PresetFeature.NTP

    override fun targetPreview(): String {
        val cleanServer = server.trim()
        return if (port == 123) cleanServer else "$cleanServer:$port"
    }

    override fun suggestedName(): String = targetPreview()

    override fun matchesNormalized(other: PresetConfiguration): Boolean =
        other is NtpPresetConfig &&
            server.trim() == other.server.trim() &&
            port == other.port
}

data class DigPresetConfig(
    val server: String = "",
    val fqdn: String,
    val recordTypes: List<DigRecordType> = DigRecordType.DEFAULT_SELECTION,
) : PresetConfiguration {
    override val feature: PresetFeature = PresetFeature.DIG

    override fun targetPreview(): String {
        val cleanServer = server.trim()
        val cleanFqdn = fqdn.trim()
        val base = if (cleanServer.isNotEmpty()) "@$cleanServer $cleanFqdn" else cleanFqdn
        val canonicalTypes = DigRecordType.canonicalOrder(recordTypes)
        return if (canonicalTypes == DigRecordType.DEFAULT_SELECTION) {
            base
        } else {
            "$base [${canonicalTypes.joinToString(",") { it.displayName }}]"
        }
    }

    override fun suggestedName(): String {
        val cleanFqdn = fqdn.trim()
        val cleanServer = server.trim()
        val base = if (cleanServer.isNotEmpty()) "$cleanFqdn @$cleanServer" else cleanFqdn
        val canonicalTypes = DigRecordType.canonicalOrder(recordTypes)
        return if (canonicalTypes == DigRecordType.DEFAULT_SELECTION) {
            base
        } else {
            "$base (${canonicalTypes.joinToString(",") { it.displayName }})"
        }
    }

    override fun matchesNormalized(other: PresetConfiguration): Boolean =
        other is DigPresetConfig &&
            server.trim() == other.server.trim() &&
            fqdn.trim() == other.fqdn.trim() &&
            DigRecordType.canonicalOrder(recordTypes) == DigRecordType.canonicalOrder(other.recordTypes)
}

data class PingPresetConfig(
    val host: String,
) : PresetConfiguration {
    override val feature: PresetFeature = PresetFeature.PING

    override fun targetPreview(): String = host.trim()

    override fun suggestedName(): String = host.trim()

    override fun matchesNormalized(other: PresetConfiguration): Boolean =
        other is PingPresetConfig &&
            host.trim() == other.host.trim()
}

data class PortScanPresetConfig(
    val host: String,
    val ports: String = "1-1024",
    val protocol: PortScannerProtocol = PortScannerProtocol.TCP,
) : PresetConfiguration {
    override val feature: PresetFeature = PresetFeature.PORT_SCANNER

    private fun normalizedPorts(): String {
        val trimmed = ports.trim()
        return when (val parsed = PortSpecParser.parse(trimmed)) {
            is PortSpecParseResult.Valid -> parsed.canonicalSpec
            is PortSpecParseResult.Invalid -> trimmed
        }
    }

    override fun targetPreview(): String = "${host.trim()} · ${normalizedPorts()} (${protocol.name})"

    override fun suggestedName(): String = "${host.trim()} (${normalizedPorts()})"

    override fun matchesNormalized(other: PresetConfiguration): Boolean =
        other is PortScanPresetConfig &&
            host.trim() == other.host.trim() &&
            normalizedPorts() == other.normalizedPorts() &&
            protocol == other.protocol
}

data class HttpsCertPresetConfig(
    val host: String,
    val port: Int = 443,
) : PresetConfiguration {
    override val feature: PresetFeature = PresetFeature.HTTPS_CERT

    override fun targetPreview(): String {
        val cleanHost = host.trim()
        return if (port == 443) cleanHost else "$cleanHost:$port"
    }

    override fun suggestedName(): String = targetPreview()

    override fun matchesNormalized(other: PresetConfiguration): Boolean =
        other is HttpsCertPresetConfig &&
            host.trim() == other.host.trim() &&
            port == other.port
}

data class TraceroutePresetConfig(
    val target: String,
    val maxHops: Int? = null,
) : PresetConfiguration {
    override val feature: PresetFeature = PresetFeature.TRACEROUTE

    fun normalizedMaxHops(): Int? = maxHops?.takeIf { it != DEFAULT_MAX_HOPS }

    override fun targetPreview(): String {
        val clean = target.trim()
        val hops = normalizedMaxHops()
        return if (hops == null) clean else "$clean · -m $hops"
    }

    override fun suggestedName(): String {
        val clean = target.trim()
        val hops = normalizedMaxHops()
        return if (hops == null) clean else "$clean (-m $hops)"
    }

    override fun matchesNormalized(other: PresetConfiguration): Boolean =
        other is TraceroutePresetConfig &&
            target.trim() == other.target.trim() &&
            normalizedMaxHops() == other.normalizedMaxHops()

    companion object {
        const val MIN_MAX_HOPS = 1
        const val MAX_MAX_HOPS = 255
        const val DEFAULT_MAX_HOPS = 30
    }
}

data class CurlPresetConfig(
    val target: String,
    val https: Boolean = true,
    val options: Set<CurlOption> = emptySet(),
    val resolveTargetMode: Boolean = false,
    val resolveRules: List<String> = emptyList(),
    val headers: List<Pair<String, String>> = emptyList(),
    val userAgent: String? = null,
) : PresetConfiguration {
    override val feature: PresetFeature = PresetFeature.CURL

    val hasInsecureFlag: Boolean
        get() = CurlOption.INSECURE in options

    val hasSensitiveHeaders: Boolean
        get() = headers.any { (name, _) -> SensitiveHeaderHelper.isSensitiveHeaderName(name) }

    private fun normalizedTarget(): String =
        target.trim().replaceFirst(Regex("^(?i)https?://"), "")

    private fun normalizedHeaders(): List<Pair<String, String>> =
        headers.mapNotNull { (name, value) ->
            val cleanName = name.trim()
            if (cleanName.isEmpty()) null else cleanName to value.trim()
        }

    private fun normalizedRules(): List<String> =
        resolveRules.map { it.trim() }.filter { it.isNotEmpty() }

    private fun normalizedUserAgent(): String? =
        userAgent?.trim()?.ifEmpty { null }

    override fun targetPreview(): String {
        val scheme = if (https) "https://" else "http://"
        val clean = normalizedTarget()
        return "$scheme$clean"
    }

    override fun suggestedName(): String = normalizedTarget().ifBlank { "curl" }

    private fun canonicalTargetAndRules(): Pair<String, List<String>>? {
        val cleanTarget = normalizedTarget()
        if (!resolveTargetMode) return cleanTarget to normalizedRules()
        val parsed = CurlRepository.parseResolveTarget(cleanTarget) as? ResolveTargetParseResult.Success
            ?: return null
        val urlTarget = parsed.toTargetUrlString(defaultHttps = https, includeScheme = false)
        val mergedRules = (listOf(parsed.rule.toCliSpec()) + normalizedRules()).distinct()
        return urlTarget to mergedRules
    }

    override fun matchesNormalized(other: PresetConfiguration): Boolean {
        if (other !is CurlPresetConfig) return false
        if (https != other.https ||
            options != other.options ||
            normalizedHeaders() != other.normalizedHeaders() ||
            normalizedUserAgent() != other.normalizedUserAgent()
        ) {
            return false
        }
        val selfCanonical = canonicalTargetAndRules()
        val otherCanonical = other.canonicalTargetAndRules()
        if (selfCanonical != null && otherCanonical != null) {
            return selfCanonical == otherCanonical
        }
        return resolveTargetMode == other.resolveTargetMode &&
            normalizedTarget() == other.normalizedTarget() &&
            normalizedRules() == other.normalizedRules()
    }
}

data class Preset(
    val id: String,
    val name: String,
    val feature: PresetFeature,
    val source: PresetSource,
    val configuration: PresetConfiguration,
    val ipv6: Boolean? = null,
    val description: String? = null,
    val tags: List<String> = emptyList(),
    val exportable: Boolean = true,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
) {
    val isProtected: Boolean
        get() = source == PresetSource.MDM

    val ref: PresetRef
        get() = PresetRef(source = source, id = id)
}

/**
 * Named cross-tool Environment / Site Profile grouping at most one preset ID per tool feature.
 */
data class PresetEnvironment(
    val id: String,
    val name: String,
    val description: String? = null,
    val selections: Map<PresetFeature, String> = emptyMap(),
    val source: PresetSource = PresetSource.LOCAL,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
) {
    val isProtected: Boolean
        get() = source == PresetSource.MDM

    val ref: PresetRef
        get() = PresetRef(source = source, id = id)
}

enum class EnvironmentOverrideReason {
    SWITCHED_PRESET,
    MODIFIED_FIELDS,
    MISSING_REFERENCE,
}

data class EnvironmentOverride(
    val feature: PresetFeature,
    val expectedPresetId: String,
    val expectedPreset: Preset?,
    val actualPreset: Preset?,
    val reason: EnvironmentOverrideReason,
)

/**
 * Single step in an ordered [PresetWorkflow].
 */
sealed interface WorkflowStep {
    val label: String?

    data class PresetCommand(
        val feature: PresetFeature,
        val presetId: String,
        override val label: String? = null,
        val extraArgs: String? = null,
    ) : WorkflowStep

    data class Sleep(
        val seconds: Int,
        override val label: String? = null,
    ) : WorkflowStep

    data class Comment(
        val text: String,
        override val label: String? = null,
    ) : WorkflowStep
}

/**
 * Named ordered multi-tool diagnostic workflow referencing presets by ID (plus optional Sleep/Comment steps).
 */
data class PresetWorkflow(
    val id: String,
    val name: String,
    val description: String? = null,
    val tags: List<String> = emptyList(),
    val steps: List<WorkflowStep> = emptyList(),
    val source: PresetSource = PresetSource.LOCAL,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
) {
    val isProtected: Boolean
        get() = source == PresetSource.MDM

    val ref: PresetRef
        get() = PresetRef(source = source, id = id)

    fun referencedPresetPairs(): Set<Pair<PresetFeature, String>> =
        steps.filterIsInstance<WorkflowStep.PresetCommand>()
            .mapTo(linkedSetOf()) { it.feature to it.presetId }
}

data class MissingWorkflowRef(
    val stepIndex: Int,
    val feature: PresetFeature,
    val presetId: String,
)

data class PresetCatalog(
    val presets: List<Preset> = emptyList(),
    val selections: Map<PresetFeature, PresetRef> = emptyMap(),
    val pinned: Set<PresetRef> = emptySet(),
    val recentOrder: List<PresetRef> = emptyList(),
    val removedMdmNotices: Map<PresetFeature, String> = emptyMap(),
    val environments: List<PresetEnvironment> = emptyList(),
    val activeEnvironment: PresetRef? = null,
    val dirtyFeatures: Set<PresetFeature> = emptySet(),
    val featureReapplyVersions: Map<PresetFeature, Long> = emptyMap(),
    val workflows: List<PresetWorkflow> = emptyList(),
) {
    fun forFeature(feature: PresetFeature): List<Preset> =
        presets.filter { it.feature == feature }

    fun find(ref: PresetRef?): Preset? =
        if (ref == null) null else presets.firstOrNull { it.source == ref.source && it.id == ref.id }

    fun selectedPreset(feature: PresetFeature): Preset? =
        find(selections[feature])?.takeIf { it.feature == feature }

    fun findEnvironment(ref: PresetRef?): PresetEnvironment? =
        if (ref == null) null else environments.firstOrNull { it.source == ref.source && it.id == ref.id }

    fun findWorkflow(ref: PresetRef?): PresetWorkflow? =
        if (ref == null) null else workflows.firstOrNull { it.source == ref.source && it.id == ref.id }

    val selectedEnvironment: PresetEnvironment?
        get() = findEnvironment(activeEnvironment)

    /**
     * Resolves a preset ID for [feature] deterministically by source priority:
     * MDM -> LOCAL -> IMPORTED. Returns null if no matching preset exists (no silent substitution).
     */
    fun resolvePresetById(feature: PresetFeature, presetId: String): Preset? {
        val candidates = presets.filter { it.feature == feature && it.id == presetId }
        if (candidates.isEmpty()) return null
        return candidates.firstOrNull { it.source == PresetSource.MDM }
            ?: candidates.firstOrNull { it.source == PresetSource.LOCAL }
            ?: candidates.firstOrNull { it.source == PresetSource.IMPORTED }
    }

    /**
     * Resolves an environment's preset ID deterministically by source priority:
     * MDM -> LOCAL -> IMPORTED. Returns null if no matching preset exists (no silent substitution).
     */
    fun resolvePresetForEnvironment(feature: PresetFeature, presetId: String): Preset? =
        resolvePresetById(feature, presetId)

    fun missingEnvironmentReferences(env: PresetEnvironment): Map<PresetFeature, String> =
        env.selections.filter { (feature, presetId) ->
            resolvePresetById(feature, presetId) == null
        }

    fun missingWorkflowReferences(workflow: PresetWorkflow): List<MissingWorkflowRef> =
        workflow.steps.mapIndexedNotNull { index, step ->
            if (step is WorkflowStep.PresetCommand && resolvePresetById(step.feature, step.presetId) == null) {
                MissingWorkflowRef(stepIndex = index, feature = step.feature, presetId = step.presetId)
            } else {
                null
            }
        }

    fun environmentOverrides(env: PresetEnvironment? = selectedEnvironment): List<EnvironmentOverride> {
        if (env == null) return emptyList()
        val overrides = mutableListOf<EnvironmentOverride>()
        env.selections.forEach { (feature, expectedId) ->
            val expectedPreset = resolvePresetForEnvironment(feature, expectedId)
            val actualPreset = selectedPreset(feature)
            if (expectedPreset == null) {
                overrides.add(
                    EnvironmentOverride(
                        feature = feature,
                        expectedPresetId = expectedId,
                        expectedPreset = null,
                        actualPreset = actualPreset,
                        reason = EnvironmentOverrideReason.MISSING_REFERENCE,
                    )
                )
            } else if (actualPreset == null || actualPreset.id != expectedId || actualPreset.ref != expectedPreset.ref) {
                overrides.add(
                    EnvironmentOverride(
                        feature = feature,
                        expectedPresetId = expectedId,
                        expectedPreset = expectedPreset,
                        actualPreset = actualPreset,
                        reason = EnvironmentOverrideReason.SWITCHED_PRESET,
                    )
                )
            } else if (feature in dirtyFeatures) {
                overrides.add(
                    EnvironmentOverride(
                        feature = feature,
                        expectedPresetId = expectedId,
                        expectedPreset = expectedPreset,
                        actualPreset = actualPreset,
                        reason = EnvironmentOverrideReason.MODIFIED_FIELDS,
                    )
                )
            }
        }
        return overrides.sortedBy { it.feature.ordinal }
    }

    fun nonMissingEnvironmentOverrides(env: PresetEnvironment? = selectedEnvironment): List<EnvironmentOverride> =
        environmentOverrides(env).filter { it.reason != EnvironmentOverrideReason.MISSING_REFERENCE }

    /**
     * Orders presets for the compact horizontal chip bar:
     * 1. Pinned presets for [feature] (recent order first, then name)
     * 2. Currently selected preset (if not already pinned) so active / Modified state is visible
     * 3. Unpinned recent presets in [recentOrder]
     * 4. Remaining presets for [feature] (name order)
     */
    fun orderedChipsForFeature(feature: PresetFeature): List<Preset> {
        val featurePresets = forFeature(feature)
        if (featurePresets.isEmpty()) return emptyList()

        val recentIndex = recentOrder.withIndex().associate { (idx, ref) -> ref to idx }
        val activeRef = selections[feature]

        return featurePresets.sortedWith(
            compareBy<Preset>(
                { it.ref !in pinned && it.ref != activeRef },
                { it.ref !in pinned },
                { recentIndex[it.ref] ?: Int.MAX_VALUE },
                { it.name.lowercase() },
            )
        )
    }

    fun hasMatchingPreset(feature: PresetFeature, candidate: PresetConfiguration): Boolean =
        presets.any { it.feature == feature && it.configuration.matchesNormalized(candidate) }
}

object PresetIdGenerator {
    private const val BASE32_ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"
    private const val GENERATED_LENGTH = 8
    private val random = SecureRandom()

    fun generate(existingIds: Set<String> = emptySet()): String =
        generateWithPrefix(prefix = "p", existingIds = existingIds)

    fun generateEnvironment(existingIds: Set<String> = emptySet()): String =
        generateWithPrefix(prefix = "env", existingIds = existingIds)

    fun generateWorkflow(existingIds: Set<String> = emptySet()): String =
        generateWithPrefix(prefix = "wf", existingIds = existingIds)

    private fun generateWithPrefix(prefix: String, existingIds: Set<String>): String {
        repeat(64) {
            val suffix = buildString(GENERATED_LENGTH) {
                repeat(GENERATED_LENGTH) {
                    append(BASE32_ALPHABET[random.nextInt(BASE32_ALPHABET.length)])
                }
            }
            val candidate = "$prefix-$suffix"
            if (candidate !in existingIds) return candidate
        }
        error("Unable to generate unique $prefix ID")
    }
}

object PresetValidator {
    const val MAX_NAME_LENGTH = 80
    const val MAX_DESCRIPTION_LENGTH = 280
    const val MAX_TAGS = 10
    const val MAX_TAG_LENGTH = 24
    const val MAX_WORKFLOW_STEPS = 200
    const val MIN_SLEEP_SECONDS = 1
    const val MAX_SLEEP_SECONDS = 3600
    const val MAX_WORKFLOW_ARGS_LENGTH = 240
    const val MAX_COMMENT_LENGTH = 280
    val ID_REGEX = Regex("^[A-Za-z0-9._-]{1,64}$")

    fun isValidId(id: String): Boolean = ID_REGEX.matches(id)

    fun normalizeTags(rawTags: List<String>): List<String> =
        rawTags.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.take(MAX_TAG_LENGTH) }
            .distinct()
            .take(MAX_TAGS)
            .toList()

    fun parseTagsInput(raw: String): List<String> =
        normalizeTags(raw.split(','))

    fun errorToUiText(err: Throwable, fallback: String): UiText =
        (err as? HostValidationException)?.let(HostValidator::toUiText)
            ?: UiText.Plain(err.message ?: fallback)

    fun validate(preset: Preset): Result<Preset> {
        if (!isValidId(preset.id)) {
            return Result.failure(IllegalArgumentException("Invalid preset id: ${preset.id}"))
        }
        val cleanName = preset.name.trim()
        if (cleanName.isEmpty() || cleanName.length > MAX_NAME_LENGTH) {
            return Result.failure(IllegalArgumentException("Preset name must be 1..$MAX_NAME_LENGTH characters"))
        }
        if (preset.configuration.feature != preset.feature) {
            return Result.failure(IllegalArgumentException("Configuration feature mismatch"))
        }
        val cleanDesc = preset.description?.trim()?.ifEmpty { null }
        if (cleanDesc != null && cleanDesc.length > MAX_DESCRIPTION_LENGTH) {
            return Result.failure(IllegalArgumentException("Description must be at most $MAX_DESCRIPTION_LENGTH characters"))
        }
        val normalizedTags = normalizeTags(preset.tags)
        val cleanIpv6 = if (preset.feature.supportsIpv6Override) preset.ipv6 else null

        val cleanConfig = when (val cfg = preset.configuration) {
            is NtpPresetConfig -> {
                if (cfg.server.isBlank() || cfg.port !in 1..65535) {
                    return Result.failure(IllegalArgumentException("Invalid NTP configuration"))
                }
                val cleanServer = HostValidator.validateTargetHost(cfg.server).getOrElse {
                    return Result.failure(it)
                }
                cfg.copy(server = cleanServer)
            }
            is DigPresetConfig -> {
                if (cfg.fqdn.isBlank()) {
                    return Result.failure(IllegalArgumentException("DIG FQDN must not be blank"))
                }
                val cleanFqdn = HostValidator.validateTargetHost(cfg.fqdn).getOrElse {
                    return Result.failure(it)
                }
                val cleanServer = if (cfg.server.isBlank()) {
                    ""
                } else {
                    HostValidator.validateDnsServerHost(cfg.server).getOrElse {
                        return Result.failure(it)
                    }
                }
                if (cfg.recordTypes.isEmpty()) {
                    return Result.failure(IllegalArgumentException("DIG recordTypes must not be empty"))
                }
                cfg.copy(
                    server = cleanServer,
                    fqdn = cleanFqdn,
                    recordTypes = DigRecordType.canonicalOrder(cfg.recordTypes),
                )
            }
            is PingPresetConfig -> {
                if (cfg.host.isBlank()) {
                    return Result.failure(IllegalArgumentException("Ping host must not be blank"))
                }
                val cleanHost = HostValidator.validateTargetHost(cfg.host).getOrElse {
                    return Result.failure(it)
                }
                cfg.copy(host = cleanHost)
            }
            is PortScanPresetConfig -> {
                if (cfg.host.isBlank()) {
                    return Result.failure(IllegalArgumentException("Port scanner host must not be blank"))
                }
                val cleanHost = HostValidator.validateTargetHost(cfg.host).getOrElse {
                    return Result.failure(it)
                }
                val parsed = PortSpecParser.parse(cfg.ports.trim())
                if (parsed !is PortSpecParseResult.Valid) {
                    return Result.failure(IllegalArgumentException("Invalid port specification: ${cfg.ports}"))
                }
                cfg.copy(host = cleanHost, ports = parsed.canonicalSpec)
            }
            is HttpsCertPresetConfig -> {
                if (cfg.host.isBlank() || cfg.port !in 1..65535) {
                    return Result.failure(IllegalArgumentException("Invalid HTTPS cert configuration"))
                }
                val cleanHost = HostValidator.validateTargetHost(cfg.host).getOrElse {
                    return Result.failure(it)
                }
                cfg.copy(host = cleanHost)
            }
            is TraceroutePresetConfig -> {
                if (cfg.target.isBlank()) {
                    return Result.failure(IllegalArgumentException("Traceroute target must not be blank"))
                }
                val cleanTarget = HostValidator.validateTargetHost(cfg.target).getOrElse {
                    return Result.failure(it)
                }
                val rawHops = cfg.maxHops
                if (rawHops != null && rawHops !in TraceroutePresetConfig.MIN_MAX_HOPS..TraceroutePresetConfig.MAX_MAX_HOPS) {
                    return Result.failure(
                        IllegalArgumentException(
                            "Traceroute maxHops must be ${TraceroutePresetConfig.MIN_MAX_HOPS}..${TraceroutePresetConfig.MAX_MAX_HOPS}"
                        )
                    )
                }
                cfg.copy(target = cleanTarget, maxHops = cfg.normalizedMaxHops())
            }
            is CurlPresetConfig -> {
                if (cfg.target.any { HostValidator.isControlChar(it) }) {
                    return Result.failure(
                        IllegalArgumentException("Curl target must not contain control characters")
                    )
                }
                val cleanTarget = cfg.target.trim().replaceFirst(Regex("^(?i)https?://"), "")
                if (cleanTarget.isEmpty()) {
                    return Result.failure(IllegalArgumentException("Curl target must not be blank"))
                }
                if (cfg.resolveTargetMode) {
                    val parsedResolve = CurlRepository.parseResolveTarget(cfg.target)
                    if (parsedResolve !is ResolveTargetParseResult.Success) {
                        return Result.failure(
                            IllegalArgumentException("Invalid Curl --resolve target (expected host[:/path]:port:ip[,ip2]): $cleanTarget")
                        )
                    }
                    HostValidator.validateTargetHost(parsedResolve.host).getOrElse {
                        return Result.failure(it)
                    }
                    if (parsedResolve.path.any { it.isWhitespace() || HostValidator.isControlChar(it) }) {
                        return Result.failure(
                            IllegalArgumentException("Curl request path must not contain whitespace or control characters")
                        )
                    }
                } else {
                    val parsedTarget = runCatching { CurlRepository.parseTarget(cfg.target) }.getOrElse { err ->
                        return Result.failure(
                            err as? HostValidationException
                                ?: IllegalArgumentException(err.message ?: "Invalid Curl target: $cleanTarget")
                        )
                    }
                    HostValidator.validateTargetHost(parsedTarget.host).getOrElse {
                        return Result.failure(it)
                    }
                    if (parsedTarget.path.any { it.isWhitespace() || HostValidator.isControlChar(it) }) {
                        return Result.failure(
                            IllegalArgumentException("Curl request path must not contain whitespace or control characters")
                        )
                    }
                }
                val cleanRules = cfg.resolveRules.map { it.trim() }.filter { it.isNotEmpty() }
                for (ruleSpec in cleanRules) {
                    val parsedRule = runCatching { CurlResolveRule.parse(ruleSpec) }.getOrElse { err ->
                        return Result.failure(
                            err as? HostValidationException
                                ?: IllegalArgumentException(err.message ?: "Invalid --resolve rule: $ruleSpec")
                        )
                    }
                    if (parsedRule.host != "*") {
                        HostValidator.validateTargetHost(parsedRule.host).getOrElse {
                            return Result.failure(it)
                        }
                    }
                }
                cfg.copy(
                    target = cleanTarget,
                    resolveRules = cleanRules,
                    headers = cfg.headers.mapNotNull { (k, v) ->
                        val cleanK = k.trim()
                        if (cleanK.isEmpty()) null else cleanK to v.trim()
                    },
                    userAgent = cfg.userAgent?.trim()?.ifEmpty { null },
                )
            }
        }

        return Result.success(
            preset.copy(
                name = cleanName,
                configuration = cleanConfig,
                ipv6 = cleanIpv6,
                description = cleanDesc,
                tags = normalizedTags,
            )
        )
    }

    fun validateEnvironment(environment: PresetEnvironment): Result<PresetEnvironment> {
        if (!isValidId(environment.id)) {
            return Result.failure(IllegalArgumentException("Invalid environment id: ${environment.id}"))
        }
        val cleanName = environment.name.trim()
        if (cleanName.isEmpty() || cleanName.length > MAX_NAME_LENGTH) {
            return Result.failure(IllegalArgumentException("Environment name must be 1..$MAX_NAME_LENGTH characters"))
        }
        val cleanDesc = environment.description?.trim()?.ifEmpty { null }
        if (cleanDesc != null && cleanDesc.length > MAX_DESCRIPTION_LENGTH) {
            return Result.failure(IllegalArgumentException("Description must be at most $MAX_DESCRIPTION_LENGTH characters"))
        }
        val cleanSelections = linkedMapOf<PresetFeature, String>()
        PresetFeature.entries.forEach { feature ->
            val rawId = environment.selections[feature]?.trim()
            if (!rawId.isNullOrEmpty()) {
                if (!isValidId(rawId)) {
                    return Result.failure(
                        IllegalArgumentException("Invalid preset reference '$rawId' for ${feature.canonicalKey}")
                    )
                }
                cleanSelections[feature] = rawId
            }
        }
        if (cleanSelections.isEmpty()) {
            return Result.failure(IllegalArgumentException("Environment must assign at least one tool preset"))
        }
        return Result.success(
            environment.copy(
                name = cleanName,
                description = cleanDesc,
                selections = cleanSelections.toMap(),
            )
        )
    }

    fun validateWorkflow(workflow: PresetWorkflow): Result<PresetWorkflow> {
        if (!isValidId(workflow.id)) {
            return Result.failure(IllegalArgumentException("Invalid workflow id: ${workflow.id}"))
        }
        val cleanName = workflow.name.trim()
        if (cleanName.isEmpty() || cleanName.length > MAX_NAME_LENGTH) {
            return Result.failure(IllegalArgumentException("Workflow name must be 1..$MAX_NAME_LENGTH characters"))
        }
        val cleanDesc = workflow.description?.trim()?.ifEmpty { null }
        if (cleanDesc != null && cleanDesc.length > MAX_DESCRIPTION_LENGTH) {
            return Result.failure(IllegalArgumentException("Description must be at most $MAX_DESCRIPTION_LENGTH characters"))
        }
        val normalizedTags = normalizeTags(workflow.tags)
        if (workflow.steps.isEmpty() || workflow.steps.size > MAX_WORKFLOW_STEPS) {
            return Result.failure(
                IllegalArgumentException("Workflow must contain 1..$MAX_WORKFLOW_STEPS steps")
            )
        }
        val cleanSteps = mutableListOf<WorkflowStep>()
        workflow.steps.forEachIndexed { index, step ->
            val cleanLabel = step.label?.trim()?.ifEmpty { null }
            if (cleanLabel != null && cleanLabel.length > MAX_NAME_LENGTH) {
                return Result.failure(
                    IllegalArgumentException("Workflow step ${index + 1} label must be at most $MAX_NAME_LENGTH characters")
                )
            }
            when (step) {
                is WorkflowStep.PresetCommand -> {
                    val cleanPresetId = step.presetId.trim()
                    if (!isValidId(cleanPresetId)) {
                        return Result.failure(
                            IllegalArgumentException("Workflow step ${index + 1}: invalid preset id '$cleanPresetId'")
                        )
                    }
                    val cleanArgs = step.extraArgs?.trim()?.ifEmpty { null }
                    if (cleanArgs != null) {
                        if (cleanArgs.contains('\n') || cleanArgs.contains('\r')) {
                            return Result.failure(
                                IllegalArgumentException("Workflow step ${index + 1}: extra arguments must be single-line")
                            )
                        }
                        if (cleanArgs.length > MAX_WORKFLOW_ARGS_LENGTH) {
                            return Result.failure(
                                IllegalArgumentException("Workflow step ${index + 1}: extra arguments exceed $MAX_WORKFLOW_ARGS_LENGTH characters")
                            )
                        }
                        val tokens = try {
                            BulkCurlCommandParser.tokenize(cleanArgs)
                        } catch (e: IllegalArgumentException) {
                            return Result.failure(
                                IllegalArgumentException("Workflow step ${index + 1}: ${e.message ?: "invalid quoting in extra arguments"}")
                            )
                        }
                        if (tokens.any { it == "--preset" || it.startsWith("--preset=") }) {
                            return Result.failure(
                                IllegalArgumentException("Workflow step ${index + 1}: extra arguments must not include --preset")
                            )
                        }
                    }
                    cleanSteps.add(
                        WorkflowStep.PresetCommand(
                            feature = step.feature,
                            presetId = cleanPresetId,
                            label = cleanLabel,
                            extraArgs = cleanArgs,
                        )
                    )
                }
                is WorkflowStep.Sleep -> {
                    if (step.seconds !in MIN_SLEEP_SECONDS..MAX_SLEEP_SECONDS) {
                        return Result.failure(
                            IllegalArgumentException(
                                "Workflow step ${index + 1}: sleep must be $MIN_SLEEP_SECONDS..$MAX_SLEEP_SECONDS seconds"
                            )
                        )
                    }
                    cleanSteps.add(WorkflowStep.Sleep(seconds = step.seconds, label = cleanLabel))
                }
                is WorkflowStep.Comment -> {
                    val cleanText = step.text.trim()
                    if (cleanText.isEmpty() || cleanText.length > MAX_COMMENT_LENGTH) {
                        return Result.failure(
                            IllegalArgumentException(
                                "Workflow step ${index + 1}: comment text must be 1..$MAX_COMMENT_LENGTH characters"
                            )
                        )
                    }
                    if (cleanText.contains('\n') || cleanText.contains('\r')) {
                        return Result.failure(
                            IllegalArgumentException("Workflow step ${index + 1}: comment must be single-line")
                        )
                    }
                    cleanSteps.add(WorkflowStep.Comment(text = cleanText, label = cleanLabel))
                }
            }
        }
        return Result.success(
            workflow.copy(
                name = cleanName,
                description = cleanDesc,
                tags = normalizedTags,
                steps = cleanSteps.toList(),
            )
        )
    }
}
