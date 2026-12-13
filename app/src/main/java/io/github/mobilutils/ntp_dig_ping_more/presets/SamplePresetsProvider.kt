package io.github.mobilutils.ntp_dig_ping_more.presets

import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol

/**
 * Bundled sample pack using harmless public endpoints (`pool.ntp.org`, `1.1.1.1`, `example.com`).
 * Samples are stored as user-owned [PresetSource.LOCAL] presets so users can edit or remove them freely.
 */
object SamplePresetsProvider {

    fun buildSamplePresets(nowMillis: Long): List<Preset> = listOf(
        Preset(
            id = "sample-ntp-pool",
            name = "NTP Pool (Public)",
            feature = PresetFeature.NTP,
            source = PresetSource.LOCAL,
            configuration = NtpPresetConfig(server = "pool.ntp.org", port = 123),
            description = "Public NTP Pool time server",
            tags = listOf("sample", "public"),
            createdAt = nowMillis,
            updatedAt = nowMillis,
        ),
        Preset(
            id = "sample-dig-cloudflare",
            name = "DNS example.com @1.1.1.1",
            feature = PresetFeature.DIG,
            source = PresetSource.LOCAL,
            configuration = DigPresetConfig(server = "1.1.1.1", fqdn = "example.com"),
            description = "Resolve example.com via Cloudflare public DNS",
            tags = listOf("sample", "public"),
            createdAt = nowMillis,
            updatedAt = nowMillis,
        ),
        Preset(
            id = "sample-ping-cloudflare",
            name = "Ping 1.1.1.1",
            feature = PresetFeature.PING,
            source = PresetSource.LOCAL,
            configuration = PingPresetConfig(host = "1.1.1.1"),
            description = "Connectivity check to Cloudflare anycast DNS",
            tags = listOf("sample", "public"),
            createdAt = nowMillis,
            updatedAt = nowMillis,
        ),
        Preset(
            id = "sample-portscan-example",
            name = "Web Ports example.com",
            feature = PresetFeature.PORT_SCANNER,
            source = PresetSource.LOCAL,
            configuration = PortScanPresetConfig(
                host = "example.com",
                ports = "80,443",
                protocol = PortScannerProtocol.TCP,
            ),
            description = "Check HTTP and HTTPS ports on example.com",
            tags = listOf("sample", "web"),
            createdAt = nowMillis,
            updatedAt = nowMillis,
        ),
        Preset(
            id = "sample-cert-example",
            name = "TLS Cert example.com",
            feature = PresetFeature.HTTPS_CERT,
            source = PresetSource.LOCAL,
            configuration = HttpsCertPresetConfig(host = "example.com", port = 443),
            description = "Inspect the public HTTPS certificate chain of example.com",
            tags = listOf("sample", "tls"),
            createdAt = nowMillis,
            updatedAt = nowMillis,
        ),
        Preset(
            id = "sample-trace-example",
            name = "Traceroute example.com",
            feature = PresetFeature.TRACEROUTE,
            source = PresetSource.LOCAL,
            configuration = TraceroutePresetConfig(target = "example.com"),
            description = "Trace network path to example.com",
            tags = listOf("sample", "public"),
            createdAt = nowMillis,
            updatedAt = nowMillis,
        ),
        Preset(
            id = "sample-curl-example",
            name = "HTTPS HEAD example.com",
            feature = PresetFeature.CURL,
            source = PresetSource.LOCAL,
            configuration = CurlPresetConfig(
                target = "example.com",
                https = true,
                options = setOf(CurlOption.HEAD, CurlOption.TIMING),
            ),
            description = "Quick HTTPS HEAD & timing probe against example.com",
            tags = listOf("sample", "web"),
            createdAt = nowMillis,
            updatedAt = nowMillis,
        ),
    )

    fun buildSampleEnvironments(nowMillis: Long): List<PresetEnvironment> = listOf(
        PresetEnvironment(
            id = "sample-env-public",
            name = "Public Baseline",
            description = "Switches NTP, DIG, Ping, and cURL to public sample targets.",
            selections = linkedMapOf(
                PresetFeature.NTP to "sample-ntp-pool",
                PresetFeature.DIG to "sample-dig-cloudflare",
                PresetFeature.PING to "sample-ping-cloudflare",
                PresetFeature.CURL to "sample-curl-example",
            ),
            source = PresetSource.LOCAL,
            createdAt = nowMillis,
            updatedAt = nowMillis,
        ),
    )

    fun buildSampleWorkflows(nowMillis: Long): List<PresetWorkflow> = listOf(
        PresetWorkflow(
            id = "sample-wf-baseline-health",
            name = "Public Baseline Check",
            description = "Checks DNS resolution, ICMP latency, NTP clock offset, and HTTPS cert/headers.",
            tags = listOf("sample", "healthcheck"),
            steps = listOf(
                WorkflowStep.Comment(text = "Start baseline diagnostics"),
                WorkflowStep.PresetCommand(
                    feature = PresetFeature.DIG,
                    presetId = "sample-dig-cloudflare",
                    label = "Resolve example.com",
                ),
                WorkflowStep.PresetCommand(
                    feature = PresetFeature.PING,
                    presetId = "sample-ping-cloudflare",
                    label = "Ping 1.1.1.1",
                    extraArgs = "-c 3",
                ),
                WorkflowStep.PresetCommand(
                    feature = PresetFeature.NTP,
                    presetId = "sample-ntp-pool",
                    label = "Check NTP offset",
                ),
                WorkflowStep.PresetCommand(
                    feature = PresetFeature.HTTPS_CERT,
                    presetId = "sample-cert-example",
                    label = "Verify TLS certificate",
                ),
                WorkflowStep.PresetCommand(
                    feature = PresetFeature.CURL,
                    presetId = "sample-curl-example",
                    label = "HTTP HEAD probe",
                ),
            ),
            source = PresetSource.LOCAL,
            createdAt = nowMillis,
            updatedAt = nowMillis,
        ),
    )
}
