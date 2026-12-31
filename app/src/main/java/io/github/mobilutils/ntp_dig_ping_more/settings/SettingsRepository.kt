package io.github.mobilutils.ntp_dig_ping_more.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
import io.github.mobilutils.ntp_dig_ping_more.DnsServerSource
import io.github.mobilutils.ntp_dig_ping_more.DnsServerSpec
import io.github.mobilutils.ntp_dig_ping_more.DnsServerTestResult
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.logging.LoggingConfig
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogPeekMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

// ─────────────────────────────────────────────────────────────────────────────
// SettingsRepository
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Single source of truth for persisted global application settings.
 *
 * Backed by [settingsDataStore] (AndroidX Preferences DataStore). All reads
 * are reactive [Flow]s; writes are suspend functions that run on the DataStore
 * IO executor — safe to call from any coroutine context.
 *
 * Input validation (clamping to [SettingsKeys.MIN_TIMEOUT_SECONDS]..[SettingsKeys.MAX_TIMEOUT_SECONDS])
 * is enforced here so callers never need to guard against out-of-range values.
 *
 * Instantiation: create with an [android.app.Application] context so the
 * underlying DataStore singleton is shared across the process.
 */
class SettingsRepository internal constructor(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.settingsDataStore)

    // ── Timeout ───────────────────────────────────────────────────────────────

    /**
     * Emits the currently persisted operation timeout in seconds.
     *
     * Defaults to [SettingsKeys.DEFAULT_TIMEOUT_SECONDS] when no value has
     * been written yet (i.e. first launch).
     */
    val timeoutSecondsFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[SettingsKeys.TIMEOUT_SECONDS] ?: SettingsKeys.DEFAULT_TIMEOUT_SECONDS
    }

    /**
     * Persists [seconds] as the new operation timeout.
     *
     * Values outside [SettingsKeys.MIN_TIMEOUT_SECONDS]..[SettingsKeys.MAX_TIMEOUT_SECONDS]
     * are silently clamped so the store never holds an invalid value.
     */
    suspend fun updateTimeout(seconds: Int) {
        val clamped = seconds.coerceIn(
            SettingsKeys.MIN_TIMEOUT_SECONDS,
            SettingsKeys.MAX_TIMEOUT_SECONDS,
        )
        dataStore.edit { prefs ->
            prefs[SettingsKeys.TIMEOUT_SECONDS] = clamped
        }
    }

    // ── IPv6 / IPv4 DNS resolution ───────────────────────────────────────────

    /**
     * Emits whether FQDN resolution across supported features should explicitly
     * query AAAA (IPv6) records. Defaults to `false`.
     */
    val ipv6DnsResolutionFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[SettingsKeys.IPV6_DNS_RESOLUTION] ?: false
    }

    /**
     * Emits whether FQDN resolution across supported features should explicitly
     * query A (IPv4) records. Mutually exclusive with [ipv6DnsResolutionFlow]; defaults to `false`.
     */
    val ipv4DnsResolutionFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        val ipv6 = prefs[SettingsKeys.IPV6_DNS_RESOLUTION] ?: false
        if (ipv6) false else (prefs[SettingsKeys.IPV4_DNS_RESOLUTION] ?: false)
    }

    /**
     * Resolves the current global [DnsAddressFamily] safely (even if only
     * [ipv6DnsResolutionFlow] is stubbed in tests).
     */
    suspend fun readGlobalDnsAddressFamily(): DnsAddressFamily =
        resolveDnsAddressFamily(this)

    /**
     * Persists [enabled] for forced IPv6 AAAA DNS resolution.
     * Enabling IPv6 automatically clears forced IPv4 (mutually exclusive).
     */
    suspend fun updateIpv6DnsResolution(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.IPV6_DNS_RESOLUTION] = enabled
            if (enabled) {
                prefs[SettingsKeys.IPV4_DNS_RESOLUTION] = false
            }
        }
    }

    /**
     * Persists [enabled] for forced IPv4 A-record DNS resolution.
     * Enabling IPv4 automatically clears forced IPv6 (mutually exclusive).
     */
    suspend fun updateIpv4DnsResolution(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.IPV4_DNS_RESOLUTION] = enabled
            if (enabled) {
                prefs[SettingsKeys.IPV6_DNS_RESOLUTION] = false
            }
        }
    }

    // ── Custom DNS Server ────────────────────────────────────────────────────

    /**
     * Emits the persisted [CustomDnsConfig] whenever any custom DNS key changes.
     *
     * Upgrade-safe default: when `dns_server_enabled` has never been written yet
     * (e.g. upgrades from v3.90–v3.92), a non-blank saved `dns_server` defaults to
     * `enabled = true` so existing user configurations remain active.
     */
    val customDnsConfigFlow: Flow<CustomDnsConfig> = dataStore.data.map { prefs ->
        val server = prefs[SettingsKeys.DNS_SERVER]?.trim() ?: ""
        val enabled = prefs[SettingsKeys.DNS_SERVER_ENABLED] ?: server.isNotEmpty()
        val lastTested = prefs[SettingsKeys.DNS_LAST_TESTED] ?: 0L
        val lastTestSuccess = prefs[SettingsKeys.DNS_LAST_TEST_SUCCESS]
        val lastTestResult = if (lastTestSuccess != null) {
            DnsServerTestResult(
                success = lastTestSuccess,
                latencyMs = prefs[SettingsKeys.DNS_LAST_TEST_LATENCY_MS] ?: 0L,
                rcode = prefs[SettingsKeys.DNS_LAST_TEST_RCODE],
                errorDetail = prefs[SettingsKeys.DNS_LAST_TEST_ERROR],
            )
        } else {
            null
        }
        CustomDnsConfig(
            enabled = enabled,
            server = server,
            lastTested = lastTested,
            lastTestResult = lastTestResult,
        )
    }

    /**
     * Emits whether custom DNS override is enabled. Defaults to `true` on upgrade
     * when a non-blank `dns_server` exists without an explicit `dns_server_enabled` flag,
     * and `false` on fresh installs.
     */
    val dnsServerEnabledFlow: Flow<Boolean> = customDnsConfigFlow.map { it.enabled }

    /**
     * Emits the raw persisted custom DNS server (`ip[:port]` or `[ipv6]:port`),
     * or `""` if none is saved (regardless of whether custom DNS is currently enabled).
     */
    val dnsServerFlow: Flow<String> = dataStore.data.map { prefs ->
        prefs[SettingsKeys.DNS_SERVER]?.trim() ?: ""
    }

    /**
     * Emits the active custom DNS server (`ip[:port]` or `[ipv6]:port`) only when
     * custom DNS is enabled; otherwise emits `""` (system default DNS).
     */
    val effectiveDnsServerFlow: Flow<String> = customDnsConfigFlow.map { config ->
        if (config.enabled) config.server else ""
    }

    /**
     * Persists whether the custom DNS server override is active.
     */
    suspend fun updateDnsServerEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.DNS_SERVER_ENABLED] = enabled
        }
    }

    /**
     * Persists [value] as the global custom DNS server override.
     * Blank strings clear the setting (restoring system DNS). Non-blank invalid
     * values are ignored so the store never holds an invalid endpoint.
     * Clears stale last-tested metadata whenever the stored server changes.
     */
    suspend fun updateDnsServer(value: String) {
        val trimmed = value.trim()
        if (trimmed.isNotEmpty() && DnsServerSpec.parse(trimmed, DnsServerSource.APP_SETTINGS) == null) {
            return
        }
        dataStore.edit { prefs ->
            val previous = prefs[SettingsKeys.DNS_SERVER]?.trim() ?: ""
            if (trimmed.isEmpty()) {
                prefs.remove(SettingsKeys.DNS_SERVER)
            } else {
                prefs[SettingsKeys.DNS_SERVER] = trimmed
            }
            if (trimmed != previous) {
                prefs.remove(SettingsKeys.DNS_LAST_TESTED)
                prefs.remove(SettingsKeys.DNS_LAST_TEST_SUCCESS)
                prefs.remove(SettingsKeys.DNS_LAST_TEST_LATENCY_MS)
                prefs.remove(SettingsKeys.DNS_LAST_TEST_RCODE)
                prefs.remove(SettingsKeys.DNS_LAST_TEST_ERROR)
            }
        }
    }

    /**
     * Persists the full [CustomDnsConfig] atomically.
     * Non-blank invalid server values are ignored (the previous stored server is preserved).
     */
    suspend fun saveCustomDnsConfig(config: CustomDnsConfig) {
        val trimmed = config.server.trim()
        val isServerValid = trimmed.isEmpty() ||
            DnsServerSpec.parse(trimmed, DnsServerSource.APP_SETTINGS) != null
        dataStore.edit { prefs ->
            prefs[SettingsKeys.DNS_SERVER_ENABLED] = config.enabled
            if (isServerValid) {
                if (trimmed.isEmpty()) {
                    prefs.remove(SettingsKeys.DNS_SERVER)
                } else {
                    prefs[SettingsKeys.DNS_SERVER] = trimmed
                }
            }
            if (config.lastTested > 0L) {
                prefs[SettingsKeys.DNS_LAST_TESTED] = config.lastTested
            } else {
                prefs.remove(SettingsKeys.DNS_LAST_TESTED)
            }
            val testResult = config.lastTestResult
            if (testResult != null) {
                prefs[SettingsKeys.DNS_LAST_TEST_SUCCESS] = testResult.success
                prefs[SettingsKeys.DNS_LAST_TEST_LATENCY_MS] = testResult.latencyMs
                if (testResult.rcode != null) {
                    prefs[SettingsKeys.DNS_LAST_TEST_RCODE] = testResult.rcode
                } else {
                    prefs.remove(SettingsKeys.DNS_LAST_TEST_RCODE)
                }
                if (testResult.errorDetail != null) {
                    prefs[SettingsKeys.DNS_LAST_TEST_ERROR] = testResult.errorDetail
                } else {
                    prefs.remove(SettingsKeys.DNS_LAST_TEST_ERROR)
                }
            } else {
                prefs.remove(SettingsKeys.DNS_LAST_TEST_SUCCESS)
                prefs.remove(SettingsKeys.DNS_LAST_TEST_LATENCY_MS)
                prefs.remove(SettingsKeys.DNS_LAST_TEST_RCODE)
                prefs.remove(SettingsKeys.DNS_LAST_TEST_ERROR)
            }
        }
    }

    /**
     * Reads and parses the active custom DNS server as a [DnsServerSpec],
     * or `null` when disabled, blank, or invalid (system DNS).
     */
    suspend fun readDnsServerSpec(): DnsServerSpec? = resolveDnsServerSpec(this)

    // ── Proxy / PAC ──────────────────────────────────────────────────────────

    /**
     * Emits the current [ProxyConfig] whenever any proxy-related key changes.
     *
     * Defaults to a disabled config with empty PAC URL on first launch.
     */
    val proxyConfigFlow: Flow<ProxyConfig> = dataStore.data.map { prefs ->
        ProxyConfig(
            enabled        = prefs[SettingsKeys.PROXY_ENABLED] ?: false,
            pacUrl         = prefs[SettingsKeys.PROXY_PAC_URL] ?: "",
            lastTested     = prefs[SettingsKeys.PROXY_LAST_TESTED] ?: 0L,
            lastTestResult = prefs[SettingsKeys.PROXY_LAST_TEST_RESULT],
            loggingEnabled = prefs[SettingsKeys.PROXY_LOGGING_ENABLED] ?: false,
        )
    }

    /**
     * Persists the full [ProxyConfig] atomically.
     */
    suspend fun saveProxyConfig(config: ProxyConfig) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.PROXY_ENABLED]          = config.enabled
            prefs[SettingsKeys.PROXY_PAC_URL]           = config.pacUrl
            prefs[SettingsKeys.PROXY_LAST_TESTED]       = config.lastTested
            prefs[SettingsKeys.PROXY_LOGGING_ENABLED]   = config.loggingEnabled
            if (config.lastTestResult != null) {
                prefs[SettingsKeys.PROXY_LAST_TEST_RESULT] = config.lastTestResult
            } else {
                prefs.remove(SettingsKeys.PROXY_LAST_TEST_RESULT)
            }
        }
    }

    // ── Diagnostics & App Logging ────────────────────────────────────────────

    /**
     * Emits the current [LoggingConfig] whenever any logging preference changes.
     */
    val loggingConfigFlow: Flow<LoggingConfig> = dataStore.data.map { prefs ->
        LoggingConfig(
            enabled = prefs[SettingsKeys.APP_LOGGING_ENABLED] ?: true,
            verboseEnabled = prefs[SettingsKeys.APP_VERBOSE_LOGGING_ENABLED] ?: false,
            quickPeekMode = QuickLogPeekMode.fromStorageValue(prefs[SettingsKeys.QUICK_LOG_PEEK_MODE]),
            includeLogcatOnExport = prefs[SettingsKeys.EXPORT_INCLUDE_LOGCAT] ?: true,
        )
    }

    suspend fun updateAppLoggingEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.APP_LOGGING_ENABLED] = enabled
        }
    }

    suspend fun updateVerboseLoggingEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.APP_VERBOSE_LOGGING_ENABLED] = enabled
        }
    }

    suspend fun updateQuickPeekMode(mode: QuickLogPeekMode) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.QUICK_LOG_PEEK_MODE] = mode.storageValue
        }
    }

    suspend fun updateIncludeLogcatOnExport(include: Boolean) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.EXPORT_INCLUDE_LOGCAT] = include
        }
    }

    // ── Bulk Actions ─────────────────────────────────────────────────────────

    /**
     * Emits whether the screen should be kept awake (`FLAG_KEEP_SCREEN_ON`) while
     * Bulk Actions are executing. Defaults to `false`.
     */
    val bulkActionsKeepScreenOnFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[SettingsKeys.BULK_ACTIONS_KEEP_SCREEN_ON] ?: false
    }

    /**
     * Persists [enabled] for keeping the screen awake during Bulk Actions execution.
     */
    suspend fun updateBulkActionsKeepScreenOn(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.BULK_ACTIONS_KEEP_SCREEN_ON] = enabled
        }
    }

    // ── General / Language ───────────────────────────────────────────────────

    /**
     * Emits the persisted [AppLanguage] override (`SYSTEM`, `ENGLISH`, or `FRENCH`).
     */
    val appLanguageFlow: Flow<AppLanguage> = dataStore.data.map { prefs ->
        AppLanguage.fromStorageValue(prefs[SettingsKeys.APP_LANGUAGE])
    }

    /**
     * Persists [language] in DataStore and updates the synchronous cache for cold-start wrapping.
     */
    suspend fun updateAppLanguage(language: AppLanguage) {
        dataStore.edit { prefs ->
            prefs[SettingsKeys.APP_LANGUAGE] = language.storageValue
        }
    }

    // ── Tools Home / Pinned Tools ────────────────────────────────────────────

    /**
     * Emits the ordered list of pinned tools (0–4 entries).
     *
     * Defaults to `NTP, DIG, PING, CURL` when the key has never been written;
     * an explicitly persisted empty string emits an empty list.
     */
    val pinnedToolsFlow: Flow<List<ToolId>> = dataStore.data.map { prefs ->
        parsePinnedTools(prefs[SettingsKeys.PINNED_TOOLS])
    }

    /**
     * Persists [tools] as the pinned tools list, preserving order, deduplicating,
     * and capping at [SettingsKeys.MAX_PINNED_TOOLS] (allowing 0–4 items).
     */
    suspend fun setPinnedTools(tools: List<ToolId>) {
        val encoded = encodePinnedTools(tools)
        dataStore.edit { prefs ->
            prefs[SettingsKeys.PINNED_TOOLS] = encoded
        }
    }

    companion object {
        /** Parses stored CSV into ordered, deduplicated [ToolId]s (max 4); `null` yields defaults. */
        internal fun parsePinnedTools(raw: String?): List<ToolId> {
            val source = raw ?: SettingsKeys.DEFAULT_PINNED_TOOLS_CSV
            if (source.isBlank()) return emptyList()
            return source.split(",")
                .mapNotNull { ToolId.fromNameOrNull(it) }
                .distinct()
                .take(SettingsKeys.MAX_PINNED_TOOLS)
        }

        /** Encodes [tools] preserving order, deduplicating, and enforcing the 4-item maximum. */
        internal fun encodePinnedTools(tools: List<ToolId>): String =
            tools.distinct()
                .take(SettingsKeys.MAX_PINNED_TOOLS)
                .joinToString(",") { it.name }
        /**
         * Safely reads the persisted operation timeout in milliseconds, falling back
         * to [SettingsKeys.DEFAULT_TIMEOUT_SECONDS] when [repository] is null or
         * unstubbed (e.g. relaxed MockK in unit tests).
         */
        suspend fun resolveTimeoutMs(repository: SettingsRepository?): Long {
            val seconds = repository?.let {
                runCatching { it.timeoutSecondsFlow.first() }.getOrNull()
            }?.takeIf { it > 0 } ?: SettingsKeys.DEFAULT_TIMEOUT_SECONDS
            return seconds.coerceIn(
                SettingsKeys.MIN_TIMEOUT_SECONDS,
                SettingsKeys.MAX_TIMEOUT_SECONDS,
            ) * 1_000L
        }

        /**
         * Resolves the current global [DnsAddressFamily] via [SettingsRepository] flows so
         * relaxed MockK stubs that only stub [ipv6DnsResolutionFlow] still honor it.
         */
        suspend fun resolveDnsAddressFamily(repository: SettingsRepository?): DnsAddressFamily {
            if (repository == null) return DnsAddressFamily.SYSTEM
            val ipv6 = runCatching { repository.ipv6DnsResolutionFlow.first() }.getOrDefault(false)
            if (ipv6) return DnsAddressFamily.IPV6_ONLY
            val ipv4 = runCatching { repository.ipv4DnsResolutionFlow.first() }.getOrDefault(false)
            return if (ipv4) DnsAddressFamily.IPV4_ONLY else DnsAddressFamily.SYSTEM
        }

        /**
         * Safely reads and parses the active App Settings custom DNS server into a
         * [DnsServerSpec], returning `null` if disabled, blank, invalid, or unstubbed in tests.
         */
        suspend fun resolveDnsServerSpec(repository: SettingsRepository?): DnsServerSpec? {
            if (repository == null) return null
            val effective = runCatching { repository.effectiveDnsServerFlow.first() }.getOrNull()
            if (effective != null) {
                return DnsServerSpec.parse(effective, DnsServerSource.APP_SETTINGS)
            }
            val enabled = runCatching { repository.dnsServerEnabledFlow.first() }.getOrNull()
            if (enabled == false) return null
            val raw = runCatching { repository.dnsServerFlow.first() }.getOrDefault("")
            return DnsServerSpec.parse(raw, DnsServerSource.APP_SETTINGS)
        }
    }
}
