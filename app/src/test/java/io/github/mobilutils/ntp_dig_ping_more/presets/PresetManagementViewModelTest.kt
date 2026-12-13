package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PresetManagementViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.newRepo(): PresetRepository {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dir = tempFolder.newFolder()
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            dir.resolve("sel.preferences_pb")
        }
        return PresetRepository(
            store = PresetStore(dir.resolve("personal.json")),
            selectionStore = PresetSelectionStore(ds),
            ioDispatcher = dispatcher,
        )
    }

    @Test
    fun `crud_and_mdmLockEnforcement_and_samplePack`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = newRepo()
        repo.awaitLoaded()
        repo.replaceManagedPresets(
            listOf(
                Preset(
                    id = "corp_ping",
                    name = "Corp Ping",
                    feature = PresetFeature.PING,
                    source = PresetSource.MDM,
                    configuration = PingPresetConfig("10.0.0.1"),
                )
            )
        )

        val vm = PresetManagementViewModel(presetRepository = repo)
        advanceTimeBy(200)
        advanceUntilIdle()

        assertEquals(0, vm.uiState.value.personalCount)
        assertEquals(1, vm.uiState.value.managedCount)

        // Load sample pack -> adds 7 LOCAL presets
        vm.loadSamplePack()
        advanceUntilIdle()
        assertEquals(7, vm.uiState.value.personalCount)
        assertEquals(1, vm.uiState.value.managedCount)

        // Attempting to update or delete MDM preset is ignored safely
        val mdmPreset = vm.uiState.value.groupedPresets[PresetFeature.PING]!!.first { it.source == PresetSource.MDM }
        vm.deletePreset(mdmPreset)
        vm.updatePreset(mdmPreset, "Hacked", PingPresetConfig("1.2.3.4"), null, null, emptyList())
        advanceUntilIdle()
        assertEquals("Corp Ping", repo.catalog.value.forFeature(PresetFeature.PING).first { it.source == PresetSource.MDM }.name)

        // Duplicate MDM creates an editable LOCAL copy
        vm.duplicatePreset(mdmPreset)
        advanceUntilIdle()
        assertEquals(8, vm.uiState.value.personalCount)
    }

    @Test
    fun `scaleTest_handlesAtLeast100PresetsPerFeatureSmoothly`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = newRepo()
        repo.awaitLoaded()

        // Build 110 presets per feature (770 presets total) and import in one atomic batch
        val builder = StringBuilder("""{"schemaVersion":1,"presets":{""")
        PresetFeature.entries.forEachIndexed { fIdx, feature ->
            if (fIdx > 0) builder.append(',')
            builder.append('"').append(feature.canonicalKey).append("\":[")
            for (i in 0 until 110) {
                if (i > 0) builder.append(',')
                val cfgFields = when (feature) {
                    PresetFeature.NTP -> "\"server\":\"ntp$i.example.com\",\"port\":123"
                    PresetFeature.DIG -> "\"server\":\"1.1.1.1\",\"fqdn\":\"host$i.example.com\""
                    PresetFeature.PING -> "\"host\":\"192.0.2.${i % 250}\""
                    PresetFeature.PORT_SCANNER -> "\"host\":\"scan$i.example.com\",\"ports\":\"80,443\""
                    PresetFeature.HTTPS_CERT -> "\"host\":\"cert$i.example.com\",\"port\":443"
                    PresetFeature.TRACEROUTE -> "\"target\":\"trace$i.example.com\""
                    PresetFeature.CURL -> "\"target\":\"api$i.example.com/health\",\"https\":true"
                }
                val tag = if (i == 77) "[\"needle\"]" else "[\"bulk\"]"
                builder.append("{\"id\":\"${feature.canonicalKey}_$i\",\"name\":\"${feature.name} Preset $i\",\"tags\":$tag,$cfgFields}")
            }
            builder.append(']')
        }
        builder.append("}}")

        val vm = PresetManagementViewModel(presetRepository = repo)
        advanceTimeBy(200)
        advanceUntilIdle()

        val startMs = System.currentTimeMillis()
        vm.parseAndPreviewImport(builder.toString())
        advanceUntilIdle()
        val preview = vm.uiState.value.importPreview
        assertNotNull(preview)
        assertEquals(770, preview!!.newCount)

        vm.applyImportPreview()
        advanceUntilIdle()
        assertEquals(770, vm.uiState.value.totalCount)
        assertTrue(PresetFeature.entries.all { (vm.uiState.value.groupedPresets[it]?.size ?: 0) == 110 })

        // Debounced search & tag filter across 770 items
        vm.onSearchQueryChange("Preset 77")
        advanceTimeBy(200)
        advanceUntilIdle()
        assertEquals(7, vm.uiState.value.groupedPresets.values.sumOf { it.size })

        vm.onSearchQueryChange("")
        vm.onTagSelected("needle")
        advanceTimeBy(200)
        advanceUntilIdle()
        assertEquals(7, vm.uiState.value.groupedPresets.values.sumOf { it.size })
        val elapsedMs = System.currentTimeMillis() - startMs
        assertTrue("770-preset scale workflow took too long: ${elapsedMs}ms", elapsedMs < 5_000L)
        assertNull(vm.uiState.value.importError)
    }

    @Test
    fun `liveMdmUpdate_recomputesOpenImportPreview_preservingPersonalOverrides`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = newRepo()
        repo.awaitLoaded()

        val local = repo.createLocalPreset(
            name = "Local Ping",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("1.1.1.1"),
        ).getOrThrow()
        repo.replaceManagedPresets(
            listOf(
                Preset(
                    id = "corp_ping",
                    name = "Corp Ping",
                    feature = PresetFeature.PING,
                    source = PresetSource.MDM,
                    configuration = PingPresetConfig("10.0.0.1"),
                )
            )
        )

        val vm = PresetManagementViewModel(presetRepository = repo)
        advanceTimeBy(200)
        advanceUntilIdle()

        val incomingJson = """
            {
              "schemaVersion": 1,
              "presets": {
                "ping": [
                  {"id": "corp_ping", "name": "Corp Ping", "host": "10.0.0.1"},
                  {"id": "${local.id}", "name": "Local Ping v2", "host": "9.9.9.9"}
                ]
              }
            }
        """.trimIndent()
        vm.parseAndPreviewImport(incomingJson)
        advanceUntilIdle()

        val initialPreview = vm.uiState.value.importPreview!!
        val localItem = initialPreview.items.first { it.parsed.explicitId == local.id }
        val corpItemBefore = initialPreview.items.first { it.parsed.explicitId == "corp_ping" }
        assertEquals(ImportItemStatus.IDENTICAL_SKIPPED, corpItemBefore.status)
        assertEquals(ImportItemStatus.CONFLICT, localItem.status)

        vm.overrideItemConflictResolution(localItem.key, ConflictResolution.UPDATE_EXISTING)
        advanceUntilIdle()

        // MDM pushes an updated host for corp_ping while preview is still open
        repo.replaceManagedPresets(
            listOf(
                Preset(
                    id = "corp_ping",
                    name = "Corp Ping",
                    feature = PresetFeature.PING,
                    source = PresetSource.MDM,
                    configuration = PingPresetConfig("10.0.0.2"),
                )
            )
        )
        advanceUntilIdle()

        val refreshed = vm.uiState.value.importPreview!!
        val corpItemAfter = refreshed.items.first { it.parsed.explicitId == "corp_ping" }
        val localItemAfter = refreshed.items.first { it.parsed.explicitId == local.id }
        assertEquals(ImportItemStatus.CONFLICT, corpItemAfter.status)
        assertTrue(corpItemAfter.conflictIsMdm)
        assertEquals(ConflictResolution.UPDATE_EXISTING, localItemAfter.effectiveResolution)
    }

    @Test
    fun `renamePreset_updatesPersonalName_and_ignoresMdm`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = newRepo()
        repo.awaitLoaded()

        val local = repo.createLocalPreset(
            name = "Old Name",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("1.1.1.1"),
        ).getOrThrow()
        repo.replaceManagedPresets(
            listOf(
                Preset(
                    id = "corp_ping",
                    name = "Corp Ping",
                    feature = PresetFeature.PING,
                    source = PresetSource.MDM,
                    configuration = PingPresetConfig("10.0.0.1"),
                )
            )
        )

        val vm = PresetManagementViewModel(presetRepository = repo)
        advanceTimeBy(200)
        advanceUntilIdle()

        val mdm = repo.catalog.value.presets.first { it.source == PresetSource.MDM }
        vm.renamePreset(local, "Renamed Ping")
        vm.renamePreset(mdm, "Hacked MDM")
        advanceUntilIdle()

        assertEquals("Renamed Ping", repo.catalog.value.find(local.ref)?.name)
        assertEquals("Corp Ping", repo.catalog.value.find(mdm.ref)?.name)
    }

    @Test
    fun `environmentRename_deleteSnackbar_and_100PlusEnvironmentsScaleSearch`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = newRepo()
        repo.awaitLoaded()

        val p = repo.createLocalPreset(
            name = "Base Ping",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("1.1.1.1"),
        ).getOrThrow()

        // Import 105 environments
        val envJson = buildString {
            append("{\"schemaVersion\":1,\"presets\":{},\"environments\":[")
            for (i in 0 until 105) {
                if (i > 0) append(',')
                append("{\"id\":\"site_$i\",\"name\":\"Site Profile $i\",\"selections\":{\"ping\":\"${p.id}\"}}")
            }
            append("]}")
        }

        val vm = PresetManagementViewModel(presetRepository = repo)
        val snackbars = mutableListOf<PresetMgmtSnackbar>()
        val job = backgroundScope.launch {
            vm.snackbarEvents.collect { snackbars.add(it) }
        }
        advanceTimeBy(200)
        advanceUntilIdle()

        vm.parseAndPreviewImport(envJson)
        advanceUntilIdle()
        vm.applyImportPreview()
        advanceUntilIdle()

        assertEquals(105, vm.uiState.value.totalEnvironmentCount)
        assertTrue(snackbars.any { it.message is io.github.mobilutils.ntp_dig_ping_more.UiText.Res && it.message.resId == io.github.mobilutils.ntp_dig_ping_more.R.string.env_import_applied_msg })

        // Debounced search across 105 environments
        vm.selectTab(PresetMgmtTab.ENVIRONMENTS)
        vm.onSearchQueryChange("Profile 99")
        advanceTimeBy(200)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.filteredEnvironments.size)
        val site99 = vm.uiState.value.filteredEnvironments.single()

        vm.renameEnvironment(site99, "Site 99 Renamed")
        advanceUntilIdle()
        assertEquals("Site 99 Renamed", repo.catalog.value.findEnvironment(site99.ref)?.name)

        vm.deleteEnvironment(repo.catalog.value.findEnvironment(site99.ref)!!)
        advanceUntilIdle()
        assertEquals(104, vm.uiState.value.totalEnvironmentCount)
        assertTrue(snackbars.any { it.message is io.github.mobilutils.ntp_dig_ping_more.UiText.Res && it.message.resId == io.github.mobilutils.ntp_dig_ping_more.R.string.env_msg_deleted })

        job.cancel()
    }
}
