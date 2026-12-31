package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.logging.LoggingConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguageManager
import io.github.mobilutils.ntp_dig_ping_more.settings.CustomDnsConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MdmStartupSynchronizerTest {

    private lateinit var appContext: Context
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var managedConfigRepo: ManagedConfigRepository
    private lateinit var container: AppContainer
    private lateinit var appLogger: AppLogger
    private lateinit var mdmFlow: MutableStateFlow<ManagedConfig>

    @Before
    fun setUp() {
        mockkObject(AppLanguageManager)
        appContext = mockk(relaxed = true)
        settingsRepo = mockk(relaxed = true)
        managedConfigRepo = mockk(relaxed = true)
        container = mockk(relaxed = true)
        appLogger = mockk(relaxed = true)
        mdmFlow = MutableStateFlow(ManagedConfig())

        every { container.settingsRepository } returns settingsRepo
        every { container.managedConfigRepository } returns managedConfigRepo
        every { container.proxyPacLogger } returns mockk(relaxed = true)
        every { managedConfigRepo.configFlow } returns mdmFlow

        coEvery { settingsRepo.proxyConfigFlow } returns flowOf(ProxyConfig(loggingEnabled = false))
        coEvery { settingsRepo.loggingConfigFlow } returns flowOf(LoggingConfig())
        coEvery { settingsRepo.customDnsConfigFlow } returns flowOf(CustomDnsConfig())
        coEvery { settingsRepo.appLanguageFlow } returns flowOf(AppLanguage.Default)

        every { AppLanguageManager.readSystemAppLocale(appContext) } returns null
        every { AppLanguageManager.readCachedLanguage(appContext) } returns AppLanguage.Default
        every { AppLanguageManager.readEffectiveLanguage(appContext) } returns AppLanguage.Default
        every { AppLanguageManager.applyLanguage(appContext, any()) } returns true
    }

    @After
    fun tearDown() {
        unmockkObject(AppLanguageManager)
    }

    @Test
    fun `ipv6_dns_resolution takes precedence over ipv4_dns_resolution and logs MDM warning`() = runTest {
        mdmFlow.value = ManagedConfig(
            ipv6DnsResolution = true,
            ipv4DnsResolution = true,
        )

        val shouldRecreate = MdmStartupSynchronizer.syncOnStartup(appContext, container, appLogger, "4.15")

        assertFalse(shouldRecreate)
        coVerify { settingsRepo.updateIpv6DnsResolution(true) }
        coVerify(exactly = 0) { settingsRepo.updateIpv4DnsResolution(true) }
        verify {
            appLogger.w(
                LogCategory.MDM,
                match { it.contains("ipv6_dns_resolution") && it.contains("ipv4_dns_resolution") },
            )
        }
    }

    @Test
    fun `invalid MDM dns_server is ignored with warning while valid dns_server is persisted`() = runTest {
        mdmFlow.value = ManagedConfig(dnsServer = "not-an-ip-literal")

        MdmStartupSynchronizer.syncOnStartup(appContext, container, appLogger, "4.15")

        verify {
            appLogger.w(LogCategory.MDM, match { it.contains("Ignoring invalid MDM dns_server") })
        }
        coVerify(exactly = 0) { settingsRepo.saveCustomDnsConfig(any()) }

        mdmFlow.value = ManagedConfig(dnsServer = "1.1.1.1")
        MdmStartupSynchronizer.syncOnStartup(appContext, container, appLogger, "4.15")

        coVerify {
            settingsRepo.saveCustomDnsConfig(
                CustomDnsConfig(enabled = true, server = "1.1.1.1", lastTested = 0L, lastTestResult = null),
            )
        }
    }

    @Test
    fun `MDM app_language change returns true when not handled by system and effective language changed`() = runTest {
        mdmFlow.value = ManagedConfig(appLanguage = "fr")
        every { AppLanguageManager.readEffectiveLanguage(appContext) } returns AppLanguage.ENGLISH
        every { AppLanguageManager.applyLanguage(appContext, AppLanguage.FRENCH) } returns false

        val shouldRecreate = MdmStartupSynchronizer.syncOnStartup(appContext, container, appLogger, "4.15")

        assertTrue(shouldRecreate)
        coVerify { settingsRepo.updateAppLanguage(AppLanguage.FRENCH) }
        verify { AppLanguageManager.applyLanguage(appContext, AppLanguage.FRENCH) }
    }
}
