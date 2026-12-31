package io.github.mobilutils.ntp_dig_ping_more

// ────────────────────────────────────────────────────────────────────
// Data models
// ────────────────────────────────────────────────────────────────────

/**
 * Parsed bulk configuration.
 *
 * @param outputFile  Optional expanded output file path (null = don't write to file).
 * @param commands    Ordered command map (key = command name, value = command string).
 * @param timeoutMs   Optional per-command timeout in milliseconds (null = use default 30s).
 * @param outputAsCsv Optional flag to output results as CSV (default false).
 * @param urlProxyPac Optional PAC script URL. When set, HTTP-based pseudo-commands
 *                    (checkcert, google-timesync) will route traffic through the
 *                    proxy resolved by this PAC script.
 * @param logProxy    Optional flag to enable proxy PAC logging for this batch.
 *                    When `true`, proxy events are logged regardless of the global
 *                    logging toggle. Batch-scoped — does not modify persisted settings.
 */
data class BulkConfig(
    val outputFile: String?,
    val commands: Map<String, String>,
    val timeoutMs: Long? = null,
    val outputAsCsv: Boolean = false,
    val urlProxyPac: String? = null,
    val fileProxyPac: String? = null,
    val logProxy: Boolean? = null,
    val dnsServer: String? = null,
) {
    /**
     * Returns a copy of this config retaining only [selectedKeys] in original iteration order,
     * preserving all header fields for "Re-run failed" and single-step re-runs.
     */
    fun subsetForKeys(selectedKeys: Set<String>): BulkConfig = copy(
        commands = commands.filterKeys { it in selectedKeys }.toMap(LinkedHashMap()),
    )
}

/**
 * Canonical transport / application protocol for CSV telemetry.
 */
enum class BulkProtocol(val csvLabel: String) {
    UDP("UDP"),
    TCP("TCP"),
    ICMP("ICMP"),
    ICMPV6("ICMPv6"),
    DNS_UDP("DNS/UDP"),
    TLS("TLS"),
    HTTP("HTTP"),
    HTTPS("HTTPS"),
    ARP_ICMP("ARP/ICMP"),
    LOCAL("LOCAL"),
}

/**
 * Canonical `UPPER_SNAKE_CASE` condition codes emitted in the CSV `error_states` column.
 */
enum class BulkErrorState {
    // Warnings / non-fatal conditions
    CERT_EXPIRED,
    CERT_UNTRUSTED,
    CERT_EXPIRING_SOON,
    TLS_BYPASSED_INSECURE,
    SCHEME_CONFLICT_HTTP,
    NODATA,
    PACKET_LOSS_PARTIAL,
    MAX_HOPS_UNREACHED,
    ALL_PORTS_CLOSED,

    // DNS errors
    NO_AAAA,
    NO_A,
    NXDOMAIN,
    DNS_SERVER_ERROR,
    DNS_TIMEOUT,
    DNS_FAILURE,

    // Network / socket / timeout errors
    NO_NETWORK,
    NO_WIFI,
    NO_IPV6_NETWORK,
    NO_IPV4_NETWORK,
    NETWORK_UNREACHABLE,
    HOST_UNREACHABLE,
    CONNECT_REFUSED,
    CONNECT_RESET,
    CONNECT_TIMEOUT,
    READ_TIMEOUT,
    COMMAND_TIMEOUT,
    PACKET_LOSS_100,

    // Proxy / TLS / HTTP errors
    PROXY_PAC_ERROR,
    PROXY_CONNECT_FAILED,
    CERT_HOSTNAME_MISMATCH,
    TLS_HANDSHAKE_FAILED,
    TOO_MANY_REDIRECTS,

    // Input / execution / control errors
    PARSE_ERROR,
    UNKNOWN_COMMAND,
    INVALID_ARGS,
    PRESET_NOT_FOUND,
    EXECUTION_ERROR,
    CANCELLED;

    companion object {
        fun httpCode(code: Int): String = "HTTP_$code"
    }
}

/**
 * Structured per-command diagnostic telemetry consumed by [BulkCsvExporter].
 */
data class BulkCommandTelemetry(
    val tool: String,
    val hostname: String = "",
    val resolvedIp: String = "",
    val port: String = "",
    val protocol: BulkProtocol? = null,
    val networkType: String = "",
    val errorStates: List<String> = emptyList(),
    val returnedSummary: String = "",
    val toolParameters: String = "",
    val invokedCommand: String = "",
    val appliedGlobalParams: List<String> = emptyList(),
)

/**
 * Result of executing a single bulk command.
 */
sealed class BulkCommandResult {
    abstract val commandName: String
    abstract val command: String
    abstract val isProxyfied: Boolean
    abstract val isIpv6: Boolean
    abstract val originalCommand: String?
    open val isForcedIpv4: Boolean get() = false
    abstract val executedAtMs: Long
    abstract val durationMs: Long
    abstract val telemetry: BulkCommandTelemetry?

    fun withOriginalCommand(original: String?): BulkCommandResult =
        if (original == null) {
            this
        } else {
            when (this) {
                is BulkCommandSuccess -> copy(originalCommand = original)
                is BulkCommandError -> copy(originalCommand = original)
                is BulkCommandTimeout -> copy(originalCommand = original)
                is BulkCommandClosed -> copy(originalCommand = original)
                is BulkCommandWarning -> copy(originalCommand = original)
                is BulkCommandComment -> copy(originalCommand = original)
                is BulkCommandCancelled -> copy(originalCommand = original)
            }
        }

    fun withTelemetry(newTelemetry: BulkCommandTelemetry): BulkCommandResult = when (this) {
        is BulkCommandSuccess -> copy(telemetry = newTelemetry)
        is BulkCommandError -> copy(telemetry = newTelemetry)
        is BulkCommandTimeout -> copy(telemetry = newTelemetry)
        is BulkCommandClosed -> copy(telemetry = newTelemetry)
        is BulkCommandWarning -> copy(telemetry = newTelemetry)
        is BulkCommandComment -> copy(telemetry = newTelemetry)
        is BulkCommandCancelled -> copy(telemetry = newTelemetry)
    }

    fun withAppendedGlobalParams(extra: List<String>): BulkCommandResult {
        if (extra.isEmpty()) return this
        val current = telemetry ?: return this
        val merged = (current.appliedGlobalParams + extra).distinct()
        return withTelemetry(current.copy(appliedGlobalParams = merged))
    }
}

data class BulkCommandSuccess(
    override val commandName: String,
    override val command: String,
    val outputLines: List<String>,
    override val durationMs: Long,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

data class BulkCommandError(
    override val commandName: String,
    override val command: String,
    val errorMessage: String,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val durationMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

data class BulkCommandTimeout(
    override val commandName: String,
    override val command: String,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val durationMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

data class BulkCommandClosed(
    override val commandName: String,
    override val command: String,
    val outputLines: List<String>,
    override val durationMs: Long,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

/**
 * Result for commands that completed but surfaced a warning (e.g. expired/expiring/untrusted
 * certificate, partial ping packet loss, max hops unreached, HTTP >= 400, or DIG NODATA).
 */
data class BulkCommandWarning(
    override val commandName: String,
    override val command: String,
    val outputLines: List<String>,
    override val durationMs: Long,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

/**
 * Result for comment pseudo-commands that display annotations in bulk action reports.
 * Comments are informational only and not accounted for as actions in report summaries.
 */
data class BulkCommandComment(
    override val commandName: String,
    override val command: String,
    val comment: String,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val durationMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

/**
 * Result for commands aborted when the user taps Stop.
 */
data class BulkCommandCancelled(
    override val commandName: String,
    override val command: String,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val durationMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

/** Progress callback emitted during bulk execution. */
data class BulkProgress(
    val currentIndex: Int,
    val totalCommands: Int,
    val currentCommandName: String,
    val currentCommand: String,
)

/** Compose UI state exposed by [BulkActionsViewModel]. */
data class BulkUiState(
    val configLoaded: Boolean = false,
    val configFileName: String? = null,
    val configUri: String? = null,
    val commandCount: Int = 0,
    val configTimeoutMs: Long? = null,
    val csvOutputEnabled: Boolean = false,
    val isExecuting: Boolean = false,
    val currentCommand: String? = null,
    val progress: Float = 0f,
    val results: List<BulkCommandResult> = emptyList(),
    val comparisonTables: List<BulkComparisonTable> = emptyList(),
    val isFileWriting: Boolean = false,
    val outputFileWritten: Boolean? = null,
    val autoSaved: Boolean = false,
    val autoSavedPath: String? = null,
    val validatedOutputFile: String? = null,
    val validationMessage: BulkActionsViewModel.ValidationMessage? = null,
    val outputFilePath: String? = null,
    val loadMdmChecked: Boolean = false,
    val hasMdmBulkActions: Boolean = false,
    val isMdmAutoRun: Boolean = false,
    val keepScreenOn: Boolean = false,
)
