package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PresetJsonCodecTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.newRepo(): Pair<PresetStore, PresetRepository> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dir = tempFolder.newFolder()
        val store = PresetStore(dir.resolve("personal.json"))
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            dir.resolve("sel.preferences_pb")
        }
        return store to PresetRepository(
            store = store,
            selectionStore = PresetSelectionStore(ds),
            ioDispatcher = dispatcher,
            clockMillis = { 1_750_000_000_000L },
        )
    }

    @Test
    fun `roundTrip_exportPersonal_writesCanonicalBulkKeysAndReimportsCleanly`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (_, repo) = newRepo()
        repo.awaitLoaded()

        repo.createLocalPreset(
            name = "NTP Staging",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("time.example.com", 1230),
            ipv6 = true,
            description = "Custom NTP",
            tags = listOf("staging"),
        ).getOrThrow()
        repo.createLocalPreset(
            name = "Scan Example",
            feature = PresetFeature.PORT_SCANNER,
            configuration = PortScanPresetConfig("example.com", "80,443,8080-8081", PortScannerProtocol.UDP),
        ).getOrThrow()
        repo.createLocalPreset(
            name = "Cert Example",
            feature = PresetFeature.HTTPS_CERT,
            configuration = HttpsCertPresetConfig("example.com", 8443),
        ).getOrThrow()
        repo.createLocalPreset(
            name = "Trace Example",
            feature = PresetFeature.TRACEROUTE,
            configuration = TraceroutePresetConfig("trace.example.com"),
        ).getOrThrow()
        repo.createLocalPreset(
            name = "Curl API",
            feature = PresetFeature.CURL,
            configuration = CurlPresetConfig(
                target = "api.example.com/v1",
                https = true,
                options = setOf(CurlOption.HEAD, CurlOption.INSECURE),
                resolveTargetMode = false,
                resolveRules = listOf("api.example.com:443:10.0.0.5"),
                headers = listOf("Authorization" to "Bearer secret-tok", "X-App" to "diag"),
                userAgent = "diag/3.77",
            ),
        ).getOrThrow()

        val exported = PresetJsonCodec.exportToJson(
            allPresets = repo.catalog.value.presets,
            includeManaged = false,
        )
        assertEquals(5, exported.exportedCount)
        assertEquals(0, exported.excludedMdmCount)
        assertEquals(1, exported.curlWithHeadersCount)

        // Canonical Bulk feature keys & zero source field
        assertTrue(exported.json.contains("\"port-scan\""))
        assertTrue(exported.json.contains("\"checkcert\""))
        assertTrue(exported.json.contains("\"tracert\""))
        assertTrue(exported.json.contains("\"\$schema\""))
        assertFalse(exported.json.contains("\"source\""))
        assertFalse(exported.json.contains("\"origin\""))

        // Import into a clean repository and verify exact preservation as IMPORTED
        val (_, freshRepo) = newRepo()
        freshRepo.awaitLoaded()
        val parsed = PresetJsonCodec.parseImportPayload(exported.json) as PresetImportParseResult.Success
        val preview = PresetJsonCodec.buildImportPreview(parsed, freshRepo.catalog.value, PresetImportMode.MERGE)
        assertEquals(5, preview.newCount)
        assertTrue(preview.items.any { it.hasInsecureTls })
        assertTrue(preview.items.any { it.maskedHeaders.contains("Authorization: ••••••") })

        val summary = freshRepo.applyImport(preview).getOrThrow()
        assertEquals(5, summary.addedCount)
        assertEquals(0, summary.skippedCount)

        val imported = freshRepo.catalog.value.presets
        assertTrue(imported.all { it.source == PresetSource.IMPORTED })
        val curl = imported.first { it.feature == PresetFeature.CURL }.configuration as CurlPresetConfig
        assertEquals(listOf("Authorization" to "Bearer secret-tok", "X-App" to "diag"), curl.headers)
        assertEquals(listOf("api.example.com:443:10.0.0.5"), curl.resolveRules)
        assertEquals("diag/3.77", curl.userAgent)
    }

    @Test
    fun `exportAll_excludesNonExportableMdm_andMergeReimportIsIdempotent`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (_, repo) = newRepo()
        repo.awaitLoaded()

        repo.replaceManagedPresets(
            listOf(
                Preset(
                    id = "corp_ping",
                    name = "Corp Ping",
                    feature = PresetFeature.PING,
                    source = PresetSource.MDM,
                    configuration = PingPresetConfig("10.0.0.1"),
                    exportable = true,
                ),
                Preset(
                    id = "secret_ntp",
                    name = "Secret NTP",
                    feature = PresetFeature.NTP,
                    source = PresetSource.MDM,
                    configuration = NtpPresetConfig("ntp.secret.internal", 123),
                    exportable = false,
                ),
            )
        )
        repo.createLocalPreset(
            name = "My Local",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("1.1.1.1"),
        ).getOrThrow()

        val exportAll = PresetJsonCodec.exportToJson(
            allPresets = repo.catalog.value.presets,
            includeManaged = true,
        )
        assertEquals(2, exportAll.exportedCount)
        assertEquals(1, exportAll.excludedMdmCount)
        assertFalse(exportAll.json.contains("ntp.secret.internal"))
        assertTrue(exportAll.json.contains("corp_ping"))

        // Re-importing Export All into Merge skips both Corp Ping (MDM) & My Local cleanly
        val parsed = PresetJsonCodec.parseImportPayload(exportAll.json) as PresetImportParseResult.Success
        val preview = PresetJsonCodec.buildImportPreview(parsed, repo.catalog.value, PresetImportMode.MERGE)
        assertEquals(2, preview.skippedCount)
        assertEquals(0, preview.newCount)
        assertEquals(0, preview.conflictCount)

        val apply = repo.applyImport(preview).getOrThrow()
        assertEquals(0, apply.addedCount)
        assertEquals(3, repo.catalog.value.presets.size)
    }

    @Test
    fun `conflictResolution_rekeysMdmConflictsAlways_andSupportsKeepBothOrUpdateOnPersonal`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (_, repo) = newRepo()
        repo.awaitLoaded()

        repo.replaceManagedPresets(
            listOf(
                Preset(
                    id = "shared_id",
                    name = "Corp Ping",
                    feature = PresetFeature.PING,
                    source = PresetSource.MDM,
                    configuration = PingPresetConfig("10.0.0.1"),
                )
            )
        )
        val local = repo.createLocalPreset(
            name = "User NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("ntp.old.local", 123),
        ).getOrThrow()

        val incomingJson = """
            {
              "schemaVersion": 1,
              "presets": {
                "ping": [{"id": "shared_id", "name": "Different Ping", "host": "8.8.8.8", "source": "MDM"}],
                "ntp": [{"id": "${local.id}", "name": "Updated NTP", "server": "ntp.new.local", "port": 1234}]
              }
            }
        """.trimIndent()
        val parsed = PresetJsonCodec.parseImportPayload(incomingJson) as PresetImportParseResult.Success
        var preview = PresetJsonCodec.buildImportPreview(parsed, repo.catalog.value, PresetImportMode.MERGE)
        assertEquals(2, preview.conflictCount)
        assertEquals(1, preview.personalConflictCount)

        // Switching global conflict resolution to UPDATE_EXISTING keeps MDM conflict as KEEP_BOTH (re-keyed)
        preview = PresetJsonCodec.applyGlobalConflictResolution(preview, ConflictResolution.UPDATE_EXISTING)
        val mdmConflictItem = preview.items.first { it.parsed.preset.feature == PresetFeature.PING }
        val personalConflictItem = preview.items.first { it.parsed.preset.feature == PresetFeature.NTP }
        assertTrue(mdmConflictItem.conflictIsMdm)
        assertEquals(ConflictResolution.KEEP_BOTH, mdmConflictItem.effectiveResolution)
        assertEquals(ConflictResolution.UPDATE_EXISTING, personalConflictItem.effectiveResolution)

        val summary = repo.applyImport(preview).getOrThrow()
        assertEquals(1, summary.addedCount)
        assertEquals(1, summary.updatedCount)

        // MDM untouched, re-keyed copy is IMPORTED with fresh ID, local preset updated & preserved as LOCAL
        val pings = repo.catalog.value.forFeature(PresetFeature.PING)
        assertEquals(2, pings.size)
        val mdmPing = pings.single { it.source == PresetSource.MDM }
        assertEquals("10.0.0.1", (mdmPing.configuration as PingPresetConfig).host)
        val rekeyed = pings.single { it.source == PresetSource.IMPORTED }
        assertNotEquals("shared_id", rekeyed.id)

        val updatedNtp = repo.catalog.value.forFeature(PresetFeature.NTP).single()
        assertEquals(local.id, updatedNtp.id)
        assertEquals(PresetSource.LOCAL, updatedNtp.source)
        assertEquals("Updated NTP", updatedNtp.name)
        assertEquals("ntp.new.local", (updatedNtp.configuration as NtpPresetConfig).server)
    }

    @Test
    fun `idLessDeduplication_andAliases_andReplacePersonalPreservesMdm`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (_, repo) = newRepo()
        repo.awaitLoaded()

        repo.replaceManagedPresets(
            listOf(
                Preset(
                    id = "mdm_cert",
                    name = "Corp Cert",
                    feature = PresetFeature.HTTPS_CERT,
                    source = PresetSource.MDM,
                    configuration = HttpsCertPresetConfig("corp.example.com", 443),
                )
            )
        )

        val idLessPayload = """
            {
              "schemaVersion": 1,
              "presets": {
                "port_scanner": [{"name": "Web Scan", "host": "example.com", "ports": "80, 443"}],
                "httpscert": [{"name": "Public TLS", "host": "example.com", "port": 443}],
                "traceroute": [{"name": "Trace Example", "host": "example.com"}]
              }
            }
        """.trimIndent()

        // First import -> adds all 3 with generated IDs
        val parsed1 = PresetJsonCodec.parseImportPayload(idLessPayload) as PresetImportParseResult.Success
        val preview1 = PresetJsonCodec.buildImportPreview(parsed1, repo.catalog.value, PresetImportMode.MERGE)
        assertEquals(3, preview1.newCount)
        assertEquals(3, repo.applyImport(preview1).getOrThrow().addedCount)

        // Repeated import of identical ID-less payload -> all 3 skipped (no duplicates)
        val preview2 = PresetJsonCodec.buildImportPreview(parsed1, repo.catalog.value, PresetImportMode.MERGE)
        assertEquals(0, preview2.newCount)
        assertEquals(3, preview2.skippedCount)

        // Replace personal replaces all 3 IMPORTED presets with 1 new preset, leaving MDM untouched
        val replacePayload = """
            {
              "schemaVersion": 1,
              "presets": {
                "ping": [{"name": "Only Ping", "host": "9.9.9.9"}]
              }
            }
        """.trimIndent()
        val parsedReplace = PresetJsonCodec.parseImportPayload(replacePayload) as PresetImportParseResult.Success
        val previewReplace = PresetJsonCodec.buildImportPreview(
            parsedReplace,
            repo.catalog.value,
            PresetImportMode.REPLACE_PERSONAL,
        )
        repo.applyImport(previewReplace).getOrThrow()

        val all = repo.catalog.value.presets
        assertEquals(2, all.size)
        assertTrue(all.any { it.source == PresetSource.MDM && it.id == "mdm_cert" })
        assertTrue(all.any { it.source == PresetSource.IMPORTED && it.name == "Only Ping" })
    }

    @Test
    fun `undoLastImport_restoresPreviousPersonalFileViaBackup_andFirstImportEmptyState`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (store, repo) = newRepo()
        repo.awaitLoaded()

        // First import when personal.json did not exist yet -> Undo restores empty state
        val import1 = """{"schemaVersion":1,"presets":{"ping":[{"name":"First","host":"1.1.1.1"}]}}"""
        val preview1 = PresetJsonCodec.buildImportPreview(
            PresetJsonCodec.parseImportPayload(import1) as PresetImportParseResult.Success,
            repo.catalog.value,
            PresetImportMode.MERGE,
        )
        repo.applyImport(preview1).getOrThrow()
        assertEquals(1, repo.catalog.value.presets.size)
        assertTrue(repo.canUndoLastImport.value)

        repo.undoLastImport().getOrThrow()
        assertEquals(0, repo.catalog.value.presets.size)
        assertFalse(repo.canUndoLastImport.value)

        // Create existing LOCAL preset (so personal.json exists), then import Replace -> .bak created -> Undo restores LOCAL
        val kept = repo.createLocalPreset(
            name = "Original NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("time.google.com", 123),
        ).getOrThrow()

        val import2 = """{"schemaVersion":1,"presets":{"ping":[{"name":"Replaced","host":"8.8.8.8"}]}}"""
        val preview2 = PresetJsonCodec.buildImportPreview(
            PresetJsonCodec.parseImportPayload(import2) as PresetImportParseResult.Success,
            repo.catalog.value,
            PresetImportMode.REPLACE_PERSONAL,
        )
        repo.applyImport(preview2).getOrThrow()
        assertTrue(store.hasBackup())
        assertEquals(1, repo.catalog.value.presets.size)
        assertEquals(PresetFeature.PING, repo.catalog.value.presets.single().feature)

        repo.undoLastImport().getOrThrow()
        assertEquals(1, repo.catalog.value.presets.size)
        assertEquals(kept.id, repo.catalog.value.presets.single().id)
        assertEquals(kept.name, repo.catalog.value.presets.single().name)
    }

    @Test
    fun `validation_rejectsOversizedPayloads_andNamesExactFieldPaths_andLogsWarnings`() {
        val hugePayload = "{\"schemaVersion\":1,\"presets\":{\"ping\":[{\"name\":\"x\",\"host\":\"" +
            "a".repeat(PresetJsonCodec.MAX_IMPORT_BYTES) + "\"}]}}"
        val hugeRes = PresetJsonCodec.parseImportPayload(hugePayload)
        assertTrue(hugeRes is PresetImportParseResult.Failure)
        assertTrue((hugeRes as PresetImportParseResult.Failure).errorMessage.contains("1 MB"))

        val badHostPayload = """
            {
              "schemaVersion": 1,
              "presets": {
                "ping": [
                  {"name": "ok", "host": "1.1.1.1"},
                  {"name": "ok2", "host": "8.8.8.8"},
                  {"name": "bad", "host": "https://invalid"}
                ]
              }
            }
        """.trimIndent()
        val badHostRes = PresetJsonCodec.parseImportPayload(badHostPayload) as PresetImportParseResult.Failure
        assertTrue(badHostRes.errorMessage.contains("presets.ping[2].host"))

        val unknownFieldPayload = """
            {
              "schemaVersion": 1,
              "futureTop": 123,
              "presets": {
                "ping": [{"name": "With Extra", "host": "1.1.1.1", "futureFlag": true}]
              }
            }
        """.trimIndent()
        val okWithWarn = PresetJsonCodec.parseImportPayload(unknownFieldPayload) as PresetImportParseResult.Success
        assertEquals(1, okWithWarn.items.size)
        assertEquals(2, okWithWarn.warnings.size)
    }

    @Test
    fun `bundledSamplePack_matchesDocsSampleJsonAndDeduplicatesOnReload`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (_, repo) = newRepo()
        repo.awaitLoaded()

        assertEquals(7, repo.loadSamplePack().getOrThrow())
        assertEquals(0, repo.loadSamplePack().getOrThrow())

        val docSampleCandidates = listOf(
            File("docs/public/sample-presets.json"),
            File("../docs/public/sample-presets.json"),
        )
        val docSample = docSampleCandidates.firstOrNull { it.exists() }
        assertNotNull("docs/public/sample-presets.json must exist", docSample)
        val parsed = PresetJsonCodec.parseImportPayload(docSample!!.readText()) as PresetImportParseResult.Success
        assertEquals(7, parsed.items.size)
        assertEquals(1, parsed.environments.size)
        assertTrue(parsed.warnings.isEmpty())

        val codeSampleEnvs = SamplePresetsProvider.buildSampleEnvironments(0L)
        assertEquals(1, codeSampleEnvs.size)
        assertEquals(parsed.environments.single().explicitId, codeSampleEnvs.single().id)
        assertEquals(parsed.environments.single().environment.name, codeSampleEnvs.single().name)
        assertEquals(parsed.environments.single().environment.description, codeSampleEnvs.single().description)
        assertEquals(parsed.environments.single().environment.selections, codeSampleEnvs.single().selections)
    }

    @Test
    fun `digPreset_recordTypes_roundTripsAndRejectsInvalidOrEmpty`() = runTest {
        val digPreset = Preset(
            id = "dig-mail",
            name = "Mail DNS",
            feature = PresetFeature.DIG,
            source = PresetSource.LOCAL,
            configuration = DigPresetConfig(
                server = "1.1.1.1",
                fqdn = "example.com",
                recordTypes = listOf(
                    io.github.mobilutils.ntp_dig_ping_more.DigRecordType.TXT,
                    io.github.mobilutils.ntp_dig_ping_more.DigRecordType.MX,
                ),
            ),
        )
        val json = PresetJsonCodec.exportToJson(allPresets = listOf(digPreset), includeManaged = false).json
        assertTrue(json.contains("\"recordTypes\""))

        val parsed = PresetJsonCodec.parseImportPayload(json) as PresetImportParseResult.Success
        val importedCfg = parsed.items.single().preset.configuration as DigPresetConfig
        assertEquals(
            listOf(
                io.github.mobilutils.ntp_dig_ping_more.DigRecordType.MX,
                io.github.mobilutils.ntp_dig_ping_more.DigRecordType.TXT,
            ),
            importedCfg.recordTypes,
        )

        val badTypeJson = """
            {
              "schemaVersion": 1,
              "presets": {
                "dig": [{"name": "Bad", "fqdn": "example.com", "recordTypes": ["BOGUS"]}]
              }
            }
        """.trimIndent()
        val badRes = PresetJsonCodec.parseImportPayload(badTypeJson) as PresetImportParseResult.Failure
        assertTrue(badRes.errorMessage.contains("presets.dig[0].recordTypes[0]"))

        val emptyTypeJson = """
            {
              "schemaVersion": 1,
              "presets": {
                "dig": [{"name": "Empty", "fqdn": "example.com", "recordTypes": []}]
              }
            }
        """.trimIndent()
        val emptyRes = PresetJsonCodec.parseImportPayload(emptyTypeJson) as PresetImportParseResult.Failure
        assertTrue(emptyRes.errorMessage.contains("presets.dig[0].recordTypes"))
    }

    @Test
    fun `duplicateIds_acrossCanonicalAndAliasKeys_rejectedInBothImportAndMdm`() {
        val payloads = listOf(
            """{"schemaVersion":1,"presets":{"tracert":[{"id":"dup","name":"A","target":"1.1.1.1"}],"traceroute":[{"id":"dup","name":"B","host":"8.8.8.8"}]}}""",
            """{"schemaVersion":1,"presets":{"port-scan":[{"id":"dup","name":"A","host":"1.1.1.1"}],"port_scanner":[{"id":"dup","name":"B","host":"8.8.8.8"}]}}""",
            """{"schemaVersion":1,"presets":{"checkcert":[{"id":"dup","name":"A","host":"example.com"}],"https_cert":[{"id":"dup","name":"B","host":"cloudflare.com"}]}}""",
        )
        payloads.forEach { payload ->
            val importRes = PresetJsonCodec.parseImportPayload(payload)
            assertTrue("Expected failure for import payload: $payload", importRes is PresetImportParseResult.Failure)
            assertTrue((importRes as PresetImportParseResult.Failure).errorMessage.contains("duplicate id 'dup'"))

            val mdmRes = PresetJsonCodec.parseMdmPayload(payload)
            assertTrue("Expected failure for MDM payload: $payload", mdmRes is ManagedPresetParseResult.Failure)
            assertTrue((mdmRes as ManagedPresetParseResult.Failure).errorMessage.contains("duplicate id 'dup'"))
        }
    }

    @Test
    fun `idLessDeduplication_skipsIntraPayloadDuplicates_andDistinguishesMetadata`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (_, repo) = newRepo()
        repo.awaitLoaded()

        repo.createLocalPreset(
            name = "Edge Ping",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("1.1.1.1"),
            ipv6 = false,
            description = "IPv4 only",
            tags = listOf("edge"),
        ).getOrThrow()

        val payload = """
            {
              "schemaVersion": 1,
              "presets": {
                "ping": [
                  {"name": "Edge Ping", "host": "1.1.1.1", "ipv6": false, "description": "IPv4 only", "tags": ["edge"]},
                  {"name": "Edge Ping", "host": "1.1.1.1", "ipv6": true, "description": "IPv6 override", "tags": ["edge"]},
                  {"name": "Intra Dup", "host": "8.8.8.8"},
                  {"name": "Intra Dup", "host": "8.8.8.8"}
                ]
              },
              "environments": [
                {"name": "Dup Env", "selections": {"ping": "sample"}},
                {"name": "Dup Env", "selections": {"ping": "sample"}}
              ]
            }
        """.trimIndent()

        val parsed = PresetJsonCodec.parseImportPayload(payload) as PresetImportParseResult.Success
        val preview = PresetJsonCodec.buildImportPreview(parsed, repo.catalog.value, PresetImportMode.MERGE)

        assertEquals(4, preview.items.size)
        assertEquals(ImportItemStatus.IDENTICAL_SKIPPED, preview.items[0].status)
        assertEquals(ImportItemStatus.NEW, preview.items[1].status) // differs in ipv6/description
        assertEquals(ImportItemStatus.NEW, preview.items[2].status)
        assertEquals(ImportItemStatus.IDENTICAL_SKIPPED, preview.items[3].status) // intra-payload duplicate

        assertEquals(2, preview.environments.size)
        assertEquals(ImportItemStatus.NEW, preview.environments[0].status)
        assertEquals(ImportItemStatus.IDENTICAL_SKIPPED, preview.environments[1].status)
    }

    @Test
    fun `fieldPathValidation_reportsHostAlias_curlResolveTarget_neutralJsonPrefix_andDigIpv6Warning`() {
        val syntaxImport = PresetJsonCodec.parseImportPayload("{not-json") as PresetImportParseResult.Failure
        assertFalse(syntaxImport.errorMessage.contains("presets_json"))
        assertTrue(syntaxImport.errorMessage.startsWith("Invalid JSON"))

        val syntaxMdm = PresetJsonCodec.parseMdmPayload("{not-json") as ManagedPresetParseResult.Failure
        assertTrue(syntaxMdm.errorMessage.startsWith("presets_json: invalid JSON"))

        val badTraceHost = """{"schemaVersion":1,"presets":{"traceroute":[{"name":"T","host":"https://bad"}]}}"""
        val traceErr = PresetJsonCodec.parseImportPayload(badTraceHost) as PresetImportParseResult.Failure
        assertTrue(traceErr.errorMessage.contains("presets.traceroute[0].host"))

        val badCurlResolve = """{"schemaVersion":1,"presets":{"curl":[{"name":"C","target":"example.com","resolveTargetMode":true}]}}"""
        val curlErr = PresetJsonCodec.parseImportPayload(badCurlResolve) as PresetImportParseResult.Failure
        assertTrue(curlErr.errorMessage.contains("presets.curl[0].target"))

        val digWithIpv6 = """{"schemaVersion":1,"presets":{"dig":[{"name":"D","fqdn":"example.com","ipv6":true}]}}"""
        val digRes = PresetJsonCodec.parseImportPayload(digWithIpv6) as PresetImportParseResult.Success
        assertEquals(null, digRes.items.single().preset.ipv6)
        assertTrue(digRes.warnings.any { it.contains("presets.dig[0].ipv6") })
    }

    @Test
    fun `environments_rejectCrossAliasDuplicateSelections_allowEnvOnlyDoc_andFlagSyntheticTmpRefsInPreview`() = runTest {
        val dupAliasPayloads = listOf(
            """{"schemaVersion":1,"presets":{},"environments":[{"id":"e1","name":"DupTrace","selections":{"tracert":"a","traceroute":"b"}}]}""",
            """{"schemaVersion":1,"presets":{},"environments":[{"id":"e2","name":"DupScan","selections":{"port-scan":"a","port_scanner":"b"}}]}""",
            """{"schemaVersion":1,"presets":{},"environments":[{"id":"e3","name":"DupCert","selections":{"checkcert":"a","https_cert":"b"}}]}""",
        )
        dupAliasPayloads.forEach { payload ->
            val importErr = PresetJsonCodec.parseImportPayload(payload)
            assertTrue("Expected failure for import: $payload", importErr is PresetImportParseResult.Failure)
            assertTrue((importErr as PresetImportParseResult.Failure).errorMessage.contains("duplicate selection"))

            val mdmErr = PresetJsonCodec.parseMdmPayload(payload)
            assertTrue("Expected failure for MDM: $payload", mdmErr is ManagedPresetParseResult.Failure)
            assertTrue((mdmErr as ManagedPresetParseResult.Failure).errorMessage.contains("duplicate selection"))
        }

        // Environment-only JSON document (omitting "presets") is accepted
        val envOnlyJson = """
            {
              "schemaVersion": 1,
              "environments": [
                {"id": "env-only", "name": "Env Only", "selections": {"ping": "sample-ping"}}
              ]
            }
        """.trimIndent()
        val parsedEnvOnly = PresetJsonCodec.parseImportPayload(envOnlyJson) as PresetImportParseResult.Success
        assertEquals(0, parsedEnvOnly.items.size)
        assertEquals(1, parsedEnvOnly.environments.size)

        // ID-less preset must NOT satisfy an environment reference to synthetic "tmp-0"
        val syntheticRefPayload = """
            {
              "schemaVersion": 1,
              "presets": {
                "ping": [{"name": "No ID Ping", "host": "1.1.1.1"}]
              },
              "environments": [
                {"name": "Sneaky Env", "selections": {"ping": "tmp-0"}}
              ]
            }
        """.trimIndent()
        val parsedSynthetic = PresetJsonCodec.parseImportPayload(syntheticRefPayload) as PresetImportParseResult.Success
        val preview = PresetJsonCodec.buildImportPreview(parsedSynthetic, PresetCatalog(), PresetImportMode.MERGE)
        assertEquals(mapOf(PresetFeature.PING to "tmp-0"), preview.environments.single().missingReferences)
    }

    @Test
    fun `tracerouteMaxHops_normalizesDefault30_roundTripsCustom_andValidatesBounds`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        // matchesNormalized treats null and 30 identically
        assertTrue(
            TraceroutePresetConfig("example.com", null)
                .matchesNormalized(TraceroutePresetConfig("example.com", 30))
        )
        assertFalse(
            TraceroutePresetConfig("example.com", 15)
                .matchesNormalized(TraceroutePresetConfig("example.com", null))
        )

        // PresetValidator rejects out-of-range and normalizes 30 -> null
        assertTrue(
            PresetValidator.validate(
                Preset("t1", "Bad Low", PresetFeature.TRACEROUTE, PresetSource.LOCAL, TraceroutePresetConfig("example.com", 0))
            ).isFailure
        )
        assertTrue(
            PresetValidator.validate(
                Preset("t2", "Bad High", PresetFeature.TRACEROUTE, PresetSource.LOCAL, TraceroutePresetConfig("example.com", 256))
            ).isFailure
        )
        val validatedDefault = PresetValidator.validate(
            Preset("t3", "Default 30", PresetFeature.TRACEROUTE, PresetSource.LOCAL, TraceroutePresetConfig("example.com", 30))
        ).getOrThrow()
        assertEquals(null, (validatedDefault.configuration as TraceroutePresetConfig).maxHops)

        // Import custom int + string "20" + default 30, verify no unrecognized field warnings & round-trip export
        val importJson = """
            {
              "schemaVersion": 1,
              "presets": {
                "tracert": [
                  {"id": "tr-15", "name": "Short Trace", "target": "trace.example.com", "maxHops": 15},
                  {"id": "tr-20", "name": "String Hops", "target": "str.example.com", "maxHops": "20"},
                  {"id": "tr-30", "name": "Default Hops", "target": "def.example.com", "maxHops": 30}
                ]
              }
            }
        """.trimIndent()
        val parsed = PresetJsonCodec.parseImportPayload(importJson) as PresetImportParseResult.Success
        assertTrue(parsed.warnings.isEmpty())
        assertEquals(15, (parsed.items[0].preset.configuration as TraceroutePresetConfig).maxHops)
        assertEquals(20, (parsed.items[1].preset.configuration as TraceroutePresetConfig).maxHops)
        assertEquals(null, (parsed.items[2].preset.configuration as TraceroutePresetConfig).maxHops)

        val exported = PresetJsonCodec.exportToJson(parsed.items.map { it.preset }, includeManaged = false)
        assertTrue(exported.json.contains("\"maxHops\": 15"))
        assertTrue(exported.json.contains("\"maxHops\": 20"))
        assertFalse(exported.json.contains("\"maxHops\": 30"))

        // Invalid JSON maxHops reports path
        listOf("0", "256", "12.5", "\"abc\"", "true").forEach { badVal ->
            val badJson = """{"schemaVersion":1,"presets":{"tracert":[{"name":"Bad","target":"example.com","maxHops":$badVal}]}}"""
            val res = PresetJsonCodec.parseImportPayload(badJson)
            assertTrue("Expected failure for $badVal, got $res", res is PresetImportParseResult.Failure)
            val err = res as PresetImportParseResult.Failure
            assertTrue("Expected maxHops path error for $badVal, got ${err.errorMessage}", err.errorMessage.contains("presets.tracert[0].maxHops"))
        }
    }
}
