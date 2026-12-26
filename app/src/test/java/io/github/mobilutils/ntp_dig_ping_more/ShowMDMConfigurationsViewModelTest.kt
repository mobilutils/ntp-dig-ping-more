package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShowMDMConfigurationsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val expected22Keys = listOf(
        "ntp_default_server",
        "ntp_default_port",
        "dig_default_server",
        "dig_default_fqdn",
        "ping_default_host",
        "port_scanner_default_host",
        "https_cert_default_host",
        "https_cert_default_port",
        "ipv6_dns_resolution",
        "ipv4_dns_resolution",
        "dns_server_enabled",
        "dns_server",
        "proxy_enabled",
        "proxy_pac_url",
        "proxy_logging_enabled",
        "bulk_actions_json",
        "bulk_actions_auto_run",
        "bulk_actions_keep_screen_on",
        "app_logging_enabled",
        "app_verbose_logging_enabled",
        "presets_json",
        "app_language",
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initialState_containsExactly22FieldsFromAppRestrictions`() = runTest {
        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = null)
        val state = viewModel.uiState.value

        assertEquals(22, state.totalCount)
        assertEquals(22, state.allFields.size)

        val actualKeys = state.allFields.map { it.key }
        assertEquals(expected22Keys, actualKeys)
        assertFalse(actualKeys.contains("bulk_actions_url"))
    }

    @Test
    fun `initialState_unmanaged_allFieldsNotSet`() = runTest {
        val configFlow = MutableStateFlow(ManagedConfig())
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { this@mockk.configFlow } returns configFlow
            every { hasMdmConfig } returns false
            every { isAppManagedFlow } returns MutableStateFlow(false)
        }

        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isManaged)
        assertEquals(0, state.configuredCount)
        assertEquals(22, state.displayedFields.size)
        assertTrue(state.allFields.all { !it.isSet })
    }

    @Test
    fun `initialState_configuredFields_correctValuesAndStatus`() = runTest {
        val config = ManagedConfig(
            ntpServer = "time.apple.com",
            ntpPort = "123",
            digServer = "1.1.1.1",
            pingHost = "192.168.1.1",
            proxyEnabled = true,
            bulkActionsAutoRun = true,
            bulkActionsAutoRunSet = true,
        )
        val configFlow = MutableStateFlow(config)
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { this@mockk.configFlow } returns configFlow
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }

        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.isManaged)
        assertEquals(6, state.configuredCount)

        val ntpServerField = state.allFields.first { it.key == "ntp_default_server" }
        assertTrue(ntpServerField.isSet)
        assertEquals("time.apple.com", ntpServerField.value)

        val pingHostField = state.allFields.first { it.key == "ping_default_host" }
        assertTrue(pingHostField.isSet)
        assertEquals("192.168.1.1", pingHostField.value)

        val proxyEnabledField = state.allFields.first { it.key == "proxy_enabled" }
        assertTrue(proxyEnabledField.isSet)
        assertEquals("true", proxyEnabledField.value)

        val autoRunField = state.allFields.first { it.key == "bulk_actions_auto_run" }
        assertTrue(autoRunField.isSet)
        assertEquals("true", autoRunField.value)

        val digFqdnField = state.allFields.first { it.key == "dig_default_fqdn" }
        assertFalse(digFqdnField.isSet)
        assertEquals(null, digFqdnField.value)
    }

    @Test
    fun `filter_all_configured_notSet`() = runTest {
        val config = ManagedConfig(
            ntpServer = "pool.ntp.org",
            digServer = "8.8.8.8",
        )
        val configFlow = MutableStateFlow(config)
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { this@mockk.configFlow } returns configFlow
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }

        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        // Filter ALL
        assertEquals(22, viewModel.uiState.value.displayedFields.size)

        // Filter CONFIGURED
        viewModel.setFilter(ShowMdmConfigFilter.CONFIGURED)
        val configuredFields = viewModel.uiState.value.displayedFields
        assertEquals(2, configuredFields.size)
        assertTrue(configuredFields.all { it.isSet })
        assertTrue(configuredFields.any { it.key == "ntp_default_server" })
        assertTrue(configuredFields.any { it.key == "dig_default_server" })

        // Filter NOT_SET
        viewModel.setFilter(ShowMdmConfigFilter.NOT_SET)
        val notSetFields = viewModel.uiState.value.displayedFields
        assertEquals(20, notSetFields.size)
        assertTrue(notSetFields.all { !it.isSet })
    }

    @Test
    fun `searchQuery_filtersFieldsByKeyAndValue`() = runTest {
        val config = ManagedConfig(
            ntpServer = "custom.ntp.server",
            digServer = "8.8.8.8",
        )
        val configFlow = MutableStateFlow(config)
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { this@mockk.configFlow } returns configFlow
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }

        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        // Search key
        viewModel.setSearchQuery("proxy")
        val proxyResults = viewModel.uiState.value.displayedFields
        assertEquals(3, proxyResults.size)
        assertTrue(proxyResults.all { it.key.contains("proxy") })

        // Search value
        viewModel.setSearchQuery("custom.ntp.server")
        val valueResults = viewModel.uiState.value.displayedFields
        assertEquals(1, valueResults.size)
        assertEquals("ntp_default_server", valueResults[0].key)

        // Search non-existent
        viewModel.setSearchQuery("non_existent_query_xyz")
        assertTrue(viewModel.uiState.value.displayedFields.isEmpty())
    }

    @Test
    fun `liveUpdate_configFlowUpdatesUiState`() = runTest {
        val flow = MutableStateFlow(ManagedConfig())
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { this@mockk.configFlow } returns flow
            every { hasMdmConfig } returns false
            every { isAppManagedFlow } returns MutableStateFlow(false)
        }

        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, viewModel.uiState.value.configuredCount)

        // Live MDM push
        every { mockRepo.hasMdmConfig } returns true
        flow.value = ManagedConfig(ntpServer = "time.cloudflare.com")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.configuredCount)
        val ntpField = viewModel.uiState.value.allFields.first { it.key == "ntp_default_server" }
        assertTrue(ntpField.isSet)
        assertEquals("time.cloudflare.com", ntpField.value)
    }

    @Test
    fun `generateExportText_formatsAllCategoriesAndFields`() {
        val config = ManagedConfig(ntpServer = "time.cloudflare.com", proxyEnabled = false)
        val configFlow = MutableStateFlow(config)
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { this@mockk.configFlow } returns configFlow
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }

        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        val mockContext = mockk<Context>(relaxed = true) {
            every { getString(any()) } answers { "Localized_${firstArg<Int>()}" }
        }

        val exportText = viewModel.generateExportText(mockContext)
        assertNotNull(exportText)
        assertTrue(exportText.contains("NTP DIG PING MORE - MDM Configuration"))
        assertTrue(exportText.contains("ntp_default_server"))
        assertTrue(exportText.contains("time.cloudflare.com"))
        assertTrue(exportText.contains("proxy_enabled"))
        assertTrue(exportText.contains("bulk_actions_auto_run"))
        assertFalse(exportText.contains("bulk_actions_url"))
    }

    @Test
    fun `bulkActionsJson_redactsSensitiveCurlHeadersInDisplayAndExport`() = runTest {
        val rawBulk = """{"timeout":10,"run":{"health":"curl -H \"Authorization: Bearer my-mdm-secret\" -H \"X-Probe: ok\" https://api.corp/health"}}"""
        val config = ManagedConfig(bulkActionsJson = rawBulk)
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { this@mockk.configFlow } returns MutableStateFlow(config)
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }

        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        val bulkField = viewModel.uiState.value.allFields.first { it.key == "bulk_actions_json" }
        assertNotNull(bulkField.value)
        assertFalse(bulkField.value!!.contains("my-mdm-secret"))
        assertTrue(bulkField.value!!.contains("Authorization: [REDACTED]"))
        assertTrue(bulkField.value!!.contains("X-Probe: ok"))

        val mockContext = mockk<Context>(relaxed = true) {
            every { getString(any()) } answers { "Localized_${firstArg<Int>()}" }
        }
        val exported = viewModel.generateExportText(mockContext)
        assertFalse(exported.contains("my-mdm-secret"))
        assertTrue(exported.contains("Authorization: [REDACTED]"))
    }

    @Test
    fun `presetsJson_redactsSensitiveCurlHeadersWhenExportable`() = runTest {
        val rawPresets = """
            {
              "schemaVersion": 1,
              "presets": {
                "curl": [
                  {
                    "id": "api_health",
                    "name": "API Health",
                    "url": "https://api.corp.example.com/health",
                    "headers": [
                      {"name": "Authorization", "value": "Bearer super-secret-token"},
                      {"name": "X-Probe", "value": "ok"}
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(ManagedConfig(presetsJson = rawPresets))
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }

        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        val presetsField = viewModel.uiState.value.allFields.first { it.key == "presets_json" }
        assertNotNull(presetsField.value)
        assertFalse(presetsField.value!!.contains("super-secret-token"))
        assertTrue(presetsField.value!!.contains("[REDACTED]"))
        assertTrue(presetsField.value!!.contains("X-Probe"))
    }

    @Test
    fun `presetsJson_withNonExportablePresetRedactsEntirePayloadInViewerAndExport`() = runTest {
        val rawPresets = """
            {
              "schemaVersion": 1,
              "presets": {
                "ntp": [
                  {"id": "corp_ntp", "name": "Corp NTP", "server": "ntp.secret.internal", "exportable": false}
                ],
                "curl": [
                  {
                    "id": "secret_api",
                    "name": "Secret API",
                    "url": "https://secret.corp.internal/token",
                    "headers": {"Authorization": "Bearer secret-123"},
                    "exportable": true
                  }
                ]
              }
            }
        """.trimIndent()
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(ManagedConfig(presetsJson = rawPresets))
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }

        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        val presetsField = viewModel.uiState.value.allFields.first { it.key == "presets_json" }
        assertNotNull(presetsField.value)
        assertFalse(presetsField.value!!.contains("ntp.secret.internal"))
        assertFalse(presetsField.value!!.contains("secret.corp.internal"))
        assertFalse(presetsField.value!!.contains("secret-123"))
        assertTrue(presetsField.value!!.contains("2 preset(s) across 2 tool(s)"))

        val mockContext = mockk<Context>(relaxed = true) {
            every { getString(any()) } answers { "Localized_${firstArg<Int>()}" }
        }
        val exported = viewModel.generateExportText(mockContext)
        assertFalse(exported.contains("ntp.secret.internal"))
        assertFalse(exported.contains("secret.corp.internal"))
        assertFalse(exported.contains("secret-123"))
    }

    @Test
    fun `app_language field maps choice value under GENERAL category`() = runTest {
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(ManagedConfig(appLanguage = "fr"))
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }
        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        val field = viewModel.uiState.value.allFields.first { it.key == "app_language" }
        assertEquals("choice", field.type)
        assertEquals("system", field.defaultValue)
        assertEquals("fr", field.value)
        assertTrue(field.isSet)
        assertEquals(MdmFieldCategory.GENERAL, field.category)
        assertTrue(ManagedConfig(appLanguage = "fr").hasAnyConfig())
    }

    @Test
    fun `bulk_actions_keep_screen_on field maps bool value under BULK_ACTIONS category`() = runTest {
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(ManagedConfig(bulkActionsKeepScreenOn = true))
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }
        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        val field = viewModel.uiState.value.allFields.first { it.key == "bulk_actions_keep_screen_on" }
        assertEquals("bool", field.type)
        assertEquals("false", field.defaultValue)
        assertEquals("true", field.value)
        assertTrue(field.isSet)
        assertEquals(MdmFieldCategory.BULK_ACTIONS, field.category)
        assertTrue(ManagedConfig(bulkActionsKeepScreenOn = false).hasAnyConfig())
    }

    @Test
    fun `dns_server_enabled and dns_server map under CUSTOM_DNS category`() = runTest {
        val mockRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(
                ManagedConfig(dnsServerEnabled = false, dnsServer = "10.0.0.53")
            )
            every { hasMdmConfig } returns true
            every { isAppManagedFlow } returns MutableStateFlow(true)
        }
        val viewModel = ShowMDMConfigurationsViewModel(managedConfigRepository = mockRepo)
        testDispatcher.scheduler.advanceUntilIdle()

        val enabledField = viewModel.uiState.value.allFields.first { it.key == "dns_server_enabled" }
        assertEquals("bool", enabledField.type)
        assertEquals("false", enabledField.defaultValue)
        assertEquals("false", enabledField.value)
        assertTrue(enabledField.isSet)
        assertEquals(MdmFieldCategory.CUSTOM_DNS, enabledField.category)

        val serverField = viewModel.uiState.value.allFields.first { it.key == "dns_server" }
        assertEquals(MdmFieldCategory.CUSTOM_DNS, serverField.category)
        assertTrue(ManagedConfig(dnsServerEnabled = false).hasAnyConfig())
    }
}
