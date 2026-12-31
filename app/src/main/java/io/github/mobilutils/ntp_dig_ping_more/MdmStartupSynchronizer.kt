package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguageManager
import kotlinx.coroutines.flow.first

/**
 * Synchronizes persisted user settings with MDM Managed Configuration on cold startup.
 *
 * Strictly uses an application [Context] (never stores or accepts an `Activity`).
 */
internal object MdmStartupSynchronizer {

    /**
     * Refreshes MDM restrictions, reconciles logging, DNS family, custom DNS, keep-screen-on,
     * and app language preferences, and logs startup metadata.
     *
     * @return `true` when the calling `Activity` should call `recreate()` to apply a newly
     *         pushed MDM language change on pre-API-33 devices without system locale handling.
     */
    suspend fun syncOnStartup(
        appContext: Context,
        container: AppContainer,
        appLogger: AppLogger,
        versionName: String,
    ): Boolean {
        val settingsRepo = container.settingsRepository
        val loggingEnabled = settingsRepo
            .proxyConfigFlow
            .first()
            .loggingEnabled
        container.proxyPacLogger.enabled = loggingEnabled

        val loggingConfig = settingsRepo.loggingConfigFlow.first()
        container.managedConfigRepository.refreshConfig()
        val mdmConfig = container.managedConfigRepository.configFlow.value
        val effectiveEnabled = mdmConfig.appLoggingEnabled ?: loggingConfig.enabled
        val effectiveVerbose = mdmConfig.appVerboseLoggingEnabled ?: loggingConfig.verboseEnabled
        if (mdmConfig.appLoggingEnabled != null && mdmConfig.appLoggingEnabled != loggingConfig.enabled) {
            settingsRepo.updateAppLoggingEnabled(mdmConfig.appLoggingEnabled)
        }
        if (mdmConfig.appVerboseLoggingEnabled != null && mdmConfig.appVerboseLoggingEnabled != loggingConfig.verboseEnabled) {
            settingsRepo.updateVerboseLoggingEnabled(mdmConfig.appVerboseLoggingEnabled)
        }
        if (mdmConfig.bulkActionsKeepScreenOn != null) {
            settingsRepo.updateBulkActionsKeepScreenOn(mdmConfig.bulkActionsKeepScreenOn)
        }
        val mdmIpv6 = mdmConfig.ipv6DnsResolution
        val mdmIpv4 = if (mdmIpv6 == true && mdmConfig.ipv4DnsResolution == true) {
            appLogger.w(
                LogCategory.MDM,
                "MDM pushed both ipv6_dns_resolution and ipv4_dns_resolution as true; ipv6_dns_resolution takes precedence",
            )
            false
        } else {
            mdmConfig.ipv4DnsResolution
        }
        if (mdmIpv6 == true) {
            settingsRepo.updateIpv6DnsResolution(true)
        } else if (mdmIpv4 == true) {
            settingsRepo.updateIpv4DnsResolution(true)
        } else {
            if (mdmIpv6 == false) settingsRepo.updateIpv6DnsResolution(false)
            if (mdmIpv4 == false) settingsRepo.updateIpv4DnsResolution(false)
        }
        val validMdmDns = mdmConfig.dnsServer?.let { rawMdmDns ->
            val trimmed = rawMdmDns.trim()
            if (DnsServerSpec.parse(trimmed, DnsServerSource.APP_SETTINGS) != null) {
                trimmed
            } else {
                appLogger.w(
                    LogCategory.MDM,
                    "Ignoring invalid MDM dns_server value: \"$trimmed\"",
                )
                null
            }
        }
        val targetMdmDnsEnabled = when {
            mdmConfig.dnsServerEnabled != null -> mdmConfig.dnsServerEnabled
            validMdmDns != null -> true
            else -> null
        }
        if (validMdmDns != null || targetMdmDnsEnabled != null) {
            val currentDnsConfig = settingsRepo.customDnsConfigFlow.first()
            val nextServer = validMdmDns ?: currentDnsConfig.server
            val nextEnabled = targetMdmDnsEnabled ?: currentDnsConfig.enabled
            val serverChanged = validMdmDns != null && validMdmDns != currentDnsConfig.server
            if (serverChanged || nextEnabled != currentDnsConfig.enabled) {
                settingsRepo.saveCustomDnsConfig(
                    currentDnsConfig.copy(
                        enabled = nextEnabled,
                        server = nextServer,
                        lastTested = if (serverChanged) 0L else currentDnsConfig.lastTested,
                        lastTestResult = if (serverChanged) null else currentDnsConfig.lastTestResult,
                    )
                )
            }
        }
        appLogger.applyConfig(
            loggingConfig.copy(
                enabled = effectiveEnabled,
                verboseEnabled = effectiveVerbose,
            )
        )

        appLogger.i(LogCategory.APP, "Application started (v$versionName)")

        val systemLang = AppLanguageManager.readSystemAppLocale(appContext)
        val persistedLang = settingsRepo.appLanguageFlow.first()
        val mdmLang = mdmConfig.appLanguage?.let { AppLanguage.fromStorageValue(it) }
        if (mdmLang != null && mdmLang != persistedLang) {
            val previousEffective = AppLanguageManager.readEffectiveLanguage(appContext)
            settingsRepo.updateAppLanguage(mdmLang)
            val handledBySystem = AppLanguageManager.applyLanguage(appContext, mdmLang)
            return !handledBySystem && mdmLang != previousEffective
        } else if (systemLang != null && systemLang != persistedLang) {
            settingsRepo.updateAppLanguage(systemLang)
            AppLanguageManager.applyLanguage(appContext, systemLang)
        } else if (systemLang == null) {
            val cachedLang = AppLanguageManager.readCachedLanguage(appContext)
            if (persistedLang != cachedLang) {
                AppLanguageManager.applyLanguage(appContext, persistedLang)
            }
        }
        return false
    }
}
