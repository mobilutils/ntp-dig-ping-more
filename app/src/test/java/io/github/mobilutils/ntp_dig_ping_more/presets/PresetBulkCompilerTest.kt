package io.github.mobilutils.ntp_dig_ping_more.presets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetBulkCompilerTest {

    @Test
    fun `compileMultiPresetRun_preservesOrderAndGuardsShadowedMdmId`() {
        val mdmNtp = Preset(
            id = "shared-ntp",
            name = "MDM NTP",
            feature = PresetFeature.NTP,
            source = PresetSource.MDM,
            configuration = NtpPresetConfig("ntp.corp.local", 123),
        )
        val localNtpShadowed = Preset(
            id = "shared-ntp",
            name = "Personal NTP",
            feature = PresetFeature.NTP,
            source = PresetSource.LOCAL,
            configuration = NtpPresetConfig("time.cloudflare.com", 1123),
            ipv6 = true,
        )
        val localNtpNormal = Preset(
            id = "google-ntp",
            name = "Google NTP",
            feature = PresetFeature.NTP,
            source = PresetSource.LOCAL,
            configuration = NtpPresetConfig("time.google.com", 123),
        )
        val catalog = PresetCatalog(presets = listOf(mdmNtp, localNtpShadowed, localNtpNormal))

        // Select in explicit tap order: normal first, shadowed second
        val compiled = PresetBulkCompiler.compileMultiPresetRun(
            presets = listOf(localNtpNormal, localNtpShadowed),
            catalog = catalog,
        )

        val entries = compiled.commands.entries.toList()
        assertEquals(2, entries.size)
        assertEquals("01_google_ntp", entries[0].key)
        assertEquals("ntp --preset google-ntp", entries[0].value)

        // Shadowed personal preset must be expanded directly instead of emitting `--preset shared-ntp`
        assertEquals("02_personal_ntp", entries[1].key)
        assertFalse(entries[1].value.contains("--preset"))
        assertEquals("ntp --ipv6 -p 1123 time.cloudflare.com", entries[1].value)
    }

    @Test
    fun `compileEnvironmentRun_compilesAssignedToolsAndPreservesMissingRef`() {
        val ntp = Preset("ntp1", "NTP 1", PresetFeature.NTP, PresetSource.LOCAL, NtpPresetConfig("pool.ntp.org"))
        val env = PresetEnvironment(
            id = "env-1",
            name = "Prod",
            selections = linkedMapOf(
                PresetFeature.PING to "missing-ping",
                PresetFeature.NTP to "ntp1",
            ),
        )
        val compiled = PresetBulkCompiler.compileEnvironmentRun(env, PresetCatalog(presets = listOf(ntp)))
        val cmds = compiled.commands.values.toList()
        // Canonical PresetFeature order: NTP before PING
        assertEquals(listOf("ntp --preset ntp1", "ping --preset missing-ping"), cmds)
    }

    @Test
    fun `compileWorkflowRun_preservesAllStepTypesAndToBulkJsonRoundTrips`() {
        val ping = Preset("gw", "Gateway", PresetFeature.PING, PresetSource.LOCAL, PingPresetConfig("10.0.0.1"))
        val curl = Preset(
            id = "api",
            name = "API",
            feature = PresetFeature.CURL,
            source = PresetSource.LOCAL,
            configuration = CurlPresetConfig(target = "api.example.com", https = true),
        )
        val workflow = PresetWorkflow(
            id = "wf-1",
            name = "Full Audit",
            steps = listOf(
                WorkflowStep.Comment("Start audit"),
                WorkflowStep.PresetCommand(PresetFeature.PING, "gw", label = "Ping GW", extraArgs = "-c 5"),
                WorkflowStep.Sleep(4),
                WorkflowStep.PresetCommand(PresetFeature.CURL, "api", label = "API Probe"),
                WorkflowStep.PresetCommand(PresetFeature.PING, "gw", label = "Ping GW"), // duplicate label
            ),
        )
        val compiled = PresetBulkCompiler.compileWorkflowRun(
            workflow = workflow,
            catalog = PresetCatalog(presets = listOf(ping, curl)),
        )
        val keys = compiled.commands.keys.toList()
        val vals = compiled.commands.values.toList()
        assertEquals(listOf("01_note", "02_ping_gw", "03_sleep_4s", "04_api_probe", "05_ping_gw"), keys)
        assertEquals("comment \"Start audit\"", vals[0])
        assertEquals("ping --preset gw -c 5", vals[1])
        assertEquals("sleep 4", vals[2])
        assertEquals("curl --preset api", vals[3])
        assertEquals("ping --preset gw", vals[4])

        val bulkJson = PresetBulkCompiler.toBulkJson(compiled)
        assertTrue(bulkJson.contains("\"02_ping_gw\": \"ping --preset gw -c 5\""))
    }

    @Test
    fun `expandPreset_appliesExtraArgsAndRejectsInvalidFlags`() {
        val ping = Preset("p1", "GW", PresetFeature.PING, PresetSource.LOCAL, PingPresetConfig("1.1.1.1"), ipv6 = false)
        assertEquals(
            "ping --ipv4 -c 5 1.1.1.1",
            BulkPresetExpander.expandPreset(ping, "-c 5").getOrThrow(),
        )
        assertTrue(BulkPresetExpander.expandPreset(ping, "--preset other").isFailure)
        assertTrue(BulkPresetExpander.expandPreset(ping, "--ipv4 --ipv6").isFailure)
    }
}
