package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.presets.BulkPresetExpander
import io.github.mobilutils.ntp_dig_ping_more.presets.BulkPresetExpansionResult
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetCatalog
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal data class BulkBatchExecutionOutcome(
    val results: List<BulkCommandResult>,
    val comparisonTables: List<BulkComparisonTable>,
    val autoSavedPath: String?,
)

/**
 * Runs a full [BulkConfig] batch against [repository], expanding `--preset` references,
 * collecting results, auto-saving output when configured, and cleaning up batch resolvers.
 */
internal suspend fun executeBulkBatch(
    config: BulkConfig,
    csvOutputEnabled: Boolean,
    validatedOutputFile: String?,
    repository: BulkActionsRepository,
    fileStorage: BulkFileStorage,
    presetRepository: PresetRepository?,
    isUserStopped: () -> Boolean,
    isSuperseded: () -> Boolean,
    onProgress: (currentCommand: String, progress: Float) -> Unit,
    onCleanupMarker: () -> Unit,
): BulkBatchExecutionOutcome {
    val commands = config.commands.toList()
    val total = commands.size
    val defaultTimeoutMs = config.timeoutMs ?: 30_000L
    val allResults = mutableListOf<BulkCommandResult>()

    try {
        presetRepository?.awaitReadyForMdmDefaults()
        if (isSuperseded()) {
            throw CancellationException("Bulk execution superseded")
        }
        val catalogSnapshot = presetRepository?.catalog?.value ?: PresetCatalog()

        repository.setupDnsServer(config.dnsServer)
        val pacSource = config.fileProxyPac ?: config.urlProxyPac
        repository.setupProxyResolver(pacSource, forceLogging = config.logProxy == true)
        AppLogger.i(LogCategory.BULK, "Bulk execution started ($total command(s))")

        commands.forEachIndexed { index, (name, rawCmd) ->
            if (isSuperseded()) {
                throw CancellationException("Bulk execution superseded")
            }
            val result = executeExpandedBulkStep(
                name = name,
                rawCmd = rawCmd,
                config = config,
                defaultTimeoutMs = defaultTimeoutMs,
                catalogSnapshot = catalogSnapshot,
                repository = repository,
                isUserStopped = isUserStopped,
                isSuperseded = isSuperseded,
                onCurrentCommand = { current -> onProgress(current, index.toFloat() / total) },
            )
            allResults.add(result)
        }

        if (isSuperseded()) {
            throw CancellationException("Bulk execution superseded")
        }

        var autoSavedPath: String? = null
        if (config.outputFile != null) {
            val outputPath = validatedOutputFile ?: config.outputFile
            val content = if (csvOutputEnabled) {
                BulkCsvExporter.export(allResults)
            } else {
                BulkReportFormatter.formatTextReport(allResults)
            }
            val saved = withContext(NonCancellable) {
                fileStorage.autoSaveOutput(outputPath, content)
            }
            if (saved) {
                autoSavedPath = outputPath
            }
        }

        val failures = allResults.count { it is BulkCommandError || it is BulkCommandTimeout }
        val cancelled = allResults.count { it is BulkCommandCancelled }
        if (failures > 0 || cancelled > 0) {
            AppLogger.w(
                LogCategory.BULK,
                "Bulk execution finished: ${total - failures - cancelled}/$total succeeded, $failures failed/timed out, $cancelled cancelled",
            )
        } else {
            AppLogger.i(LogCategory.BULK, "Bulk execution finished: $total/$total succeeded")
        }

        return BulkBatchExecutionOutcome(
            results = allResults,
            comparisonTables = BulkComparisonBuilder.buildTables(allResults),
            autoSavedPath = autoSavedPath,
        )
    } finally {
        repository.clearProxyResolver()
        repository.clearDnsServer()
        onCleanupMarker()
    }
}

/**
 * Expands any `--preset` references in [rawCmd], applies timeout/cancellation policy, and
 * executes the step via [repository].
 */
internal suspend fun executeExpandedBulkStep(
    name: String,
    rawCmd: String,
    config: BulkConfig,
    defaultTimeoutMs: Long,
    catalogSnapshot: PresetCatalog,
    repository: BulkActionsRepository,
    isUserStopped: () -> Boolean,
    isSuperseded: () -> Boolean,
    onCurrentCommand: (String) -> Unit,
): BulkCommandResult {
    val startedAt = System.currentTimeMillis()
    val networkType = repository.currentNetworkType()
    val expansion = BulkPresetExpander.expand(rawCmd, catalogSnapshot)
    if (expansion is BulkPresetExpansionResult.Error) {
        val maskedOriginal = SensitiveHeaderHelper.maskCurlCommand(expansion.originalCommand)
        onCurrentCommand("$name: $maskedOriginal")
        val errState = if (expansion.errorMessage.contains("not found", ignoreCase = true)) {
            BulkErrorState.PRESET_NOT_FOUND
        } else {
            BulkErrorState.INVALID_ARGS
        }
        return BulkCommandError(
            commandName = name,
            command = maskedOriginal,
            errorMessage = expansion.errorMessage,
            executedAtMs = startedAt,
            durationMs = 0L,
            telemetry = BulkCommandTelemetry(
                tool = BulkActionsRepository.detectCanonicalTool(maskedOriginal),
                networkType = networkType,
                errorStates = listOf(errState.name),
                returnedSummary = expansion.errorMessage,
                invokedCommand = maskedOriginal,
            ),
        )
    }

    val cmd = when (expansion) {
        is BulkPresetExpansionResult.Expanded -> expansion.expandedCommand
        is BulkPresetExpansionResult.Unchanged -> expansion.command
        is BulkPresetExpansionResult.Error -> rawCmd
    }
    val expandedPresetId = (expansion as? BulkPresetExpansionResult.Expanded)?.resolvedPreset?.id
    val originalCommandForReport = (expansion as? BulkPresetExpansionResult.Expanded)
        ?.originalCommand
        ?.let { SensitiveHeaderHelper.maskCurlCommand(it) }

    val displayCmd = SensitiveHeaderHelper.maskCurlCommand(cmd)
    val explicitCmdTimeoutMs = BulkConfigParser.extractCommandTimeout(cmd)
    val commandTimeoutMs = explicitCmdTimeoutMs ?: defaultTimeoutMs
    val outerTimeoutMs = BulkConfigParser.outerTimeoutWithGrace(cmd, commandTimeoutMs)
    val extraGlobalParams = buildList {
        if (config.logProxy == true) add("log-proxy")
        if (explicitCmdTimeoutMs != null || config.timeoutMs != null) {
            add("timeout=${(commandTimeoutMs / 1000L).coerceAtLeast(1L)}s")
        }
        if (expandedPresetId != null) add("preset=$expandedPresetId")
    }

    if (isUserStopped()) {
        return BulkActionsRepository.buildCancelledResult(
            name = name,
            displayCmd = displayCmd,
            executedAtMs = startedAt,
            durationMs = 0L,
            networkType = networkType,
            extraGlobalParams = extraGlobalParams,
        ).withOriginalCommand(originalCommandForReport)
    }

    onCurrentCommand("$name: $displayCmd")

    return try {
        val result = withTimeout(outerTimeoutMs) {
            repository.executeSingleCommand(name, cmd, commandTimeoutMs)
        }
        result.withAppendedGlobalParams(extraGlobalParams)
    } catch (_: TimeoutCancellationException) {
        BulkActionsRepository.buildTimeoutResult(
            name = name,
            displayCmd = displayCmd,
            executedAtMs = startedAt,
            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
            networkType = networkType,
            extraGlobalParams = extraGlobalParams,
        )
    } catch (e: CancellationException) {
        if (isUserStopped() && !isSuperseded()) {
            BulkActionsRepository.buildCancelledResult(
                name = name,
                displayCmd = displayCmd,
                executedAtMs = startedAt,
                durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                networkType = networkType,
                extraGlobalParams = extraGlobalParams,
            )
        } else {
            throw e
        }
    } catch (e: Exception) {
        val errMsg = e.message ?: BulkActionsRepository.ERROR_UNKNOWN
        BulkCommandError(
            commandName = name,
            command = displayCmd,
            errorMessage = errMsg,
            executedAtMs = startedAt,
            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
            telemetry = BulkCommandTelemetry(
                tool = BulkActionsRepository.detectCanonicalTool(displayCmd),
                networkType = networkType,
                errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                returnedSummary = errMsg,
                invokedCommand = displayCmd,
                appliedGlobalParams = extraGlobalParams,
            ),
        )
    }.withOriginalCommand(originalCommandForReport)
}
