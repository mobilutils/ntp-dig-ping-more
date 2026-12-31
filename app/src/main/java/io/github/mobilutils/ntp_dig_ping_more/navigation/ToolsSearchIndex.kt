package io.github.mobilutils.ntp_dig_ping_more.navigation

import android.content.Context
import androidx.annotation.StringRes
import io.github.mobilutils.ntp_dig_ping_more.BulkConfig
import io.github.mobilutils.ntp_dig_ping_more.DnsResolutionHelper
import io.github.mobilutils.ntp_dig_ping_more.HostValidator
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.presets.CompiledBulkLaunch
import java.net.Inet6Address
import java.text.Normalizer
import java.util.Locale

/** Destination anchors for settings/admin rows surfaced inside Tools Home search. */
enum class SettingsDestinationAnchor {
    CUSTOM_DNS,
    PROXY_PAC,
    IP_VERSION,
    TIMEOUTS,
    PRESETS_ENVIRONMENTS,
    APP_LOGS,
    BULK_ACTIONS,
    LANGUAGE,
}

data class ToolSearchCatalogEntry(
    val toolId: ToolId,
    val title: String,
    val description: String,
    val keywords: List<String>,
)

data class SettingSearchCatalogEntry(
    val anchor: SettingsDestinationAnchor,
    val title: String,
    val description: String,
    val keywords: List<String>,
)

data class ToolsSearchCatalog(
    val tools: List<ToolSearchCatalogEntry>,
    val settings: List<SettingSearchCatalogEntry>,
)

data class DetectedTarget(
    val rawInput: String,
    val host: String,
    val port: Int?,
    val scheme: String?,
    val normalizedUrl: String,
)

data class ToolsSearchResult(
    val query: String,
    val tools: List<ToolSearchCatalogEntry>,
    val settings: List<SettingSearchCatalogEntry>,
    val detectedTarget: DetectedTarget?,
)

/**
 * Pure localized search index + host/IP/URL target detector for Tools Home.
 */
object ToolsSearchIndex {

    private data class ToolKeywordSpec(
        val toolId: ToolId,
        @param:StringRes val keywordsResId: Int,
    )

    private data class SettingSpec(
        val anchor: SettingsDestinationAnchor,
        @param:StringRes val titleResId: Int,
        @param:StringRes val descResId: Int,
        @param:StringRes val keywordsResId: Int,
    )

    private val TOOL_KEYWORD_SPECS = listOf(
        ToolKeywordSpec(ToolId.NTP, R.string.tool_keywords_ntp),
        ToolKeywordSpec(ToolId.GOOGLE_TIME_SYNC, R.string.tool_keywords_google_time_sync),
        ToolKeywordSpec(ToolId.DIG, R.string.tool_keywords_dig),
        ToolKeywordSpec(ToolId.PING, R.string.tool_keywords_ping),
        ToolKeywordSpec(ToolId.TRACEROUTE, R.string.tool_keywords_traceroute),
        ToolKeywordSpec(ToolId.PORT_SCAN, R.string.tool_keywords_port_scanner),
        ToolKeywordSpec(ToolId.CURL, R.string.tool_keywords_curl),
        ToolKeywordSpec(ToolId.HTTPS_CERT, R.string.tool_keywords_https_cert),
        ToolKeywordSpec(ToolId.LAN_SCAN, R.string.tool_keywords_lan_scanner),
        ToolKeywordSpec(ToolId.DEVICE_INFO, R.string.tool_keywords_device_info),
        ToolKeywordSpec(ToolId.BULK_ACTIONS, R.string.tool_keywords_bulk_actions),
    )

    private val SETTING_SPECS = listOf(
        SettingSpec(
            anchor = SettingsDestinationAnchor.CUSTOM_DNS,
            titleResId = R.string.search_setting_custom_dns_title,
            descResId = R.string.search_setting_custom_dns_desc,
            keywordsResId = R.string.search_setting_custom_dns_keywords,
        ),
        SettingSpec(
            anchor = SettingsDestinationAnchor.PROXY_PAC,
            titleResId = R.string.search_setting_proxy_pac_title,
            descResId = R.string.search_setting_proxy_pac_desc,
            keywordsResId = R.string.search_setting_proxy_pac_keywords,
        ),
        SettingSpec(
            anchor = SettingsDestinationAnchor.IP_VERSION,
            titleResId = R.string.search_setting_ip_version_title,
            descResId = R.string.search_setting_ip_version_desc,
            keywordsResId = R.string.search_setting_ip_version_keywords,
        ),
        SettingSpec(
            anchor = SettingsDestinationAnchor.TIMEOUTS,
            titleResId = R.string.search_setting_timeouts_title,
            descResId = R.string.search_setting_timeouts_desc,
            keywordsResId = R.string.search_setting_timeouts_keywords,
        ),
        SettingSpec(
            anchor = SettingsDestinationAnchor.PRESETS_ENVIRONMENTS,
            titleResId = R.string.search_setting_presets_title,
            descResId = R.string.search_setting_presets_desc,
            keywordsResId = R.string.search_setting_presets_keywords,
        ),
        SettingSpec(
            anchor = SettingsDestinationAnchor.APP_LOGS,
            titleResId = R.string.search_setting_app_logs_title,
            descResId = R.string.search_setting_app_logs_desc,
            keywordsResId = R.string.search_setting_app_logs_keywords,
        ),
        SettingSpec(
            anchor = SettingsDestinationAnchor.BULK_ACTIONS,
            titleResId = R.string.search_setting_bulk_actions_title,
            descResId = R.string.search_setting_bulk_actions_desc,
            keywordsResId = R.string.search_setting_bulk_actions_keywords,
        ),
        SettingSpec(
            anchor = SettingsDestinationAnchor.LANGUAGE,
            titleResId = R.string.search_setting_language_title,
            descResId = R.string.search_setting_language_desc,
            keywordsResId = R.string.search_setting_language_keywords,
        ),
    )

    private val HOSTNAME_LABEL_REGEX = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")
    private val NUMERIC_TLD_REGEX = Regex("^\\d+$")
    private val COMBINING_MARKS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

    /** Builds a localized [ToolsSearchCatalog] using strings resolved from [context]. */
    fun buildCatalog(context: Context): ToolsSearchCatalog {
        val tools = TOOL_KEYWORD_SPECS.map { spec ->
            ToolSearchCatalogEntry(
                toolId = spec.toolId,
                title = context.getString(spec.toolId.titleResId),
                description = context.getString(spec.toolId.descriptionResId),
                keywords = splitKeywords(context.getString(spec.keywordsResId)),
            )
        }
        val settings = SETTING_SPECS.map { spec ->
            SettingSearchCatalogEntry(
                anchor = spec.anchor,
                title = context.getString(spec.titleResId),
                description = context.getString(spec.descResId),
                keywords = splitKeywords(context.getString(spec.keywordsResId)),
            )
        }
        return ToolsSearchCatalog(tools = tools, settings = settings)
    }

    /** Searches [catalog] with case- and diacritic-insensitive matching and detects host targets. */
    fun search(query: String, catalog: ToolsSearchCatalog): ToolsSearchResult {
        val trimmed = query.trim()
        val normalizedQuery = normalizeText(trimmed)
        if (normalizedQuery.isEmpty()) {
            return ToolsSearchResult(
                query = query,
                tools = catalog.tools,
                settings = catalog.settings,
                detectedTarget = null,
            )
        }

        val tokens = normalizedQuery.split(Regex("\\s+")).filter { it.isNotEmpty() }

        val matchingTools = catalog.tools
            .mapNotNull { entry ->
                val score = scoreEntry(tokens, normalizedQuery, entry.title, entry.description, entry.keywords)
                if (score > 0) entry to score else null
            }
            .sortedByDescending { it.second }
            .map { it.first }

        val matchingSettings = catalog.settings
            .mapNotNull { entry ->
                val score = scoreEntry(tokens, normalizedQuery, entry.title, entry.description, entry.keywords)
                if (score > 0) entry to score else null
            }
            .sortedByDescending { it.second }
            .map { it.first }

        return ToolsSearchResult(
            query = query,
            tools = matchingTools,
            settings = matchingSettings,
            detectedTarget = detectTarget(trimmed),
        )
    }

    /**
     * Parses and validates a bare hostname/FQDN, IPv4 literal, IPv6 literal (bracketed or raw),
     * or `http(s)://` URL with optional `:port` and `/path`.
     *
     * Plain search words such as `"proxy"`, `"ssl"`, `"dns"`, or `"clock"` return `null`.
     */
    fun detectTarget(rawQuery: String): DetectedTarget? {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isWhitespace() || it.code <= 0x1F || it.code == 0x7F }) return null

        val schemeMatch = Regex("^(https?)://", RegexOption.IGNORE_CASE).find(trimmed)
        val explicitScheme = schemeMatch?.groupValues?.get(1)?.lowercase(Locale.US)
        val afterScheme = if (schemeMatch != null) trimmed.substring(schemeMatch.range.last + 1) else trimmed
        if (afterScheme.isEmpty()) return null

        // Split authority from /path, ?query, #fragment
        val pathStartIdx = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (pathStartIdx >= 0) afterScheme.substring(0, pathStartIdx) else afterScheme
        val suffix = if (pathStartIdx >= 0) afterScheme.substring(pathStartIdx) else ""
        if (authority.isEmpty() || authority.contains('@')) return null

        val (rawHost, port) = splitAuthority(authority) ?: return null
        val validatedHost = HostValidator.validateTargetHost(rawHost).getOrNull() ?: return null
        val unbracketedHost = if (validatedHost.startsWith("[") && validatedHost.endsWith("]")) {
            validatedHost.substring(1, validatedHost.length - 1)
        } else {
            validatedHost
        }

        val literalIp = DnsResolutionHelper.parseLiteralAddress(unbracketedHost)
        val isRecognizedTarget = when {
            literalIp != null -> true
            explicitScheme != null -> isValidHostname(unbracketedHost, allowSingleLabel = true)
            unbracketedHost.equals("localhost", ignoreCase = true) -> true
            port != null -> isValidHostname(unbracketedHost, allowSingleLabel = false)
            else -> isValidHostname(unbracketedHost, allowSingleLabel = false)
        }
        if (!isRecognizedTarget) return null

        val scheme = explicitScheme ?: "https"
        val urlHost = if (literalIp is Inet6Address || unbracketedHost.contains(':')) {
            "[$unbracketedHost]"
        } else {
            unbracketedHost
        }
        val portSegment = port?.let { ":$it" } ?: ""
        val normalizedUrl = "$scheme://$urlHost$portSegment$suffix"

        return DetectedTarget(
            rawInput = trimmed,
            host = unbracketedHost,
            port = port,
            scheme = explicitScheme,
            normalizedUrl = normalizedUrl,
        )
    }

    private fun splitAuthority(authority: String): Pair<String, Int?>? {
        if (authority.startsWith("[")) {
            val closeIdx = authority.indexOf(']')
            if (closeIdx <= 1) return null
            val host = authority.substring(0, closeIdx + 1)
            val rest = authority.substring(closeIdx + 1)
            if (rest.isEmpty()) return host to null
            if (!rest.startsWith(":")) return null
            val port = parseValidPort(rest.substring(1)) ?: return null
            return host to port
        }

        val colonCount = authority.count { it == ':' }
        if (colonCount == 0) return authority to null
        if (colonCount > 1) {
            // Unbracketed IPv6 literal without port
            return if (DnsResolutionHelper.parseLiteralAddress(authority) != null) {
                authority to null
            } else {
                null
            }
        }

        val colonIdx = authority.indexOf(':')
        val host = authority.substring(0, colonIdx)
        val portStr = authority.substring(colonIdx + 1)
        if (host.isEmpty()) return null
        val port = parseValidPort(portStr) ?: return null
        return host to port
    }

    private fun parseValidPort(raw: String): Int? =
        raw.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            ?.toIntOrNull()
            ?.takeIf { it in 1..65535 }

    private fun isValidHostname(host: String, allowSingleLabel: Boolean): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        val labels = host.split('.')
        if (labels.any { it.isEmpty() || !HOSTNAME_LABEL_REGEX.matches(it) }) return false
        if (labels.size == 1) return allowSingleLabel
        val tld = labels.last()
        return tld.length >= 2 && !NUMERIC_TLD_REGEX.matches(tld)
    }

    private fun scoreEntry(
        tokens: List<String>,
        fullQuery: String,
        title: String,
        description: String,
        keywords: List<String>,
    ): Int {
        val normTitle = normalizeText(title)
        val normDesc = normalizeText(description)
        val normKeywords = keywords.map(::normalizeText)

        var totalScore = 0
        for (token in tokens) {
            val tokenScore = when {
                normTitle == token -> 100
                normTitle.startsWith(token) -> 80
                normKeywords.any { it == token } -> 70
                normTitle.contains(token) -> 60
                normKeywords.any { it.startsWith(token) } -> 50
                normKeywords.any { it.contains(token) } -> 40
                normDesc.contains(token) -> 20
                else -> return 0
            }
            totalScore += tokenScore
        }
        if (normTitle == fullQuery) totalScore += 50
        return totalScore
    }

    private fun splitKeywords(csv: String): List<String> =
        csv.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    internal fun normalizeText(raw: String): String {
        val decomposed = Normalizer.normalize(raw.lowercase(Locale.US), Normalizer.Form.NFD)
        return COMBINING_MARKS_REGEX.replace(decomposed, "").trim()
    }
}

/**
 * Compiles an ad-hoc 4-step Quick Health Check (`dig` -> `ping` -> `curl -IL` -> `checkcert -p <port>`)
 * into a [CompiledBulkLaunch] compatible with `PendingBulkLaunchStore`.
 */
object QuickHealthCheckBuilder {
    fun compile(rawTarget: String): CompiledBulkLaunch {
        val detected = ToolsSearchIndex.detectTarget(rawTarget)
            ?: throw IllegalArgumentException("Invalid health check target: '$rawTarget'")
        val host = detected.host
        val certPort = detected.port ?: 443
        val commands = linkedMapOf(
            "01_dig" to "dig $host A AAAA",
            "02_ping" to "ping $host",
            "03_curl" to "curl -IL ${detected.normalizedUrl}",
            "04_checkcert" to "checkcert -p $certPort $host",
        )
        return CompiledBulkLaunch(
            config = BulkConfig(
                outputFile = null,
                commands = commands,
            ),
            sourceLabel = "Quick Health Check: $host",
            autoRun = true,
        )
    }
}
