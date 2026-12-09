package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class PresetRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `CRUD lifecycle, ownership enforcement, and independent per-feature selections persist`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val jsonFile = tempFolder.newFolder("presets").resolve("personal.json")
        val dsFile = tempFolder.newFile("preset_selections.preferences_pb").apply { delete() }
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        val selectionStore = PresetSelectionStore(dataStore)

        val repo = PresetRepository(
            store = PresetStore(jsonFile),
            selectionStore = selectionStore,
            ioDispatcher = dispatcher,
            clockMillis = { 1_700_000_000_000L },
        )
        repo.awaitLoaded()

        // Create NTP and Ping local presets
        val ntpCreated = repo.createLocalPreset(
            name = "Corp NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("ntp.corp.local", 1123),
            ipv6 = true,
            tags = listOf("corp", "ntp"),
        ).getOrThrow()
        assertTrue(ntpCreated.id.startsWith("p-"))
        assertEquals(PresetSource.LOCAL, ntpCreated.source)

        val pingCreated = repo.createLocalPreset(
            name = "Core Gateway",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("10.0.0.1"),
            ipv6 = false,
        ).getOrThrow()

        // Both features retain independent selections
        assertEquals(ntpCreated.ref, repo.catalog.value.selectedPreset(PresetFeature.NTP)?.ref)
        assertEquals(pingCreated.ref, repo.catalog.value.selectedPreset(PresetFeature.PING)?.ref)

        // Rename and update local preset succeeds
        val renamed = repo.renamePreset(ntpCreated.ref, "Corp NTP Primary").getOrThrow()
        assertEquals("Corp NTP Primary", renamed.name)

        // Pin & reload from fresh repository backed by same files
        repo.togglePin(pingCreated.ref)
        assertTrue(pingCreated.ref in repo.catalog.value.pinned)

        // Recreate repository backed by same personal.json + selectionStore (simulating app restart)
        val reloaded = PresetRepository(
            store = PresetStore(jsonFile),
            selectionStore = selectionStore,
            ioDispatcher = dispatcher,
        )
        reloaded.awaitLoaded()

        assertEquals("Corp NTP Primary", reloaded.catalog.value.selectedPreset(PresetFeature.NTP)?.name)
        assertEquals(pingCreated.ref, reloaded.catalog.value.selectedPreset(PresetFeature.PING)?.ref)
        assertTrue(pingCreated.ref in reloaded.catalog.value.pinned)

        // MDM ownership rules: update/rename/delete fail, select/pin/duplicate succeed
        val managed = Preset(
            id = "gw-par",
            name = "Gateway Paris",
            feature = PresetFeature.PING,
            source = PresetSource.MDM,
            configuration = PingPresetConfig("10.10.0.1"),
            exportable = false,
        )
        reloaded.replaceManagedPresets(listOf(managed))

        assertTrue(reloaded.updatePreset(managed.ref, name = "Hacked").isFailure)
        assertTrue(reloaded.renamePreset(managed.ref, "Hacked").isFailure)
        assertTrue(reloaded.deletePreset(managed.ref).isFailure)

        reloaded.selectPreset(PresetFeature.PING, managed.ref)
        assertEquals(managed.ref, reloaded.catalog.value.selectedPreset(PresetFeature.PING)?.ref)

        val duplicated = reloaded.duplicatePreset(managed.ref, "My Paris Copy").getOrThrow()
        assertEquals(PresetSource.LOCAL, duplicated.source)
        assertEquals("My Paris Copy", duplicated.name)
        assertEquals(PingPresetConfig("10.10.0.1"), duplicated.configuration)

        // Removing selected MDM preset clears selection without auto-selecting another preset
        reloaded.replaceManagedPresets(emptyList())
        assertNull(reloaded.catalog.value.selectedPreset(PresetFeature.PING))

        // Delete local preset cleans up selection and pin
        reloaded.deletePreset(pingCreated.ref).getOrThrow()
        assertFalse(reloaded.catalog.value.presets.any { it.ref == pingCreated.ref })
    }

    @Test
    fun `atomic write failure preserves valid file and corrupt file falls back to bak`() {
        val dir = tempFolder.newFolder("atomic")
        val target = dir.resolve("personal.json")
        val initialStore = PresetStore(target)

        val first = Preset(
            id = "p-1234abcd",
            name = "First",
            feature = PresetFeature.DIG,
            source = PresetSource.LOCAL,
            configuration = DigPresetConfig(server = "", fqdn = "example.com"),
        )
        initialStore.save(listOf(first))
        assertTrue(target.exists())

        val second = first.copy(name = "Second")
        initialStore.save(listOf(second))
        assertTrue(initialStore.backupFile.exists())

        // Corrupt main file -> load() must fall back to .bak ("First")
        target.writeText("{ broken json !!!")
        val recovered = initialStore.load()
        assertEquals(1, recovered.size)
        assertEquals("First", recovered.first().name)

        // Restore valid main file, then fail next write -> original main content remains intact
        initialStore.save(listOf(second))
        val failingStore = PresetStore(target) { _, _, _ ->
            throw IOException("Disk full")
        }
        val beforeContent = target.readText()
        val failed = runCatching {
            failingStore.save(listOf(second.copy(name = "Third")))
        }
        assertTrue(failed.isFailure)
        assertEquals(beforeContent, target.readText())
        assertEquals("Second", initialStore.load().first().name)
    }

    @Test
    fun `cold start preserves persisted MDM ref until replaceManagedPresets confirms removal`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val jsonFile = tempFolder.newFolder("cold").resolve("personal.json")
        val dsFile = tempFolder.newFile("cold_sel.preferences_pb").apply { delete() }
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }

        val mdmRef = PresetRef(PresetSource.MDM, "corp-dns")
        val selectionStore = PresetSelectionStore(dataStore)
        selectionStore.write(
            PresetSelectionData(
                selections = mapOf(PresetFeature.DIG to mdmRef),
                pinned = setOf(mdmRef),
                recentOrder = listOf(mdmRef),
            )
        )

        val repo = PresetRepository(
            store = PresetStore(jsonFile),
            selectionStore = selectionStore,
            ioDispatcher = dispatcher,
        )
        repo.awaitLoaded()

        // Selection is preserved while waiting for M2 managed preset sync
        assertEquals(mdmRef, repo.catalog.value.selections[PresetFeature.DIG])

        val synced = Preset(
            id = "corp-dns",
            name = "Corp DNS",
            feature = PresetFeature.DIG,
            source = PresetSource.MDM,
            configuration = DigPresetConfig("10.0.0.53", "intranet.corp"),
        )
        repo.replaceManagedPresets(listOf(synced))
        assertEquals(synced, repo.catalog.value.selectedPreset(PresetFeature.DIG))
        assertNotNull(repo.catalog.value.selectedPreset(PresetFeature.DIG))
    }
}
