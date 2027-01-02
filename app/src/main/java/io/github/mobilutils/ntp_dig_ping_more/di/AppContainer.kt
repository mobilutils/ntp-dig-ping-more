package io.github.mobilutils.ntp_dig_ping_more.di

import android.content.Context
import io.github.mobilutils.ntp_dig_ping_more.AndroidHostResolver
import io.github.mobilutils.ntp_dig_ping_more.BulkRunHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.CurlHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.DigHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.GoogleTimeSyncHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.LanScannerHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.NtpHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.PingHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.PortScannerHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.TracerouteHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.history.ActivityRepository
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.presets.ManagedPresetProvider
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.proxy.AndroidXJsEngine
import io.github.mobilutils.ntp_dig_ping_more.proxy.PacSandboxManager
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import java.io.File

class ToolHistoryStores(appContext: Context) {
    val ntp by lazy { NtpHistoryStore(appContext) }
    val dig by lazy { DigHistoryStore(appContext) }
    val ping by lazy { PingHistoryStore(appContext) }
    val traceroute by lazy { TracerouteHistoryStore(appContext) }
    val portScanner by lazy { PortScannerHistoryStore(appContext) }
    val lanScanner by lazy { LanScannerHistoryStore(appContext) }
    val googleTimeSync by lazy { GoogleTimeSyncHistoryStore(appContext) }
    val httpsCert by lazy { HttpsCertHistoryStore(appContext) }
    val curl by lazy { CurlHistoryStore(appContext) }
    val bulkRuns by lazy { BulkRunHistoryStore(appContext) }

    suspend fun clearAllHistories() {
        ntp.clear()
        dig.clear()
        ping.clear()
        traceroute.clear()
        portScanner.clear()
        lanScanner.clear()
        googleTimeSync.clear()
        httpsCert.clear()
        curl.clear()
        bulkRuns.clear()
    }
}

class AppContainer private constructor(context: Context) {
    val appContext: Context = context.applicationContext

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
    val managedConfigRepository: ManagedConfigRepository by lazy {
        ManagedConfigRepository(appContext, isProcessSingleton = true)
    }
    val hostResolver: AndroidHostResolver by lazy {
        AndroidHostResolver(
            context = appContext,
            dnsServerProvider = { SettingsRepository.resolveDnsServerSpec(settingsRepository) },
        )
    }
    val pacSandboxManager: PacSandboxManager by lazy { PacSandboxManager() }
    val proxyResolver: ProxyResolver by lazy {
        ProxyResolver(
            settingsRepository = settingsRepository,
            jsEngine = AndroidXJsEngine(
                context = appContext,
                hostResolver = hostResolver,
                sandboxManager = pacSandboxManager,
            ),
            logger = proxyPacLogger,
            appContext = appContext,
            hostResolver = hostResolver,
        )
    }
    val historyStores: ToolHistoryStores by lazy { ToolHistoryStores(appContext) }
    val activityRepository: ActivityRepository by lazy { ActivityRepository(historyStores) }

    // Dynamic getters delegate to existing singletons so their *.resetInstance() test hooks stay authoritative.
    val appLogger: AppLogger
        get() = AppLogger.getInstance(File(appContext.filesDir, "app-logs.log"))
    val proxyPacLogger: ProxyPacLogger
        get() = ProxyPacLogger.getInstance(File(appContext.filesDir, "proxypac-logs.txt"))
    val presetRepository: PresetRepository
        get() = PresetRepository.getInstance(appContext)
    val managedPresetProvider: ManagedPresetProvider
        get() = ManagedPresetProvider.getInstance(appContext)

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun getInstance(context: Context): AppContainer =
            instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }

        internal fun resetInstance() {
            synchronized(this) {
                instance?.managedConfigRepository?.unregisterForReset()
                instance = null
            }
        }
    }
}
