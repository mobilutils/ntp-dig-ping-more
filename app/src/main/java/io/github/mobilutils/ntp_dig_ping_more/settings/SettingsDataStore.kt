package io.github.mobilutils.ntp_dig_ping_more.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore

// ─────────────────────────────────────────────────────────────────────────────
// DataStore — one singleton per app process, backed by "app_settings" file
// ─────────────────────────────────────────────────────────────────────────────

/** Top-level DataStore instance for global app settings. */
internal val Context.settingsDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "app_settings")

// ─────────────────────────────────────────────────────────────────────────────
// Key definitions & defaults
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Centralised key declarations and boundary constants for all persisted settings.
 *
 * Adding a new setting:
 *  1. Declare a key here.
 *  2. Expose a Flow and an update function in [SettingsRepository].
 *  3. Consume it in the relevant ViewModel(s).
 */
object SettingsKeys {

    /** Preference key for the global operation timeout in seconds. */
    val TIMEOUT_SECONDS = intPreferencesKey("timeout_seconds")

    /** Default timeout applied when no value has been persisted yet. */
    const val DEFAULT_TIMEOUT_SECONDS: Int = 30

    /** Minimum accepted timeout value. */
    const val MIN_TIMEOUT_SECONDS: Int = 1

    /** Maximum accepted timeout value. */
    const val MAX_TIMEOUT_SECONDS: Int = 60

    /** Whether FQDN resolution across supported tools should force AAAA (IPv6) records. */
    val IPV6_DNS_RESOLUTION = booleanPreferencesKey("ipv6_dns_resolution")

    /** Whether FQDN resolution across supported tools should force A (IPv4) records. */
    val IPV4_DNS_RESOLUTION = booleanPreferencesKey("ipv4_dns_resolution")

    // ── Custom DNS Server keys ───────────────────────────────────────────────

    /** Whether custom DNS server override is active. */
    val DNS_SERVER_ENABLED = booleanPreferencesKey("dns_server_enabled")

    /** Optional custom DNS server IP literal with optional port (`ip[:port]` or `[ipv6]:port`). Blank = system DNS. */
    val DNS_SERVER = stringPreferencesKey("dns_server")

    /** Epoch millis of the last "Test DNS Server" action. */
    val DNS_LAST_TESTED = longPreferencesKey("dns_last_tested")

    /** Whether the last "Test DNS Server" action succeeded. */
    val DNS_LAST_TEST_SUCCESS = booleanPreferencesKey("dns_last_test_success")

    /** Round-trip latency in millis of the last "Test DNS Server" action. */
    val DNS_LAST_TEST_LATENCY_MS = longPreferencesKey("dns_last_test_latency_ms")

    /** Optional DNS response code (e.g. `NOERROR`, `NXDOMAIN`) from the last test. */
    val DNS_LAST_TEST_RCODE = stringPreferencesKey("dns_last_test_rcode")

    /** Optional error detail string from the last failed DNS test. */
    val DNS_LAST_TEST_ERROR = stringPreferencesKey("dns_last_test_error")

    // ── Proxy / PAC keys ─────────────────────────────────────────────────────

    /** Whether proxy routing is enabled. */
    val PROXY_ENABLED = booleanPreferencesKey("proxy_enabled")

    /** URL to a PAC auto-configuration script. */
    val PROXY_PAC_URL = stringPreferencesKey("proxy_pac_url")

    /** Epoch millis of the last "Test Proxy" action. */
    val PROXY_LAST_TESTED = longPreferencesKey("proxy_last_tested")

    /** Human-readable result string of the last proxy test. */
    val PROXY_LAST_TEST_RESULT = stringPreferencesKey("proxy_last_test_result")

    /** Whether proxy PAC logging is enabled. */
    val PROXY_LOGGING_ENABLED = booleanPreferencesKey("proxy_logging_enabled")

    // ── Diagnostics & App Logging keys ───────────────────────────────────────

    /** Master toggle for application diagnostic logging (INFO/WARN/ERROR). Defaults to `true`. */
    val APP_LOGGING_ENABLED = booleanPreferencesKey("app_logging_enabled")

    /** Whether verbose DEBUG diagnostic logging is enabled. Defaults to `false`. */
    val APP_VERBOSE_LOGGING_ENABLED = booleanPreferencesKey("app_verbose_logging_enabled")

    /** TopAppBar Quick-Peek visibility mode (`smart`, `always`, `off`). Defaults to `smart`. */
    val QUICK_LOG_PEEK_MODE = stringPreferencesKey("quick_log_peek_mode")

    /** Whether process system logcat is appended when exporting logs. Defaults to `true`. */
    val EXPORT_INCLUDE_LOGCAT = booleanPreferencesKey("export_include_logcat")

    // ── Bulk Actions keys ────────────────────────────────────────────────────

    /** Whether to keep the device screen awake while Bulk Actions are running. Defaults to `false`. */
    val BULK_ACTIONS_KEEP_SCREEN_ON = booleanPreferencesKey("bulk_actions_keep_screen_on")

    // ── General / Appearance keys ────────────────────────────────────────────

    /** Persisted UI language override (`system`, `en`, `fr`). Defaults to `system`. */
    val APP_LANGUAGE = stringPreferencesKey("app_language")

    // ── Tools Home / Pinned Tools keys ───────────────────────────────────────

    /** Comma-separated list of pinned [io.github.mobilutils.ntp_dig_ping_more.history.ToolId] names (0–4 items). */
    val PINNED_TOOLS = stringPreferencesKey("pinned_tools")

    /** Default pinned tools applied when [PINNED_TOOLS] has never been persisted. */
    const val DEFAULT_PINNED_TOOLS_CSV: String = "NTP,DIG,PING,CURL"

    /** Maximum number of pinned tools allowed on Tools Home. */
    const val MAX_PINNED_TOOLS: Int = 4
}
