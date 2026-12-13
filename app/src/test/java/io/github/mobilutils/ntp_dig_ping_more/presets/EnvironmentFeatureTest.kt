package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class EnvironmentFeatureTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private suspend fun TestScope.awaitUntil(
        timeoutMs: Long = 2_000L,
        predicate: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            withContext(Dispatchers.Default) { delay(15) }
        }
        assertTrue("Condition was not satisfied within ${timeoutMs}ms", predicate())
    }

    private fun TestScope.newRepo(
        dir: File = tempFolder.newFolder(),
    ): Triple<File, File, PresetRepository> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val jsonFile = dir.resolve("personal.json")
        val dsFile = dir.resolve("sel.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        val repo = PresetRepository(
            store = PresetStore(jsonFile),
            selectionStore = PresetSelectionStore(dataStore),
            ioDispatcher = dispatcher,
            clockMillis = { 1_700_000_000_000L },
        )
        return Triple(jsonFile, dsFile, repo)
    }

    @Test
    fun `partial coverage, deterministic MDM over LOCAL over IMPORTED resolution, and clear keeps tool presets intact`() = runTest {
        val dir = tempFolder.newFolder("env-partial-priority")
        val (_, _, repo) = newRepo(dir)
        awaitUntil {
            runCatching { repo.catalog.value }.isSuccess
        }
        repo.awaitLoaded()

        // Create local Ping + Traceroute presets (Tracert won't be covered by the environment)
        val localTracert = repo.createLocalPreset(
            name = "Backup Traceroute",
            feature = PresetFeature.TRACEROUTE,
            configuration = TraceroutePresetConfig("8.8.4.4"),
            selectAfterCreate = true,
        ).getOrThrow()

        // Import same-ID MDM and LOCAL presets to verify priority: MDM > LOCAL > IMPORTED
        val importedJson = """
            {
              "schemaVersion": 1,
              "presets": {
                "ntp": [
                  { "id": "ntp-shared", "name": "Imported NTP", "server": "imported.ntp.org", "port": 123 }
                ],
                "ping": [
                  { "id": "ping-shared", "name": "Imported Ping", "host": "9.9.9.9" }
                ]
              }
            }
        """.trimIndent()
        val parsed = PresetJsonCodec.parseImportPayload(importedJson) as PresetImportParseResult.Success
        val preview = PresetJsonCodec.buildImportPreview(parsed, repo.catalog.value, PresetImportMode.MERGE)
        repo.applyImport(preview).getOrThrow()

        repo.replaceManagedCatalog(
            managedPresetsList = listOf(
                Preset(
                    id = "ntp-shared",
                    name = "MDM NTP",
                    feature = PresetFeature.NTP,
                    source = PresetSource.MDM,
                    configuration = NtpPresetConfig("time.corp.local", 123),
                ),
            ),
            managedEnvironmentsList = listOf(
                PresetEnvironment(
                    id = "env-corp",
                    name = "Paris Corp",
                    description = "Corporate targets",
                    selections = mapOf(
                        PresetFeature.NTP to "ntp-shared",
                        PresetFeature.PING to "ping-shared",
                    ),
                    source = PresetSource.MDM,
                )
            ),
        )

        val env = repo.catalog.value.environments.single()
        repo.selectEnvironment(env.ref)

        val cat = repo.catalog.value
        assertEquals(env.ref, cat.activeEnvironment)
        // NTP resolved to MDM (MDM beats IMPORTED for id="ntp-shared")
        assertEquals(PresetSource.MDM, cat.selectedPreset(PresetFeature.NTP)?.source)
        assertEquals("MDM NTP", cat.selectedPreset(PresetFeature.NTP)?.name)
        // Ping resolved to IMPORTED ("ping-shared")
        assertEquals("Imported Ping", cat.selectedPreset(PresetFeature.PING)?.name)
        // Uncovered TRACEROUTE kept its previous selection untouched
        assertEquals(localTracert.ref, cat.selectedPreset(PresetFeature.TRACEROUTE)?.ref)
        assertTrue(cat.environmentOverrides().isEmpty())

        // Clearing active environment keeps all per-tool selections intact
        repo.selectEnvironment(null)
        val afterClear = repo.catalog.value
        assertNull(afterClear.activeEnvironment)
        assertEquals("MDM NTP", afterClear.selectedPreset(PresetFeature.NTP)?.name)
        assertEquals("Imported Ping", afterClear.selectedPreset(PresetFeature.PING)?.name)
        assertEquals(localTracert.ref, afterClear.selectedPreset(PresetFeature.TRACEROUTE)?.ref)
    }

    @Test
    fun `derived overrides detect switched preset and manual field edits, and reapply restores ToolPresetController fields`() = runTest {
        val dir = tempFolder.newFolder("env-overrides-reapply")
        val (_, _, repo) = newRepo(dir)
        repo.awaitLoaded()

        val ntpMain = repo.createLocalPreset(
            name = "Main NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("ntp1.example.org", 123),
        ).getOrThrow()
        val ntpAlt = repo.createLocalPreset(
            name = "Alt NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("ntp2.example.org", 123),
        ).getOrThrow()
        val pingMain = repo.createLocalPreset(
            name = "Main Ping",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("10.1.1.1"),
        ).getOrThrow()

        val env = repo.createLocalEnvironment(
            name = "Prod Site",
            selections = mapOf(
                PresetFeature.NTP to ntpMain.id,
                PresetFeature.PING to pingMain.id,
            ),
            selectAfterCreate = true,
        ).getOrThrow()

        var currentNtpConfig = NtpPresetConfig("pool.ntp.org", 123)
        val ntpController = ToolPresetController(
            feature = PresetFeature.NTP,
            presetRepository = repo,
            scope = backgroundScope,
            currentConfigProvider = { currentNtpConfig },
            applyConfig = { cfg -> currentNtpConfig = cfg as NtpPresetConfig },
        )
        awaitUntil { currentNtpConfig.server == "ntp1.example.org" }

        // Case 1: Manual field edit marks NTP as overridden in active environment
        currentNtpConfig = NtpPresetConfig("edited.example.org", 123)
        ntpController.onFormChanged()
        awaitUntil {
            repo.catalog.value.environmentOverrides().any {
                it.feature == PresetFeature.NTP && it.reason == EnvironmentOverrideReason.MODIFIED_FIELDS
            }
        }

        // Re-apply environment restores edited fields cleanly back to Main NTP!
        repo.selectEnvironment(env.ref, forceReapply = true)
        awaitUntil { currentNtpConfig.server == "ntp1.example.org" }
        assertTrue(repo.catalog.value.environmentOverrides().isEmpty())

        // Case 2: Switching Ping preset away marks SWITCHED_PRESET override, and Re-apply restores Ping
        repo.selectPreset(PresetFeature.NTP, ntpAlt.ref)
        awaitUntil { currentNtpConfig.server == "ntp2.example.org" }
        val switchedOverride = repo.catalog.value.environmentOverrides().single()
        assertEquals(PresetFeature.NTP, switchedOverride.feature)
        assertEquals(EnvironmentOverrideReason.SWITCHED_PRESET, switchedOverride.reason)
        assertEquals(ntpMain.id, switchedOverride.expectedPresetId)

        repo.selectEnvironment(env.ref, forceReapply = true)
        awaitUntil { currentNtpConfig.server == "ntp1.example.org" }
        assertTrue(repo.catalog.value.environmentOverrides().isEmpty())
    }

    @Test
    fun `missing preset reference stays intact without silent substitution and MDM environment lock enforced`() = runTest {
        val dir = tempFolder.newFolder("env-missing-and-mdm")
        val (_, _, repo) = newRepo(dir)
        repo.awaitLoaded()

        val ntpFallback = repo.createLocalPreset(
            name = "Existing NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("time.google.com", 123),
            selectAfterCreate = true,
        ).getOrThrow()
        val pingTarget = repo.createLocalPreset(
            name = "Target Ping",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("10.20.30.40"),
            selectAfterCreate = false,
        ).getOrThrow()

        // Environment has valid PING ref + missing NTP ref ("missing-ntp-id")
        val env = repo.createLocalEnvironment(
            name = "DMZ",
            selections = mapOf(
                PresetFeature.NTP to "missing-ntp-id",
                PresetFeature.PING to pingTarget.id,
            ),
            selectAfterCreate = true,
        ).getOrThrow()

        val cat = repo.catalog.value
        assertEquals(pingTarget.ref, cat.selectedPreset(PresetFeature.PING)?.ref)
        // Missing NTP reference must NOT silently substitute Existing NTP or clobber it
        assertEquals(ntpFallback.ref, cat.selectedPreset(PresetFeature.NTP)?.ref)
        val missing = cat.missingEnvironmentReferences(env)
        assertEquals(mapOf(PresetFeature.NTP to "missing-ntp-id"), missing)
        assertEquals(
            EnvironmentOverrideReason.MISSING_REFERENCE,
            cat.environmentOverrides().first { it.feature == PresetFeature.NTP }.reason,
        )

        // MDM environment lock + duplicate into editable LOCAL
        val mdmEnv = PresetEnvironment(
            id = "mdm-site",
            name = "MDM Site",
            selections = mapOf(PresetFeature.PING to pingTarget.id),
            source = PresetSource.MDM,
        )
        repo.replaceManagedCatalog(emptyList(), listOf(mdmEnv))
        assertTrue(repo.updateEnvironment(mdmEnv.ref, name = "Hacked").isFailure)
        assertTrue(repo.deleteEnvironment(mdmEnv.ref).isFailure)

        val duplicated = repo.duplicateEnvironment(mdmEnv.ref).getOrThrow()
        assertEquals(PresetSource.LOCAL, duplicated.source)
        assertEquals("MDM Site (copy)", duplicated.name)

        // Deleting local environment does NOT delete referenced preset
        repo.deleteEnvironment(env.ref).getOrThrow()
        assertNotNull(repo.catalog.value.find(pingTarget.ref))
    }

    @Test
    fun `json import rekeys conflicted preset refs inside same document, undo restores environments, and export respects toggles`() = runTest {
        val dir = tempFolder.newFolder("env-import-export-undo")
        val (_, _, repo) = newRepo(dir)
        repo.awaitLoaded()

        // Existing MDM preset and existing local preset + environment
        val existingNtp = repo.createLocalPreset(
            name = "Orig NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("orig.ntp.org", 123),
        ).getOrThrow()
        val existingEnv = repo.createLocalEnvironment(
            name = "Orig Env",
            selections = mapOf(PresetFeature.NTP to existingNtp.id),
            selectAfterCreate = true,
        ).getOrThrow()

        val mdmSecret = Preset(
            id = "corp-ping",
            name = "MDM Secret Ping",
            feature = PresetFeature.PING,
            source = PresetSource.MDM,
            configuration = PingPresetConfig("10.0.0.1"),
            exportable = false,
        )
        repo.replaceManagedCatalog(listOf(mdmSecret), emptyList())

        // Import payload reuses ID "corp-ping" (MDM conflict -> re-keyed) AND references it from an environment
        val payload = """
            {
              "schemaVersion": 1,
              "presets": {
                "ping": [
                  { "id": "corp-ping", "name": "Imported Ping", "host": "192.0.2.1" }
                ]
              },
              "environments": [
                {
                  "id": "branch-office",
                  "name": "Branch Office",
                  "description": "Uses re-keyed ping preset",
                  "selections": {
                    "ping": "corp-ping"
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = PresetJsonCodec.parseImportPayload(payload) as PresetImportParseResult.Success
        val preview = PresetJsonCodec.buildImportPreview(parsed, repo.catalog.value, PresetImportMode.MERGE)
        val summary = repo.applyImport(preview).getOrThrow()
        assertEquals(1, summary.addedCount)
        assertEquals(1, summary.addedEnvironmentsCount)

        val importedPing = repo.catalog.value.presets.first { it.name == "Imported Ping" }
        assertNotEquals("corp-ping", importedPing.id)
        val branchEnv = repo.catalog.value.environments.first { it.id == "branch-office" }
        // Same-import environment reference was rewritten to the new generated ID!
        assertEquals(importedPing.id, branchEnv.selections[PresetFeature.PING])

        // Export environment with includeReferencedPresets = true vs false + MDM exportable=false exclusion
        val mdmSite = PresetEnvironment(
            id = "secret-env",
            name = "Secret Env",
            selections = mapOf(
                PresetFeature.PING to "corp-ping",
                PresetFeature.NTP to existingNtp.id,
            ),
            source = PresetSource.MDM,
        )
        val exportWithRefs = PresetJsonCodec.exportToJson(
            allPresets = repo.catalog.value.presets,
            includeManaged = true,
            allEnvironments = repo.catalog.value.environments + mdmSite,
            selectedEnvironments = listOf(mdmSite),
            includeReferencedPresets = true,
        )
        assertEquals(1, exportWithRefs.exportedEnvironmentCount)
        assertEquals(1, exportWithRefs.exportedCount) // existingNtp exported
        assertEquals(1, exportWithRefs.excludedMdmCount) // corp-ping (exportable=false) excluded!

        val exportEnvOnly = PresetJsonCodec.exportToJson(
            allPresets = repo.catalog.value.presets,
            includeManaged = false,
            allEnvironments = repo.catalog.value.environments,
            selectedEnvironments = listOf(branchEnv),
            includeReferencedPresets = false,
        )
        assertEquals(1, exportEnvOnly.exportedEnvironmentCount)
        assertEquals(0, exportEnvOnly.exportedCount)
        val reParsedEnvOnly = PresetJsonCodec.parseImportPayload(exportEnvOnly.json) as PresetImportParseResult.Success
        assertEquals(0, reParsedEnvOnly.items.size)
        assertEquals(1, reParsedEnvOnly.environments.size)

        // Undo import removes branch-office & restores pre-import state cleanly
        assertTrue(repo.canUndoLastImport.value)
        repo.undoLastImport().getOrThrow()
        assertFalse(repo.catalog.value.environments.any { it.id == "branch-office" })
        assertEquals(listOf(existingEnv.id), repo.catalog.value.environments.filter { it.source != PresetSource.MDM }.map { it.id })
        assertEquals(existingEnv.ref, repo.catalog.value.activeEnvironment)
    }

    @Test
    fun `persisted personal and MDM environments survive cold start cleanly`() = runTest {
        val dir = tempFolder.newFolder("env-cold-start")
        val jsonFile = dir.resolve("personal.json")
        val dsFile = dir.resolve("sel.preferences_pb")
        val dispatcher = StandardTestDispatcher(testScheduler)

        val dsScope1 = CoroutineScope(SupervisorJob() + dispatcher)
        val dataStore1 = PreferenceDataStoreFactory.create(scope = dsScope1) { dsFile }
        val repo1 = PresetRepository(
            store = PresetStore(jsonFile),
            selectionStore = PresetSelectionStore(dataStore1),
            ioDispatcher = dispatcher,
            clockMillis = { 1_700_000_000_000L },
        )
        repo1.awaitLoaded()

        val pNtp = repo1.createLocalPreset(
            name = "Site NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("site.ntp.org", 123),
        ).getOrThrow()
        val envLocal = repo1.createLocalEnvironment(
            name = "Saved Site",
            selections = mapOf(PresetFeature.NTP to pNtp.id),
            selectAfterCreate = true,
        ).getOrThrow()

        // Switch to an MDM environment and persist to DataStore
        repo1.replaceManagedCatalog(
            managedPresetsList = listOf(
                Preset(
                    id = "mdm-ntp",
                    name = "MDM NTP",
                    feature = PresetFeature.NTP,
                    source = PresetSource.MDM,
                    configuration = NtpPresetConfig("mdm.ntp.org", 123),
                )
            ),
            managedEnvironmentsList = listOf(
                PresetEnvironment(
                    id = "mdm-env",
                    name = "MDM Profile",
                    selections = mapOf(PresetFeature.NTP to "mdm-ntp"),
                    source = PresetSource.MDM,
                )
            ),
        )
        val mdmEnvRef = PresetRef(PresetSource.MDM, "mdm-env")
        repo1.selectEnvironment(mdmEnvRef)
        advanceUntilIdle()
        dsScope1.coroutineContext.job.cancelAndJoin()

        // Cold restart against the exact same persisted files
        val dataStore2 = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        val repo2 = PresetRepository(
            store = PresetStore(jsonFile),
            selectionStore = PresetSelectionStore(dataStore2),
            ioDispatcher = dispatcher,
            clockMillis = { 1_700_000_000_000L },
        )
        repo2.awaitLoaded()
        // Before MDM arrives, personal environment & persisted MDM activeEnvironment ref stay intact
        assertTrue(repo2.catalog.value.environments.any { it.id == envLocal.id })
        assertEquals(mdmEnvRef, repo2.catalog.value.activeEnvironment)

        // Re-deliver same MDM catalog
        repo2.replaceManagedCatalog(
            managedPresetsList = listOf(
                Preset(
                    id = "mdm-ntp",
                    name = "MDM NTP",
                    feature = PresetFeature.NTP,
                    source = PresetSource.MDM,
                    configuration = NtpPresetConfig("mdm.ntp.org", 123),
                )
            ),
            managedEnvironmentsList = listOf(
                PresetEnvironment(
                    id = "mdm-env",
                    name = "MDM Profile",
                    selections = mapOf(PresetFeature.NTP to "mdm-ntp"),
                    source = PresetSource.MDM,
                )
            ),
        )
        assertEquals(mdmEnvRef, repo2.catalog.value.activeEnvironment)
        assertEquals("MDM Profile", repo2.catalog.value.selectedEnvironment?.name)
    }

    @Test
    fun `codec rejects malformed environments with exact field paths`() {
        val badSelections = """
            {
              "schemaVersion": 1,
              "presets": {},
              "environments": [
                {
                  "name": "Broken",
                  "selections": {}
                }
              ]
            }
        """.trimIndent()
        val failEmpty = PresetJsonCodec.parseImportPayload(badSelections) as PresetImportParseResult.Failure
        assertTrue(failEmpty.errorMessage.startsWith("environments[0].selections:"))

        val missingMdmEnvId = """
            {
              "schemaVersion": 1,
              "presets": {},
              "environments": [
                {
                  "name": "No ID MDM Env",
                  "selections": { "ping": "corp-ping" }
                }
              ]
            }
        """.trimIndent()
        val failMdm = PresetJsonCodec.parseMdmPayload(missingMdmEnvId) as ManagedPresetParseResult.Failure
        assertTrue(failMdm.errorMessage.startsWith("environments[0].id:"))
    }

    @Test
    fun `reapply leaves uncovered controller edits untouched and cancelling controller clears dirty state`() = runTest {
        val dir = tempFolder.newFolder("env-uncovered-and-cancel")
        val (_, _, repo) = newRepo(dir)
        repo.awaitLoaded()

        val ntpMain = repo.createLocalPreset(
            name = "Main NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("ntp1.example.org", 123),
        ).getOrThrow()
        val pingMain = repo.createLocalPreset(
            name = "Main Ping",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("10.1.1.1"),
        ).getOrThrow()

        val env = repo.createLocalEnvironment(
            name = "NTP Only Env",
            selections = mapOf(PresetFeature.NTP to ntpMain.id),
            selectAfterCreate = true,
        ).getOrThrow()

        var currentNtpConfig = NtpPresetConfig("pool.ntp.org", 123)
        val ntpController = ToolPresetController(
            feature = PresetFeature.NTP,
            presetRepository = repo,
            scope = backgroundScope,
            currentConfigProvider = { currentNtpConfig },
            applyConfig = { cfg -> currentNtpConfig = cfg as NtpPresetConfig },
        )
        var currentPingConfig = PingPresetConfig("10.1.1.1")
        val pingScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val pingController = ToolPresetController(
            feature = PresetFeature.PING,
            presetRepository = repo,
            scope = pingScope,
            currentConfigProvider = { currentPingConfig },
            applyConfig = { cfg -> currentPingConfig = cfg as PingPresetConfig },
        )
        awaitUntil {
            currentNtpConfig.server == "ntp1.example.org" &&
                pingController.uiState.value.selectedPreset?.ref == pingMain.ref
        }

        // Modify both NTP (covered) and Ping (uncovered by env)
        currentNtpConfig = NtpPresetConfig("edited-ntp.example.org", 123)
        ntpController.onFormChanged()
        currentPingConfig = PingPresetConfig("192.0.2.99")
        pingController.onFormChanged()
        awaitUntil {
            PresetFeature.NTP in repo.catalog.value.dirtyFeatures &&
                PresetFeature.PING in repo.catalog.value.dirtyFeatures
        }

        // Re-apply NTP-only environment: NTP resets, uncovered Ping keeps its unsaved field edit!
        repo.selectEnvironment(env.ref, forceReapply = true)
        awaitUntil { currentNtpConfig.server == "ntp1.example.org" }
        assertEquals("192.0.2.99", currentPingConfig.host)
        assertEquals(pingMain.ref, repo.catalog.value.selectedPreset(PresetFeature.PING)?.ref)
        assertTrue(PresetFeature.PING in repo.catalog.value.dirtyFeatures)
        assertFalse(PresetFeature.NTP in repo.catalog.value.dirtyFeatures)

        // Cancelling the Ping controller scope (simulating leaving the screen) clears its ephemeral dirty flag
        pingScope.coroutineContext[Job]?.cancel()
        awaitUntil { PresetFeature.PING !in repo.catalog.value.dirtyFeatures }
        assertFalse(PresetFeature.PING in repo.catalog.value.dirtyFeatures)
    }

    @Test
    fun `repair active environment reapplies selections, rename enforces MDM lock, and export bundles exportable MDM refs`() = runTest {
        val dir = tempFolder.newFolder("env-repair-rename-export")
        val (_, _, repo) = newRepo(dir)
        repo.awaitLoaded()

        val pingOld = repo.createLocalPreset(
            name = "Old Ping",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("10.0.0.1"),
            selectAfterCreate = false,
        ).getOrThrow()
        val pingReplacement = repo.createLocalPreset(
            name = "Replacement Ping",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("10.0.0.2"),
            selectAfterCreate = false,
        ).getOrThrow()

        repo.replaceManagedCatalog(
            managedPresetsList = listOf(
                Preset(
                    id = "mdm_exportable_ntp",
                    name = "Exportable IT NTP",
                    feature = PresetFeature.NTP,
                    source = PresetSource.MDM,
                    configuration = NtpPresetConfig("time.corp.example", 123),
                    exportable = true,
                ),
                Preset(
                    id = "mdm_secret_curl",
                    name = "Secret IT Curl",
                    feature = PresetFeature.CURL,
                    source = PresetSource.MDM,
                    configuration = CurlPresetConfig("secret.internal/health"),
                    exportable = false,
                ),
            ),
            managedEnvironmentsList = listOf(
                PresetEnvironment(
                    id = "mdm_env_locked",
                    name = "Locked IT Env",
                    selections = mapOf(PresetFeature.NTP to "mdm_exportable_ntp"),
                    source = PresetSource.MDM,
                )
            ),
        )

        val personalEnv = repo.createLocalEnvironment(
            name = "Site Repairable",
            selections = mapOf(
                PresetFeature.PING to pingOld.id,
                PresetFeature.NTP to "mdm_exportable_ntp",
                PresetFeature.CURL to "mdm_secret_curl",
            ),
            selectAfterCreate = true,
        ).getOrThrow()

        // Delete pingOld -> missing reference
        repo.deletePreset(pingOld.ref).getOrThrow()
        assertEquals(mapOf(PresetFeature.PING to pingOld.id), repo.catalog.value.missingEnvironmentReferences(personalEnv))

        // Export personal env referencing both exportable & non-exportable MDM presets
        val exported = PresetJsonCodec.exportToJson(
            allPresets = repo.catalog.value.presets,
            includeManaged = false,
            allEnvironments = repo.catalog.value.environments,
            selectedEnvironments = listOf(personalEnv),
            includeReferencedPresets = true,
        )
        assertEquals(1, exported.exportedEnvironmentCount)
        assertEquals(1, exported.exportedCount) // mdm_exportable_ntp bundled!
        assertEquals(1, exported.excludedMdmCount) // mdm_secret_curl excluded!
        assertTrue(exported.json.contains("time.corp.example"))
        assertFalse(exported.json.contains("secret.internal/health"))
        assertFalse(exported.json.contains("Secret IT Curl"))

        // Repair active environment with reapplyIfActive = true -> selects pingReplacement cleanly
        repo.updateEnvironment(
            ref = personalEnv.ref,
            selections = mapOf(PresetFeature.PING to pingReplacement.id),
            reapplyIfActive = true,
        ).getOrThrow()
        assertEquals(pingReplacement.ref, repo.catalog.value.selectedPreset(PresetFeature.PING)?.ref)
        assertTrue(repo.catalog.value.missingEnvironmentReferences(repo.catalog.value.selectedEnvironment!!).isEmpty())

        // Rename personal environment succeeds, MDM environment rename fails
        repo.renameEnvironment(personalEnv.ref, "Site Repaired").getOrThrow()
        assertEquals("Site Repaired", repo.catalog.value.findEnvironment(personalEnv.ref)?.name)
        assertTrue(repo.renameEnvironment(PresetRef(PresetSource.MDM, "mdm_env_locked"), "Hacked").isFailure)

        // Load sample environment creates Public Baseline inactive with 0 missing refs
        val sampleRes = repo.loadSampleEnvironment().getOrThrow()
        assertEquals(1, sampleRes.addedEnvironments)
        assertEquals(4, sampleRes.addedPresets)
        val sampleEnv = repo.catalog.value.environments.first { it.id == "sample-env-public" }
        assertTrue(repo.catalog.value.missingEnvironmentReferences(sampleEnv).isEmpty())
        // Active environment remains Site Repaired (sample env not auto-activated)
        assertEquals(personalEnv.ref, repo.catalog.value.activeEnvironment)
    }
}
