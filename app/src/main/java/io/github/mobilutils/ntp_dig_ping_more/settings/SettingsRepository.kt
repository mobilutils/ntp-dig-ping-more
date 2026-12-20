package io.github.mobilutils.ntp_dig_ping_more.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
import io.github.mobilutils.ntp_dig_ping_more.DnsServerSource
import io.github.mobilutils.ntp_dig_ping_more.DnsServerSpec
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
class SettingsRepository(private val context: Context) {

    // ── Timeout ───────────────────────────────────────────────────────────────

    /**
     * Emits the currently persisted operation timeout in seconds.
     *
     * Defaults to [SettingsKeys.DEFAULT_TIMEOUT_SECONDS] when no value has
     * been written yet (i.e. first launch).
     */
    val timeoutSecondsFlow: Flow<Int> = context.settingsDataStore.data.map { prefs ->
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
        context.settingsDataStore.edit { prefs ->
            prefs[SettingsKeys.TIMEOUT_SECONDS] = clamped
        }
    }

    // ── IPv6 / IPv4 DNS resolution ───────────────────────────────────────────

    /**
     * Emits whether FQDN resolution across supported features should explicitly
     * query AAAA (IPv6) records. Defaults to `false`.
     */
    val ipv6DnsResolutionFlow: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[SettingsKeys.IPV6_DNS_RESOLUTION] ?: false
    }

    /**
     * Emits whether FQDN resolution across supported features should explicitly
     * query A (IPv4) records. Mutually exclusive with [ipv6DnsResolutionFlow]; defaults to `false`.
     */
    val ipv4DnsResolutionFlow: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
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
        context.settingsDataStore.edit { prefs ->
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
        context.settingsDataStore.edit { prefs ->
            prefs[SettingsKeys.IPV4_DNS_RESOLUTION] = enabled
            if (enabled) {
                prefs[SettingsKeys.IPV6_DNS_RESOLUTION] = false
            }
        }
    }

    // ── Custom DNS Server ────────────────────────────────────────────────────

    /**
     * Emits the configured custom DNS server (`ip[:port]` or `[ipv6]:port`),
     * or `""` when using system default DNS.
     */
    val dnsServerFlow: Flow<String> = context.settingsDataStore.data.map { prefs ->
        prefs[SettingsKeys.DNS_SERVER]?.trim() ?: ""
    }

    /**
     * Persists [value] as the global custom DNS server override.
     * Blank strings clear the setting (restoring system DNS). Non-blank invalid
     * values are ignored so the store never holds an invalid endpoint.
     */
    suspend fun updateDnsServer(value: String) {
        val trimmed = value.trim()
        if (trimmed.isNotEmpty() && DnsServerSpec.parse(trimmed, DnsServerSource.APP_SETTINGS) == null) {
            return
        }
        context.settingsDataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(SettingsKeys.DNS_SERVER)
            } else {
                prefs[SettingsKeys.DNS_SERVER] = trimmed
            }
        }
    }

    /**
     * Reads and parses the configured custom DNS server as a [DnsServerSpec],
     * or `null` when blank/invalid (system DNS).
     */
    suspend fun readDnsServerSpec(): DnsServerSpec? = resolveDnsServerSpec(this)

    // ── Proxy / PAC ──────────────────────────────────────────────────────────

    /**
     * Emits the current [ProxyConfig] whenever any proxy-related key changes.
     *
     * Defaults to a disabled config with empty PAC URL on first launch.
     */
    val proxyConfigFlow: Flow<ProxyConfig> = context.settingsDataStore.data.map { prefs ->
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
        context.settingsDataStore.edit { prefs ->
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
    val loggingConfigFlow: Flow<LoggingConfig> = context.settingsDataStore.data.map { prefs ->
        LoggingConfig(
            enabled = prefs[SettingsKeys.APP_LOGGING_ENABLED] ?: true,
            verboseEnabled = prefs[SettingsKeys.APP_VERBOSE_LOGGING_ENABLED] ?: false,
            quickPeekMode = QuickLogPeekMode.fromStorageValue(prefs[SettingsKeys.QUICK_LOG_PEEK_MODE]),
            includeLogcatOnExport = prefs[SettingsKeys.EXPORT_INCLUDE_LOGCAT] ?: true,
        )
    }

    suspend fun updateAppLoggingEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[SettingsKeys.APP_LOGGING_ENABLED] = enabled
        }
    }

    suspend fun updateVerboseLoggingEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[SettingsKeys.APP_VERBOSE_LOGGING_ENABLED] = enabled
        }
    }

    suspend fun updateQuickPeekMode(mode: QuickLogPeekMode) {
        context.settingsDataStore.edit { prefs ->
            prefs[SettingsKeys.QUICK_LOG_PEEK_MODE] = mode.storageValue
        }
    }

    suspend fun updateIncludeLogcatOnExport(include: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[SettingsKeys.EXPORT_INCLUDE_LOGCAT] = include
        }
    }

    // ── Bulk Actions ─────────────────────────────────────────────────────────

    /**
     * Emits whether the screen should be kept awake (`FLAG_KEEP_SCREEN_ON`) while
     * Bulk Actions are executing. Defaults to `false`.
     */
    val bulkActionsKeepScreenOnFlow: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[SettingsKeys.BULK_ACTIONS_KEEP_SCREEN_ON] ?: false
    }

    /**
     * Persists [enabled] for keeping the screen awake during Bulk Actions execution.
     */
    suspend fun updateBulkActionsKeepScreenOn(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[SettingsKeys.BULK_ACTIONS_KEEP_SCREEN_ON] = enabled
        }
    }

    // ── General / Language ───────────────────────────────────────────────────

    /**
     * Emits the persisted [AppLanguage] override (`SYSTEM`, `ENGLISH`, or `FRENCH`).
     */
    val appLanguageFlow: Flow<AppLanguage> = context.settingsDataStore.data.map { prefs ->
        AppLanguage.fromStorageValue(prefs[SettingsKeys.APP_LANGUAGE])
    }

    /**
     * Persists [language] in DataStore and updates the synchronous cache for cold-start wrapping.
     */
    suspend fun updateAppLanguage(language: AppLanguage) {
        context.settingsDataStore.edit { prefs ->
            prefs[SettingsKeys.APP_LANGUAGE] = language.storageValue
        }
    }

    companion object {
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
         * Safely reads and parses the configured App Settings custom DNS server into a
         * [DnsServerSpec], returning `null` if blank, invalid, or unstubbed in tests.
         */
        suspend fun resolveDnsServerSpec(repository: SettingsRepository?): DnsServerSpec? {
            if (repository == null) return null
            val raw = runCatching { repository.dnsServerFlow.first() }.getOrDefault("")
            return DnsServerSpec.parse(raw, DnsServerSource.APP_SETTINGS)
        }
    }
}
