package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PresetWorkflowCodecAndRepoTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.newRepo(clock: () -> Long = { 1_750_000_000_000L }): Pair<PresetStore, PresetRepository> {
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
            clockMillis = clock,
        )
    }

    @Test
    fun `validateWorkflow_rejectsInvalidArgsSleepAndComments_andNormalizesValidWorkflow`() {
        val valid = PresetWorkflow(
            id = "wf-check1",
            name = "  Site Check  ",
            description = "  Baseline  ",
            tags = listOf("prod", "prod", "network"),
            steps = listOf(
                WorkflowStep.Comment(text = "  Start  "),
                WorkflowStep.PresetCommand(
                    feature = PresetFeature.PING,
                    presetId = "ping-gw",
                    label = "  Ping GW  ",
                    extraArgs = "  -c 4  ",
                ),
                WorkflowStep.Sleep(seconds = 5),
            ),
        )
        val validated = PresetValidator.validateWorkflow(valid).getOrThrow()
        assertEquals("Site Check", validated.name)
        assertEquals("Baseline", validated.description)
        assertEquals(listOf("prod", "network"), validated.tags)
        val cmdStep = validated.steps[1] as WorkflowStep.PresetCommand
        assertEquals("Ping GW", cmdStep.label)
        assertEquals("-c 4", cmdStep.extraArgs)

        // Rejects --preset in extraArgs
        assertTrue(
            PresetValidator.validateWorkflow(
                valid.copy(
                    steps = listOf(
                        WorkflowStep.PresetCommand(PresetFeature.PING, "ping-gw", extraArgs = "--preset other")
                    )
                )
            ).isFailure
        )
        // Rejects unclosed quote in extraArgs
        assertTrue(
            PresetValidator.validateWorkflow(
                valid.copy(
                    steps = listOf(
                        WorkflowStep.PresetCommand(PresetFeature.CURL, "curl-1", extraArgs = "-H \"X-Test: 1")
                    )
                )
            ).isFailure
        )
        // Rejects sleep outside 1..3600
        assertTrue(
            PresetValidator.validateWorkflow(
                valid.copy(steps = listOf(WorkflowStep.Sleep(seconds = 0)))
            ).isFailure
        )
        assertTrue(
            PresetValidator.validateWorkflow(
                valid.copy(steps = listOf(WorkflowStep.Sleep(seconds = 3601)))
            ).isFailure
        )
        // Rejects empty steps
        assertTrue(
            PresetValidator.validateWorkflow(valid.copy(steps = emptyList())).isFailure
        )
    }

    @Test
    fun `workflowCrud_mdmLock_persistenceAndSampleWorkflow`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dir = tempFolder.newFolder("wf-crud")
        val jsonFile = dir.resolve("personal.json")
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            dir.resolve("sel.preferences_pb")
        }
        val selStore = PresetSelectionStore(ds)
        val repo = PresetRepository(PresetStore(jsonFile), selStore, dispatcher)
        repo.awaitLoaded()

        val ping = repo.createLocalPreset("Ping 1.1.1.1", PresetFeature.PING, PingPresetConfig("1.1.1.1")).getOrThrow()
        val wf = repo.createLocalWorkflow(
            name = "Quick Ping",
            description = "Two pings",
            tags = listOf("ops"),
            steps = listOf(
                WorkflowStep.Comment("Start"),
                WorkflowStep.PresetCommand(PresetFeature.PING, ping.id, extraArgs = "-c 2"),
                WorkflowStep.Sleep(2),
            ),
        ).getOrThrow()
        assertTrue(wf.id.startsWith("wf-"))

        repo.renameWorkflow(wf.ref, "Quick Ping Renamed").getOrThrow()
        val copy = repo.duplicateWorkflow(wf.ref).getOrThrow()
        assertEquals("Quick Ping Renamed (copy)", copy.name)

        // Restart persistence
        val reloaded = PresetRepository(PresetStore(jsonFile), selStore, dispatcher)
        reloaded.awaitLoaded()
        assertEquals(2, reloaded.catalog.value.workflows.size)

        // MDM immutability
        val mdmWf = PresetWorkflow(
            id = "mdm-wf",
            name = "Corporate Audit",
            steps = listOf(WorkflowStep.PresetCommand(PresetFeature.PING, ping.id)),
            source = PresetSource.MDM,
        )
        reloaded.replaceManagedCatalog(emptyList(), emptyList(), listOf(mdmWf))
        assertTrue(reloaded.updateWorkflow(mdmWf.ref, name = "Changed").isFailure)
        assertTrue(reloaded.deleteWorkflow(mdmWf.ref).isFailure)
        val duplicatedMdm = reloaded.duplicateWorkflow(mdmWf.ref).getOrThrow()
        assertEquals(PresetSource.LOCAL, duplicatedMdm.source)

        // Delete personal workflow
        reloaded.deleteWorkflow(wf.ref).getOrThrow()
        assertFalse(reloaded.catalog.value.workflows.any { it.ref == wf.ref })

        // Load sample workflow adds referenced sample presets + workflow idempotently
        val sampleRes = reloaded.loadSampleWorkflow().getOrThrow()
        assertEquals(1, sampleRes.addedWorkflows)
        assertTrue(sampleRes.addedPresets >= 4)
        val secondLoad = reloaded.loadSampleWorkflow().getOrThrow()
        assertEquals(0, secondLoad.addedWorkflows)
    }

    @Test
    fun `jsonCodec_workflowExportImport_rewritesConflictingPresetIds_andUndoRestores`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (_, sourceRepo) = newRepo()
        sourceRepo.awaitLoaded()

        val curl = Preset(
            id = "api-health",
            name = "API Health",
            feature = PresetFeature.CURL,
            source = PresetSource.LOCAL,
            configuration = CurlPresetConfig(
                target = "api.example.com/health",
                https = true,
                headers = listOf("Authorization" to "Bearer secret"),
            ),
        )
        val mdmHidden = Preset(
            id = "secret-ping",
            name = "Secret Ping",
            feature = PresetFeature.PING,
            source = PresetSource.MDM,
            configuration = PingPresetConfig("10.0.0.1"),
            exportable = false,
        )
        sourceRepo.replaceManagedCatalog(listOf(mdmHidden), emptyList())
        val createdCurl = sourceRepo.createLocalPreset(
            name = curl.name,
            feature = curl.feature,
            configuration = curl.configuration,
        ).getOrThrow()

        val wf = sourceRepo.createLocalWorkflow(
            name = "API Check",
            description = "Checks secret ping + API",
            tags = listOf("api"),
            steps = listOf(
                WorkflowStep.PresetCommand(PresetFeature.PING, "secret-ping"),
                WorkflowStep.PresetCommand(PresetFeature.CURL, createdCurl.id, extraArgs = "-m 5"),
                WorkflowStep.Sleep(3),
            ),
        ).getOrThrow()

        // Single-workflow export with referenced presets excludes non-exportable MDM preset & flags Curl headers
        val exportWithRefs = PresetJsonCodec.exportToJson(
            allPresets = sourceRepo.catalog.value.presets,
            includeManaged = false,
            allWorkflows = sourceRepo.catalog.value.workflows,
            selectedWorkflows = listOf(wf),
            includeReferencedPresets = true,
        )
        assertEquals(1, exportWithRefs.exportedWorkflowCount)
        assertEquals(1, exportWithRefs.exportedCount)
        assertEquals(1, exportWithRefs.excludedMdmCount)
        assertEquals(1, exportWithRefs.curlWithHeadersCount)

        val exportWithoutRefs = PresetJsonCodec.exportToJson(
            allPresets = sourceRepo.catalog.value.presets,
            includeManaged = false,
            allWorkflows = sourceRepo.catalog.value.workflows,
            selectedWorkflows = listOf(wf),
            includeReferencedPresets = false,
        )
        assertEquals(1, exportWithoutRefs.exportedWorkflowCount)
        assertEquals(0, exportWithoutRefs.exportedCount)

        // Import into target repo that already has a DIFFERENT preset with the same ID -> KEEP_BOTH rewrites workflow step ID
        val (_, targetRepo) = newRepo()
        targetRepo.awaitLoaded()
        val conflictingPayload = """
            {
              "schemaVersion": 1,
              "presets": {
                "curl": [
                  {
                    "id": "${createdCurl.id}",
                    "name": "Different Curl",
                    "target": "other.example.com"
                  }
                ]
              }
            }
        """.trimIndent()
        val prepParsed = PresetJsonCodec.parseImportPayload(conflictingPayload) as PresetImportParseResult.Success
        targetRepo.applyImport(
            PresetJsonCodec.buildImportPreview(prepParsed, targetRepo.catalog.value, PresetImportMode.MERGE)
        ).getOrThrow()

        val parsedWfImport = PresetJsonCodec.parseImportPayload(exportWithRefs.json) as PresetImportParseResult.Success
        val preview = PresetJsonCodec.buildImportPreview(
            parsed = parsedWfImport,
            existingCatalog = targetRepo.catalog.value,
            mode = PresetImportMode.MERGE,
            globalConflictResolution = ConflictResolution.KEEP_BOTH,
        )
        assertEquals(1, preview.conflictCount)
        assertEquals(1, preview.newWorkflowCount)
        assertEquals(1, preview.workflows.single().missingReferences.size) // secret-ping wasn't exported

        val summary = targetRepo.applyImport(preview).getOrThrow()
        assertEquals(1, summary.addedWorkflowsCount)
        val importedWf = targetRepo.catalog.value.workflows.single()
        val curlStep = importedWf.steps[1] as WorkflowStep.PresetCommand
        // Rewritten ID must point to the newly added Curl preset, NOT the conflicting one
        assertTrue(curlStep.presetId != createdCurl.id)
        assertNotNull(targetRepo.catalog.value.resolvePresetById(PresetFeature.CURL, curlStep.presetId))

        // Undo restores pre-workflow state
        targetRepo.undoLastImport().getOrThrow()
        assertTrue(targetRepo.catalog.value.workflows.isEmpty())
    }

    @Test
    fun `managedPresetProvider_syncsWorkflowsFromMdmJson_andReportsDiff`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val dispatcher = StandardTestDispatcher(testScheduler)
        val (_, repo) = newRepo()
        repo.awaitLoaded()

        val configFlow = MutableStateFlow(ManagedConfig())
        val mockManagedRepo = mockk<ManagedConfigRepository>(relaxed = true)
        every { mockManagedRepo.configFlow } returns configFlow

        val provider = ManagedPresetProvider(
            managedConfigRepository = mockManagedRepo,
            presetRepository = repo,
            dispatcher = dispatcher,
            clockMillis = { 1234L },
        )
        advanceUntilIdle()

        configFlow.value = ManagedConfig(
            presetsJson = """
                {
                  "schemaVersion": 1,
                  "presets": {
                    "ping": [{ "id": "gw", "name": "GW", "host": "10.0.0.1" }]
                  },
                  "workflows": [
                    {
                      "id": "corp-check",
                      "name": "Corp Check",
                      "steps": [
                        { "type": "preset", "feature": "ping", "presetId": "gw" }
                      ]
                    }
                  ]
                }
            """.trimIndent()
        )
        advanceUntilIdle()

        assertEquals(1, repo.catalog.value.workflows.size)
        assertEquals(PresetSource.MDM, repo.catalog.value.workflows.single().source)
        assertEquals(1, provider.diagnostics.value.managedWorkflowCount)
        assertEquals(1, provider.diagnostics.value.lastDiff?.workflowAdded)

        provider.close()
    }
}
