package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.compose.runtime.saveable.SaverScope
import io.github.mobilutils.ntp_dig_ping_more.DigRecordType
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetUiSaversTest {

    private val allowAllSaverScope = SaverScope { true }

    @Test
    fun `encode and decode preset preserves MDM source and encrypts sensitive curl headers`() {
        val secretToken = "Bearer super-secret-token-value-123"
        val preset = Preset(
            id = "curl-auth",
            name = "API Auth",
            feature = PresetFeature.CURL,
            source = PresetSource.MDM,
            configuration = CurlPresetConfig(
                target = "api.example.com/v1",
                https = true,
                options = setOf(CurlOption.VERBOSE, CurlOption.FOLLOW_REDIRECTS),
                resolveTargetMode = true,
                resolveRules = listOf("api.example.com:443:192.0.2.10"),
                headers = listOf(
                    "Authorization" to secretToken,
                    "Accept" to "application/json",
                ),
                userAgent = "CustomAgent/1.0",
            ),
            ipv6 = true,
            description = "Managed API probe",
            tags = listOf("prod", "api"),
            exportable = false,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_123_000L,
        )

        val encoded = PresetUiCodec.encodePreset(preset)
        assertFalse("Sensitive header must not be serialized in plaintext", encoded.contains(secretToken))
        assertTrue("Non-sensitive header should remain readable", encoded.contains("application/json"))

        val decoded = PresetUiCodec.decodePreset(encoded)
        assertEquals(preset, decoded)
    }

    @Test
    fun `encode and decode preset round-trips all tool configurations`() {
        val presets = listOf(
            Preset(
                id = "ntp-1",
                name = "NTP",
                feature = PresetFeature.NTP,
                source = PresetSource.LOCAL,
                configuration = NtpPresetConfig(server = "time.example.com", port = 1123),
            ),
            Preset(
                id = "dig-1",
                name = "DIG",
                feature = PresetFeature.DIG,
                source = PresetSource.IMPORTED,
                configuration = DigPresetConfig(
                    server = "1.1.1.1",
                    fqdn = "example.com",
                    recordTypes = listOf(DigRecordType.A, DigRecordType.MX, DigRecordType.TXT),
                ),
            ),
            Preset(
                id = "ping-1",
                name = "Ping",
                feature = PresetFeature.PING,
                source = PresetSource.LOCAL,
                configuration = PingPresetConfig(host = "1.1.1.1"),
                ipv6 = false,
            ),
            Preset(
                id = "scan-1",
                name = "Scan",
                feature = PresetFeature.PORT_SCANNER,
                source = PresetSource.LOCAL,
                configuration = PortScanPresetConfig(
                    host = "10.0.0.1",
                    ports = "53,123",
                    protocol = PortScannerProtocol.UDP,
                ),
            ),
            Preset(
                id = "cert-1",
                name = "Cert",
                feature = PresetFeature.HTTPS_CERT,
                source = PresetSource.LOCAL,
                configuration = HttpsCertPresetConfig(host = "example.com", port = 8443),
            ),
            Preset(
                id = "trace-1",
                name = "Trace",
                feature = PresetFeature.TRACEROUTE,
                source = PresetSource.LOCAL,
                configuration = TraceroutePresetConfig(target = "example.com", maxHops = 15),
            ),
        )

        presets.forEach { preset ->
            val decoded = PresetUiCodec.decodePreset(PresetUiCodec.encodePreset(preset))
            assertEquals(preset, decoded)
        }
    }

    @Test
    fun `encode and decode environment preserves source and selections`() {
        val env = PresetEnvironment(
            id = "env-site-a",
            name = "Site A",
            description = "Primary site",
            selections = mapOf(
                PresetFeature.NTP to "ntp-1",
                PresetFeature.DIG to "dig-1",
                PresetFeature.CURL to "curl-1",
            ),
            source = PresetSource.MDM,
            createdAt = 100L,
            updatedAt = 200L,
        )

        val decoded = PresetUiCodec.decodeEnvironment(PresetUiCodec.encodeEnvironment(env))
        assertEquals(env, decoded)
    }

    @Test
    fun `encode and decode workflow draft preserves empty comment and zero sleep`() {
        val draftWorkflow = PresetWorkflow(
            id = "wf-draft",
            name = "Draft WF",
            description = "",
            tags = listOf("ops"),
            steps = listOf(
                WorkflowStep.PresetCommand(
                    feature = PresetFeature.PING,
                    presetId = "",
                    label = "Step 1",
                    extraArgs = "-c 2",
                ),
                WorkflowStep.Sleep(seconds = 0, label = "Pause"),
                WorkflowStep.Comment(text = ""),
            ),
            source = PresetSource.LOCAL,
        )
        val explicitPreset = Preset(
            id = "ping-local",
            name = "Local Ping",
            feature = PresetFeature.PING,
            source = PresetSource.LOCAL,
            configuration = PingPresetConfig(host = "example.com"),
        )
        val draftInit = WorkflowDraftInit(
            editingWorkflow = draftWorkflow,
            initialSteps = draftWorkflow.steps,
            initialSelectedPresetsByStep = mapOf(0 to explicitPreset),
        )

        val decoded = PresetUiCodec.decodeWorkflowDraftInit(PresetUiCodec.encodeWorkflowDraftInit(draftInit))
        assertEquals(draftInit, decoded)
    }

    @Test
    fun `ToolPresetModalStateSaver round-trips active save dialog and override config`() {
        val state = ToolPresetModalState().apply {
            showPickerSheet = false
            showQuickActionsDialog = false
            showSaveDialog = true
            editingPreset = null
            saveOverrideConfig = PortScanPresetConfig(
                host = "host.example.com",
                ports = "80,443",
                protocol = PortScannerProtocol.TCP,
            )
            saveInitialIpv6 = true
            selectAfterCreate = false
        }

        val saved = with(ToolPresetModalStateSaver) { allowAllSaverScope.save(state) }
        assertNotNull(saved)
        val restored = ToolPresetModalStateSaver.restore(saved!!)
        assertNotNull(restored)
        assertFalse(restored!!.showPickerSheet)
        assertFalse(restored.showQuickActionsDialog)
        assertTrue(restored.showSaveDialog)
        assertNull(restored.editingPreset)
        assertEquals(state.saveOverrideConfig, restored.saveOverrideConfig)
        assertEquals(true, restored.saveInitialIpv6)
        assertFalse(restored.selectAfterCreate)
    }
}
