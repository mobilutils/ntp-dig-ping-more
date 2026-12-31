package io.github.mobilutils.ntp_dig_ping_more.presets

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository
import io.github.mobilutils.ntp_dig_ping_more.BulkActionsViewModel
import io.github.mobilutils.ntp_dig_ping_more.BulkCommandError
import io.github.mobilutils.ntp_dig_ping_more.BulkCommandSuccess
import io.github.mobilutils.ntp_dig_ping_more.BulkConfigParser
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class BulkPresetExpanderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        ManagedPresetProvider.resetInstance()
        Dispatchers.resetMain()
    }

    private suspend fun TestScope.awaitUntil(predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000L
        advanceUntilIdle()
        while (!predicate() && System.currentTimeMillis() < deadline) {
            withContext(Dispatchers.Default) { delay(15) }
            advanceUntilIdle()
        }
    }

    private fun sampleCatalog(): PresetCatalog = PresetCatalog(
        presets = listOf(
            Preset(
                id = "corp-ping",
                name = "Corp Ping",
                feature = PresetFeature.PING,
                source = PresetSource.MDM,
                configuration = PingPresetConfig("10.0.0.1"),
                ipv6 = true,
            ),
            Preset(
                id = "corp-ntp",
                name = "Corp NTP",
                feature = PresetFeature.NTP,
                source = PresetSource.LOCAL,
                configuration = NtpPresetConfig("ntp.corp.local", 1123),
            ),
            Preset(
                id = "default-ntp",
                name = "Default Port NTP",
                feature = PresetFeature.NTP,
                source = PresetSource.LOCAL,
                configuration = NtpPresetConfig("pool.ntp.org", 123),
            ),
            Preset(
                id = "corp-dig",
                name = "Corp DIG",
                feature = PresetFeature.DIG,
                source = PresetSource.LOCAL,
                configuration = DigPresetConfig("10.0.0.53", "intranet.corp"),
            ),
            Preset(
                id = "blank-dig",
                name = "Blank Server DIG",
                feature = PresetFeature.DIG,
                source = PresetSource.LOCAL,
                configuration = DigPresetConfig("", "example.com"),
            ),
            Preset(
                id = "corp-scan",
                name = "Corp UDP Scan",
                feature = PresetFeature.PORT_SCANNER,
                source = PresetSource.LOCAL,
                configuration = PortScanPresetConfig("scan.corp.local", "53,123,500-501", PortScannerProtocol.UDP),
            ),
            Preset(
                id = "corp-cert",
                name = "Corp Cert",
                feature = PresetFeature.HTTPS_CERT,
                source = PresetSource.LOCAL,
                configuration = HttpsCertPresetConfig("sso.corp.local", 8443),
            ),
            Preset(
                id = "corp-trace",
                name = "Corp Trace",
                feature = PresetFeature.TRACEROUTE,
                source = PresetSource.LOCAL,
                configuration = TraceroutePresetConfig("trace.corp.local"),
                ipv6 = true,
            ),
            Preset(
                id = "corp-curl-https",
                name = "Corp Curl HTTPS",
                feature = PresetFeature.CURL,
                source = PresetSource.MDM,
                configuration = CurlPresetConfig(
                    target = "api.corp.local/v1/health",
                    https = true,
                    options = setOf(
                        CurlOption.VERBOSE,
                        CurlOption.HEAD,
                        CurlOption.INCLUDE_HEADERS,
                        CurlOption.FOLLOW_REDIRECTS,
                        CurlOption.INSECURE,
                        CurlOption.TIMING,
                        CurlOption.COMPRESSED,
                    ),
                    resolveTargetMode = false,
                    resolveRules = listOf("api.corp.local:443:10.0.1.10"),
                    headers = listOf("Authorization" to "Bearer secret-token", "X-Env" to "prod"),
                    userAgent = "corp-agent/1.0",
                ),
            ),
            Preset(
                id = "corp-curl-http",
                name = "Corp Curl Plain HTTP",
                feature = PresetFeature.CURL,
                source = PresetSource.LOCAL,
                configuration = CurlPresetConfig(
                    target = "internal.corp.local/status",
                    https = false,
                ),
            ),
        )
    )

    @Test
    fun `expand_coversAllSevenToolsAndPreservesCurlHttpsScheme`() {
        val catalog = sampleCatalog()

        val ping = BulkPresetExpander.expand("ping -c 3 --preset corp-ping", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("ping --ipv6 -c 3 10.0.0.1", ping.expandedCommand)

        val ntpCustomPort = BulkPresetExpander.expand("ntp --preset corp-ntp", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("ntp -p 1123 ntp.corp.local", ntpCustomPort.expandedCommand)

        val ntpDefaultPort = BulkPresetExpander.expand("ntp --preset default-ntp", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("ntp pool.ntp.org", ntpDefaultPort.expandedCommand)

        val digWithServer = BulkPresetExpander.expand("dig --preset corp-dig", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("dig @10.0.0.53 intranet.corp", digWithServer.expandedCommand)

        val digWithoutServer = BulkPresetExpander.expand("dig --preset blank-dig", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("dig example.com", digWithoutServer.expandedCommand)

        val scan = BulkPresetExpander.expand("port-scan --preset corp-scan", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("port-scan -u -p 53,123,500-501 scan.corp.local", scan.expandedCommand)

        val cert = BulkPresetExpander.expand("checkcert --preset corp-cert", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("checkcert -p 8443 sso.corp.local", cert.expandedCommand)

        val trace = BulkPresetExpander.expand("tracert --preset corp-trace -m 15", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("tracert --ipv6 -m 15 trace.corp.local", trace.expandedCommand)

        val curlHttps = BulkPresetExpander.expand("curl --preset corp-curl-https", catalog) as BulkPresetExpansionResult.Expanded
        assertTrue(curlHttps.expandedCommand.contains("-vIiLkw"))
        assertTrue(curlHttps.expandedCommand.contains("--compressed"))
        assertTrue(curlHttps.expandedCommand.contains("--resolve api.corp.local:443:10.0.1.10"))
        assertTrue(curlHttps.expandedCommand.contains("-H \"Authorization: Bearer secret-token\""))
        assertTrue(curlHttps.expandedCommand.contains("-H \"X-Env: prod\""))
        assertTrue(curlHttps.expandedCommand.contains("-A corp-agent/1.0"))
        assertTrue(curlHttps.expandedCommand.endsWith("https://api.corp.local/v1/health"))

        val curlHttp = BulkPresetExpander.expand("curl --preset=corp-curl-http", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("curl http://internal.corp.local/status", curlHttp.expandedCommand)

        val resolveTargetCatalog = PresetCatalog(
            presets = listOf(
                Preset(
                    id = "target-resolve-curl",
                    name = "Target Resolve",
                    feature = PresetFeature.CURL,
                    source = PresetSource.LOCAL,
                    configuration = CurlPresetConfig(
                        target = "api.corp.local/v1/health:8443:10.0.1.10,10.0.1.11",
                        https = true,
                        options = setOf(CurlOption.HEAD),
                        resolveTargetMode = true,
                    ),
                )
            )
        )
        val expandedTargetResolve = BulkPresetExpander.expand(
            "curl --preset target-resolve-curl",
            resolveTargetCatalog,
        ) as BulkPresetExpansionResult.Expanded
        assertEquals(
            "curl -I --resolve api.corp.local:8443:10.0.1.10,10.0.1.11 https://api.corp.local:8443/v1/health",
            expandedTargetResolve.expandedCommand,
        )

        val overriddenTargetResolve = BulkPresetExpander.expand(
            "curl --preset target-resolve-curl https://other.example.com/status",
            resolveTargetCatalog,
        ) as BulkPresetExpansionResult.Expanded
        assertEquals(
            "curl -I https://other.example.com/status",
            overriddenTargetResolve.expandedCommand,
        )
    }

    @Test
    fun `expand_respectsDeterministicSourcePriority_MdmThenLocalThenImported`() {
        val catalog = PresetCatalog(
            presets = listOf(
                Preset("shared", "Imported", PresetFeature.PING, PresetSource.IMPORTED, PingPresetConfig("3.3.3.3")),
                Preset("shared", "Local", PresetFeature.PING, PresetSource.LOCAL, PingPresetConfig("2.2.2.2")),
                Preset("shared", "MDM", PresetFeature.PING, PresetSource.MDM, PingPresetConfig("1.1.1.1")),
            )
        )
        val first = BulkPresetExpander.expand("ping --preset shared", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("ping 1.1.1.1", first.expandedCommand)
        assertEquals(PresetSource.MDM, first.resolvedPreset.source)

        val noMdm = PresetCatalog(catalog.presets.filter { it.source != PresetSource.MDM })
        val second = BulkPresetExpander.expand("ping --preset shared", noMdm) as BulkPresetExpansionResult.Expanded
        assertEquals("ping 2.2.2.2", second.expandedCommand)
        assertEquals(PresetSource.LOCAL, second.resolvedPreset.source)

        val onlyImported = PresetCatalog(catalog.presets.filter { it.source == PresetSource.IMPORTED })
        val third = BulkPresetExpander.expand("ping --preset shared", onlyImported) as BulkPresetExpansionResult.Expanded
        assertEquals("ping 3.3.3.3", third.expandedCommand)
        assertEquals(PresetSource.IMPORTED, third.resolvedPreset.source)
    }

    @Test
    fun `expand_cliFlagsAndArgsOverridePresetValues`() {
        val catalog = sampleCatalog()

        // --ipv4 overrides preset.ipv6 == true -> emits explicit --ipv4 flag
        val pingOverride = BulkPresetExpander.expand("ping --preset corp-ping --ipv4 -c 2 8.8.8.8", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("ping --ipv4 -c 2 8.8.8.8", pingOverride.expandedCommand)

        // NTP CLI port & server override
        val ntpOverride = BulkPresetExpander.expand("ntp --preset corp-ntp -p 9123 --ipv6 time.google.com", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("ntp --ipv6 -p 9123 time.google.com", ntpOverride.expandedCommand)

        // Port-scan --tcp & -p override UDP preset
        val scanOverride = BulkPresetExpander.expand("port-scan --preset corp-scan --tcp -p 443", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("port-scan -p 443 scan.corp.local", scanOverride.expandedCommand)

        // DIG CLI @server & fqdn override
        val digOverride = BulkPresetExpander.expand("dig --preset corp-dig @8.8.8.8 override.example", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("dig @8.8.8.8 override.example", digOverride.expandedCommand)

        // Curl CLI merges headers (case-insensitive override) + appends resolve + overrides UA + replaces -k via --secure
        val curlOverride = BulkPresetExpander.expand(
            "curl --preset corp-curl-https --secure -H \"authorization: Bearer cli-token\" -H \"X-Trace: 99\" -A CliAgent/2.0 --resolve api.corp.local:443:127.0.0.1",
            catalog,
        ) as BulkPresetExpansionResult.Expanded
        assertFalse(curlOverride.expandedCommand.contains("-k"))
        assertTrue(curlOverride.expandedCommand.contains("--secure"))
        assertFalse(curlOverride.expandedCommand.contains("secret-token"))
        assertTrue(curlOverride.expandedCommand.contains("-H \"authorization: Bearer cli-token\""))
        assertTrue(curlOverride.expandedCommand.contains("-H \"X-Env: prod\""))
        assertTrue(curlOverride.expandedCommand.contains("-H \"X-Trace: 99\""))
        assertTrue(curlOverride.expandedCommand.contains("-A CliAgent/2.0"))
        assertTrue(curlOverride.expandedCommand.contains("--resolve api.corp.local:443:127.0.0.1"))
    }

    @Test
    fun `expand_missingPresetReturnsCommandError_and_existingSampleCorpusRemainsUnchanged`() {
        val catalog = sampleCatalog()

        val missing = BulkPresetExpander.expand("ping --preset does-not-exist", catalog) as BulkPresetExpansionResult.Error
        assertEquals("Preset 'does-not-exist' not found for ping", missing.errorMessage)

        val unsupported = BulkPresetExpander.expand("sleep --preset foo 5", catalog) as BulkPresetExpansionResult.Error
        assertTrue(unsupported.errorMessage.contains("not supported"))

        val sampleDirs = listOf(
            File("scripts/config-files_bulk-actions"),
            File("../scripts/config-files_bulk-actions"),
        )
        val dir = sampleDirs.firstOrNull { it.isDirectory }
        if (dir != null) {
            BulkConfigParser.skipFileValidation = true
            try {
                dir.listFiles { f -> f.extension == "json" && !f.name.startsWith("blkacts_invalid_") }.orEmpty().forEach { file ->
                    val parsed = BulkConfigParser.parse(file.readText())
                    parsed.commands.values.forEach { cmd ->
                        val res = BulkPresetExpander.expand(cmd, catalog)
                        assertTrue("Expected $file command unchanged: $cmd", res is BulkPresetExpansionResult.Unchanged)
                    }
                }
            } finally {
                BulkConfigParser.skipFileValidation = false
            }
        }
    }

    @Test
    fun `bulkAutoRun_synchronizesInitialMdmPresets_masksHeadersInReport_andIsolatesMissingPresetError`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val dir = tempFolder.newFolder("bulk-mdm-sync")
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            dir.resolve("sel.preferences_pb")
        }
        val presetRepo = PresetRepository(
            store = PresetStore(dir.resolve("personal.json")),
            selectionStore = PresetSelectionStore(ds),
            ioDispatcher = dispatcher,
        )

        val presetsPayload = """
            {
              "schemaVersion": 1,
              "presets": {
                "curl": [
                  {
                    "id": "corp_api",
                    "name": "Corp API",
                    "target": "api.corp.local/status",
                    "https": true,
                    "headers": [{"name": "Authorization", "value": "Bearer top-secret-mdm"}]
                  }
                ]
              }
            }
        """.trimIndent()
        val bulkPayload = """
            {
              "run": {
                "missing_step": "ping --preset missing-id",
                "api_step": "curl --preset corp_api"
              }
            }
        """.trimIndent()

        val configFlow = MutableStateFlow(
            ManagedConfig(
                presetsJson = presetsPayload,
                bulkActionsJson = bulkPayload,
                bulkActionsAutoRun = true,
                bulkActionsAutoRunSet = true,
            )
        )
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { this@mockk.configFlow } returns configFlow
            every { hasMdmConfig } returns true
        }

        // Start ManagedPresetProvider concurrently (sets initialManagedSync guard)
        val provider = ManagedPresetProvider(
            managedConfigRepository = mdmRepo,
            presetRepository = presetRepo,
            dispatcher = dispatcher,
        )

        val executedCommands = mutableListOf<String>()
        val mockBulkRepo = mockk<BulkActionsRepository>(relaxed = true) {
            coEvery { executeSingleCommand(any(), any(), any()) } answers {
                val cmdName = firstArg<String>()
                val cmdStr = secondArg<String>()
                executedCommands.add(cmdStr)
                BulkCommandSuccess(
                    commandName = cmdName,
                    command = cmdStr,
                    outputLines = listOf("HTTP/1.1 200 OK"),
                    durationMs = 42L,
                )
            }
        }
        val mockStorage = object : io.github.mobilutils.ntp_dig_ping_more.BulkFileStorage {
            override val filesDir = dir
        }

        val vm = BulkActionsViewModel(
            repository = mockBulkRepo,
            fileStorage = mockStorage,
            managedConfigRepository = mdmRepo,
            presetRepository = presetRepo,
        )

        awaitUntil { !vm.uiState.value.isExecuting && vm.uiState.value.results.size == 2 }

        val results = vm.uiState.value.results
        assertEquals(2, results.size)

        // Step 1: Missing preset failed fast without aborting step 2
        val step1 = results.first { it.commandName == "missing_step" } as BulkCommandError
        assertEquals("Preset 'missing-id' not found for ping", step1.errorMessage)
        assertNull(step1.originalCommand)

        // Step 2: Expanded MDM preset cleanly after cold-start awaitReadyForMdmDefaults
        val step2 = results.first { it.commandName == "api_step" } as BulkCommandSuccess
        assertEquals("curl --preset corp_api", step2.originalCommand)
        assertTrue(step2.command.contains("https://api.corp.local/status"))
        assertEquals(1, executedCommands.size)
        assertTrue(executedCommands.single().contains("Bearer top-secret-mdm"))

        // Generated text report includes original + masked expanded command (never exposing secret token!)
        val report = vm.generateOutputContent(results)
        assertTrue(report.contains("api_step: curl --preset corp_api"))
        assertTrue(report.contains("Expanded: curl -H \"Authorization: ••••••\" https://api.corp.local/status"))
        assertFalse(report.contains("top-secret-mdm"))

        provider.close()
    }

    @Test
    fun `expand_emitsIpv4FlagWhenPresetForcesIpv4_andRejectsConflictingCliFlags`() {
        val catalog = PresetCatalog(
            presets = listOf(
                Preset(
                    id = "ntp-v4",
                    name = "NTP IPv4",
                    feature = PresetFeature.NTP,
                    source = PresetSource.LOCAL,
                    configuration = NtpPresetConfig("pool.ntp.org", 123),
                    ipv6 = false,
                ),
                Preset(
                    id = "cert-v4",
                    name = "Cert IPv4",
                    feature = PresetFeature.HTTPS_CERT,
                    source = PresetSource.LOCAL,
                    configuration = HttpsCertPresetConfig("example.com", 443),
                    ipv6 = false,
                ),
                Preset(
                    id = "curl-v4",
                    name = "Curl IPv4",
                    feature = PresetFeature.CURL,
                    source = PresetSource.LOCAL,
                    configuration = CurlPresetConfig("example.com/health", https = true),
                    ipv6 = false,
                ),
            )
        )

        val ntpExp = BulkPresetExpander.expand("ntp --preset ntp-v4", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("ntp --ipv4 pool.ntp.org", ntpExp.expandedCommand)

        val certExp = BulkPresetExpander.expand("checkcert --preset cert-v4", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("checkcert --ipv4 -p 443 example.com", certExp.expandedCommand)

        val curlExp = BulkPresetExpander.expand("curl --preset curl-v4", catalog) as BulkPresetExpansionResult.Expanded
        assertTrue(curlExp.expandedCommand.startsWith("curl --ipv4 "))

        val v6Override = BulkPresetExpander.expand("ntp --preset ntp-v4 --ipv6", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("ntp --ipv6 pool.ntp.org", v6Override.expandedCommand)

        val conflict = BulkPresetExpander.expand("ntp --preset ntp-v4 --ipv4 --ipv6", catalog)
        assertTrue(conflict is BulkPresetExpansionResult.Error)
    }

    @Test
    fun `expand_digPreset_emitsNonDefaultRecordTypesAndAllowsInlineTypeOverride`() {
        val catalog = PresetCatalog(
            presets = listOf(
                Preset(
                    id = "dig-mx",
                    name = "Mail DNS",
                    feature = PresetFeature.DIG,
                    source = PresetSource.LOCAL,
                    configuration = DigPresetConfig(
                        server = "1.1.1.1",
                        fqdn = "example.com",
                        recordTypes = listOf(
                            io.github.mobilutils.ntp_dig_ping_more.DigRecordType.MX,
                            io.github.mobilutils.ntp_dig_ping_more.DigRecordType.TXT,
                        ),
                    ),
                ),
                Preset(
                    id = "dig-def",
                    name = "Default DNS",
                    feature = PresetFeature.DIG,
                    source = PresetSource.LOCAL,
                    configuration = DigPresetConfig(
                        server = "8.8.8.8",
                        fqdn = "example.com",
                    ),
                ),
            )
        )

        val mxExp = BulkPresetExpander.expand("dig --preset dig-mx", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("dig --type MX,TXT @1.1.1.1 example.com", mxExp.expandedCommand)

        val defExp = BulkPresetExpander.expand("dig --preset dig-def", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("dig @8.8.8.8 example.com", defExp.expandedCommand)

        val overrideExp = BulkPresetExpander.expand("dig --preset dig-mx --type CAA", catalog)
            as BulkPresetExpansionResult.Expanded
        assertEquals("dig --type CAA @1.1.1.1 example.com", overrideExp.expandedCommand)
    }

    @Test
    fun `expand_tracertPreset_emitsMaxHopsWhenNonDefaultAndAllowsCliOverride`() {
        val catalog = PresetCatalog(
            presets = listOf(
                Preset(
                    id = "trace-12",
                    name = "Trace 12",
                    feature = PresetFeature.TRACEROUTE,
                    source = PresetSource.LOCAL,
                    configuration = TraceroutePresetConfig("trace.corp.local", maxHops = 12),
                ),
                Preset(
                    id = "trace-30",
                    name = "Trace 30",
                    feature = PresetFeature.TRACEROUTE,
                    source = PresetSource.LOCAL,
                    configuration = TraceroutePresetConfig("default.corp.local", maxHops = 30),
                ),
            )
        )

        val custom = BulkPresetExpander.expand("tracert --preset trace-12", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("tracert -m 12 trace.corp.local", custom.expandedCommand)

        val withTimeout = BulkPresetExpander.expand("tracert --preset trace-12 -t 8", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("tracert -m 12 -t 8 trace.corp.local", withTimeout.expandedCommand)

        val defaultNormalized = BulkPresetExpander.expand("tracert --preset trace-30", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("tracert default.corp.local", defaultNormalized.expandedCommand)

        val cliShortOverride = BulkPresetExpander.expand("tracert --preset trace-12 -m 7", catalog) as BulkPresetExpansionResult.Expanded
        assertEquals("tracert -m 7 trace.corp.local", cliShortOverride.expandedCommand)

        val cliLongEqOverride = BulkPresetExpander.expand("tracert --preset trace-12 --max-hops=9 other.example", catalog)
            as BulkPresetExpansionResult.Expanded
        assertEquals("tracert --max-hops=9 other.example", cliLongEqOverride.expandedCommand)
    }

    @Test
    fun `expand_preservesDnsServerAndOverridesDigPresetServer`() {
        val catalog = PresetCatalog(
            presets = listOf(
                Preset(
                    id = "dig-saved",
                    name = "Saved DIG",
                    feature = PresetFeature.DIG,
                    source = PresetSource.LOCAL,
                    configuration = DigPresetConfig(server = "8.8.8.8", fqdn = "example.com"),
                ),
                Preset(
                    id = "ping-saved",
                    name = "Saved Ping",
                    feature = PresetFeature.PING,
                    source = PresetSource.LOCAL,
                    configuration = PingPresetConfig(host = "example.com"),
                ),
                Preset(
                    id = "curl-saved",
                    name = "Saved cURL",
                    feature = PresetFeature.CURL,
                    source = PresetSource.LOCAL,
                    configuration = CurlPresetConfig(target = "example.com", https = true),
                ),
            )
        )

        val digOverride = BulkPresetExpander.expand("dig --preset dig-saved --dns-server 1.0.0.1", catalog)
            as BulkPresetExpansionResult.Expanded
        assertEquals("dig --dns-server 1.0.0.1 example.com", digOverride.expandedCommand)

        val pingDns = BulkPresetExpander.expand("ping --preset ping-saved --dns-server 1.0.0.1", catalog)
            as BulkPresetExpansionResult.Expanded
        assertEquals("ping --dns-server 1.0.0.1 example.com", pingDns.expandedCommand)

        val curlDns = BulkPresetExpander.expand("curl --preset curl-saved --dns-server=1.0.0.1:5353", catalog)
            as BulkPresetExpansionResult.Expanded
        assertEquals("curl --dns-server=1.0.0.1:5353 https://example.com", curlDns.expandedCommand)
    }
}
