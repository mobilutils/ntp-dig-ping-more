package io.github.mobilutils.ntp_dig_ping_more.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.RestrictionsManager
import android.os.Build
import android.os.Bundle
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.WeakHashMap

/**
 * Typed data class representing all MDM-configurable fields.
 *
 * Each field is nullable (or has a safe default) so that:
 *   - `null` means "not set by MDM" → use the app's built-in default.
 *   - A non-null value means "admin pushed this" → override the default.
 *
 * All restrictions are **overridable defaults**: the user can still change
 * any value after it has been pre-filled by the MDM.
 */
data class ManagedConfig(
    // ── NTP Client ────────────────────────────────────────────────────
    val ntpServer: String? = null,
    val ntpPort: String? = null,

    // ── DIG / DNS ─────────────────────────────────────────────────────
    val digServer: String? = null,
    val digFqdn: String? = null,

    // ── Ping ──────────────────────────────────────────────────────────
    val pingHost: String? = null,

    // ── Port Scanner ──────────────────────────────────────────────────
    val portScannerHost: String? = null,

    // ── HTTPS Certificate Inspector ───────────────────────────────────
    val httpsCertHost: String? = null,
    val httpsCertPort: String? = null,

    // ── Settings / Network, Custom DNS & Proxy PAC ────────────────────
    val ipv6DnsResolution: Boolean? = null,
    val ipv4DnsResolution: Boolean? = null,
    val dnsServerEnabled: Boolean? = null,
    val dnsServer: String? = null,
    val proxyEnabled: Boolean? = null,
    val proxyPacUrl: String? = null,
    val proxyLoggingEnabled: Boolean? = null,

    // ── Bulk Actions (zero-touch provisioning) ────────────────────────
    /** Inline Bulk Actions JSON payload pushed via MDM. */
    val bulkActionsJson: String? = null,
    /** When true, auto-executes the loaded Bulk Actions config without user interaction. */
    val bulkActionsAutoRun: Boolean = false,
    /** Tracks whether [bulkActionsAutoRun] was explicitly provided in the restrictions bundle. */
    val bulkActionsAutoRunSet: Boolean = false,
    /** When true, keeps the device screen awake while Bulk Actions are running. */
    val bulkActionsKeepScreenOn: Boolean? = null,

    // ── Diagnostics & App Logging ─────────────────────────────────────
    val appLoggingEnabled: Boolean? = null,
    val appVerboseLoggingEnabled: Boolean? = null,

    // ── Managed Presets ───────────────────────────────────────────────
    /** JSON payload delivering administrator-owned read-only presets. */
    val presetsJson: String? = null,

    // ── General / Language ────────────────────────────────────────────
    /** Optional language override (`system`, `en`, `fr`). */
    val appLanguage: String? = null,
) {
    /**
     * Returns true if any of the 22 MDM configuration fields has been set.
     */
    fun hasAnyConfig(): Boolean =
        !ntpServer.isNullOrBlank() ||
        !ntpPort.isNullOrBlank() ||
        !digServer.isNullOrBlank() ||
        !digFqdn.isNullOrBlank() ||
        !pingHost.isNullOrBlank() ||
        !portScannerHost.isNullOrBlank() ||
        !httpsCertHost.isNullOrBlank() ||
        !httpsCertPort.isNullOrBlank() ||
        ipv6DnsResolution != null ||
        ipv4DnsResolution != null ||
        dnsServerEnabled != null ||
        !dnsServer.isNullOrBlank() ||
        proxyEnabled != null ||
        !proxyPacUrl.isNullOrBlank() ||
        proxyLoggingEnabled != null ||
        !bulkActionsJson.isNullOrBlank() ||
        bulkActionsAutoRunSet ||
        bulkActionsAutoRun ||
        bulkActionsKeepScreenOn != null ||
        appLoggingEnabled != null ||
        appVerboseLoggingEnabled != null ||
        !presetsJson.isNullOrBlank() ||
        !appLanguage.isNullOrBlank()
}

/**
 * Collects a single nullable key from [ManagedConfigRepository.configFlow] inside [scope],
 * only reacting when that specific key changes ([distinctUntilChanged]).
 *
 * `null` values are ignored *after* [distinctUntilChanged] so that clearing a key leaves the
 * user's current field value intact, while later re-pushing the same non-null value still applies.
 */
inline fun <T> ManagedConfigRepository.collectKey(
    scope: CoroutineScope,
    crossinline selector: (ManagedConfig) -> T?,
    crossinline onValue: suspend (T) -> Unit,
) {
    scope.launch {
        configFlow
            .map { selector(it) }
            .distinctUntilChanged()
            .collect { value ->
                if (value != null) {
                    onValue(value)
                }
            }
    }
}

/**
 * Repository that bridges Android's [RestrictionsManager] with the app's MVVM architecture.
 *
 * Responsibilities:
 *   - Reads the current managed configuration once at construction.
 *   - Exposes [configFlow] — a [StateFlow] of [ManagedConfig] — for reactive consumption.
 *   - Registers a [BroadcastReceiver] for [Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED]
 *     so that live MDM pushes update [configFlow] instantly without restarting the app.
 *
 * Non-managed devices: [RestrictionsManager.getApplicationRestrictions] returns an empty
 * [android.os.Bundle], which maps to [ManagedConfig] with all fields null/default —
 * completely transparent to the rest of the app.
 *
 * Lifecycle: call [unregister] when the repository is no longer needed (e.g., ViewModel
 * onCleared) to avoid a BroadcastReceiver leak.
 */
class ManagedConfigRepository(
    private val context: Context,
    private val isProcessSingleton: Boolean = false,
) {

    private val restrictionsManager =
        context.getSystemService(Context.RESTRICTIONS_SERVICE) as RestrictionsManager

    private val _configFlow = MutableStateFlow(readConfig())
    val configFlow: StateFlow<ManagedConfig> = _configFlow.asStateFlow()

    /**
     * Returns true when the app is operating under active MDM-pushed restrictions.
     * Useful for the Device Info screen "App is managed" indicator.
     */
    val isAppManaged: Boolean
        get() = try {
            currentRestrictionsBundle().size() > 0
        } catch (_: Exception) {
            false
        }

    /**
     * Returns true if MDM configuration has been received (via restrictions bundle or active config).
     */
    val hasMdmConfig: Boolean
        get() = try {
            val bundle = currentRestrictionsBundle()
            bundle.size() > 0 || configFlow.value.hasAnyConfig()
        } catch (_: Exception) {
            configFlow.value.hasAnyConfig()
        }

    private val _isAppManagedFlow = MutableStateFlow(hasMdmConfig)
    val isAppManagedFlow: StateFlow<Boolean> = _isAppManagedFlow.asStateFlow()

    // ── BroadcastReceiver for live restriction changes ────────────────

    private val restrictionsChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED) {
                refreshConfig()
            }
        }
    }

    /**
     * Re-reads active application restrictions and publishes updated state to [configFlow] and
     * [isAppManagedFlow]. Invoked on [Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED] broadcasts
     * and by instrumented tests simulating live policy updates.
     */
    internal fun refreshConfig() {
        val updated = readConfig()
        _configFlow.value = updated
        _isAppManagedFlow.value = hasMdmConfig
        AppLogger.i(
            LogCategory.MDM,
            "Managed configuration updated (active=${hasMdmConfig})",
        )
    }

    init {
        registerActiveInstance(this)
        val filter = IntentFilter(Intent.ACTION_APPLICATION_RESTRICTIONS_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(
                restrictionsChangedReceiver,
                filter,
                Context.RECEIVER_NOT_EXPORTED,
            )
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(restrictionsChangedReceiver, filter)
        }
    }

    /**
     * Unregisters the [BroadcastReceiver]. Call from [androidx.lifecycle.ViewModel.onCleared].
     *
     * No-op when [isProcessSingleton] is `true` so individual ViewModel teardown does not
     * permanently unsubscribe the process-wide singleton receiver.
     */
    fun unregister() {
        if (isProcessSingleton) return
        unregisterForReset()
    }

    /** Unconditionally unregisters the receiver during test/container resets. */
    internal fun unregisterForReset() {
        unregisterActiveInstance(this)
        try {
            context.unregisterReceiver(restrictionsChangedReceiver)
        } catch (_: IllegalArgumentException) {
            // Receiver was never registered (e.g., in unit tests) — safe to ignore.
        }
    }

    // ── Private helpers ───────────────────────────────────────────────

    private fun currentRestrictionsBundle(): Bundle =
        restrictionsBundleOverride?.invoke() ?: restrictionsManager.applicationRestrictions

    private fun readConfig(): ManagedConfig {
        val bundle = currentRestrictionsBundle()
        return ManagedConfig(
            // NTP
            ntpServer           = bundle.getString("ntp_default_server")?.takeIfNotBlank(),
            ntpPort             = bundle.getString("ntp_default_port")?.takeIfNotBlank(),
            // DIG
            digServer           = bundle.getString("dig_default_server")?.takeIfNotBlank(),
            digFqdn             = bundle.getString("dig_default_fqdn")?.takeIfNotBlank(),
            // Ping
            pingHost            = bundle.getString("ping_default_host")?.takeIfNotBlank(),
            // Port Scanner
            portScannerHost     = bundle.getString("port_scanner_default_host")?.takeIfNotBlank(),
            // HTTPS Cert
            httpsCertHost       = bundle.getString("https_cert_default_host")?.takeIfNotBlank(),
            httpsCertPort       = bundle.getString("https_cert_default_port")?.takeIfNotBlank(),
            // Settings — Network & Proxy PAC (nullable Booleans: only non-null when explicitly pushed)
            ipv6DnsResolution   = if (bundle.containsKey("ipv6_dns_resolution"))
                                      bundle.getBoolean("ipv6_dns_resolution") else null,
            ipv4DnsResolution   = if (bundle.containsKey("ipv4_dns_resolution"))
                                      bundle.getBoolean("ipv4_dns_resolution") else null,
            dnsServerEnabled    = if (bundle.containsKey("dns_server_enabled"))
                                      bundle.getBoolean("dns_server_enabled") else null,
            dnsServer           = bundle.getString("dns_server")?.takeIfNotBlank(),
            proxyEnabled        = if (bundle.containsKey("proxy_enabled"))
                                      bundle.getBoolean("proxy_enabled") else null,
            proxyPacUrl         = bundle.getString("proxy_pac_url")?.takeIfNotBlank(),
            proxyLoggingEnabled = if (bundle.containsKey("proxy_logging_enabled"))
                                      bundle.getBoolean("proxy_logging_enabled") else null,
            // Bulk Actions
            bulkActionsJson     = bundle.getString("bulk_actions_json")?.takeIfNotBlank(),
            bulkActionsAutoRun  = bundle.getBoolean("bulk_actions_auto_run", false),
            bulkActionsAutoRunSet = bundle.containsKey("bulk_actions_auto_run"),
            bulkActionsKeepScreenOn = if (bundle.containsKey("bulk_actions_keep_screen_on"))
                                          bundle.getBoolean("bulk_actions_keep_screen_on") else null,
            // Diagnostics & App Logging
            appLoggingEnabled   = if (bundle.containsKey("app_logging_enabled"))
                                      bundle.getBoolean("app_logging_enabled") else null,
            appVerboseLoggingEnabled = if (bundle.containsKey("app_verbose_logging_enabled"))
                                      bundle.getBoolean("app_verbose_logging_enabled") else null,
            // Managed Presets
            presetsJson         = bundle.getString("presets_json")?.takeIfNotBlank(),
            // General / Language
            appLanguage         = bundle.getString("app_language")?.takeIfNotBlank(),
        )
    }

    private fun String.takeIfNotBlank(): String? = takeIf { it.isNotBlank() }

    companion object {
        private val instancesLock = Any()
        private val activeInstances =
            Collections.newSetFromMap(WeakHashMap<ManagedConfigRepository, Boolean>())

        private fun registerActiveInstance(repo: ManagedConfigRepository) {
            synchronized(instancesLock) {
                activeInstances.add(repo)
            }
        }

        private fun unregisterActiveInstance(repo: ManagedConfigRepository) {
            synchronized(instancesLock) {
                activeInstances.remove(repo)
            }
        }

        /**
         * Optional hook used exclusively by instrumented tests to simulate [RestrictionsManager]
         * bundles without requiring Device Owner privileges. Always `null` in production.
         */
        @Volatile
        internal var restrictionsBundleOverride: (() -> Bundle)? = null
            set(value) {
                field = value
                notifyRestrictionsChangedForTesting()
            }

        /**
         * Notifies all active [ManagedConfigRepository] instances to re-read restrictions in
         * instrumented tests (since `ACTION_APPLICATION_RESTRICTIONS_CHANGED` is a protected
         * system broadcast that non-system test APKs cannot send via `Context.sendBroadcast`).
         */
        internal fun notifyRestrictionsChangedForTesting() {
            val snapshot = synchronized(instancesLock) { activeInstances.toList() }
            snapshot.forEach { it.refreshConfig() }
        }
    }
}
