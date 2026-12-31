package io.github.mobilutils.ntp_dig_ping_more

import android.net.Uri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal sealed class BulkConfigReadResult {
    data class Loaded(val config: BulkConfig) : BulkConfigReadResult()
    data class Error(val message: BulkActionsViewModel.ValidationMessage.Error) : BulkConfigReadResult()
}

internal data class BulkConfigValidationOutcome(
    val message: BulkActionsViewModel.ValidationMessage,
    val validatedOutputFile: String? = null,
    val intermediateMessage: BulkActionsViewModel.ValidationMessage? = null,
)

/**
 * Shared helpers for reading, parsing, and validating Bulk Actions configurations without
 * duplicating error-mapping code across [BulkActionsViewModel] entry points.
 */
internal object BulkConfigLoader {

    suspend fun readAndParseFromUri(
        uri: Uri,
        fileName: String,
        emptyMessage: String,
        fileStorage: BulkFileStorage,
        ioDispatcher: CoroutineDispatcher,
    ): BulkConfigReadResult {
        var json: String? = null
        var readError: String? = null
        withContext(ioDispatcher) {
            try {
                json = fileStorage.readTextFromUri(uri)
            } catch (e: IOException) {
                readError = e.message ?: "Permission denied or file not found"
                json = ""
            }
        }
        if (json.isNullOrBlank()) {
            return BulkConfigReadResult.Error(
                BulkActionsViewModel.ValidationMessage.Error(
                    readError?.let { UiText.Plain(it) }
                        ?: UiText.Res(R.string.bulk_validation_parse_error, listOf("$emptyMessage: $fileName"))
                )
            )
        }
        return try {
            BulkConfigReadResult.Loaded(BulkConfigParser.parse(json, fileStorage.filesDir))
        } catch (e: IllegalArgumentException) {
            BulkConfigReadResult.Error(
                BulkActionsViewModel.ValidationMessage.Error(
                    UiText.Res(R.string.bulk_validation_parse_error, listOf(e.message.orEmpty()))
                )
            )
        }
    }

    fun evaluateOutputFile(
        config: BulkConfig,
        filesDir: File?,
    ): Pair<String?, BulkActionsViewModel.ValidationMessage?> =
        config.outputFile?.let { rawPath ->
            val validation = BulkConfigParser.validateOutputFile(rawPath, filesDir)
            val msg = when (validation) {
                is BulkConfigParser.OutputFileValidationResult.Valid ->
                    BulkActionsViewModel.ValidationMessage.Success(
                        UiText.Res(R.string.bulk_validation_output_writable, listOf(validation.path))
                    )
                is BulkConfigParser.OutputFileValidationResult.Invalid ->
                    BulkActionsViewModel.ValidationMessage.Info(
                        UiText.Res(
                            R.string.bulk_validation_output_not_writable,
                            listOf(rawPath, validation.suggestedPath),
                        )
                    )
            }
            val resolvedPath = when (validation) {
                is BulkConfigParser.OutputFileValidationResult.Valid -> validation.path
                is BulkConfigParser.OutputFileValidationResult.Invalid -> validation.suggestedPath
            }
            resolvedPath to msg
        } ?: (null to null)

    fun validateJson(json: String, filesDir: File?): BulkConfigValidationOutcome {
        if (json.isBlank()) {
            return BulkConfigValidationOutcome(
                message = BulkActionsViewModel.ValidationMessage.Info(
                    UiText.Res(R.string.bulk_validation_config_empty)
                )
            )
        }

        val parseResult = runCatching { BulkConfigParser.parse(json, filesDir) }
        if (!parseResult.isSuccess) {
            return BulkConfigValidationOutcome(
                message = BulkActionsViewModel.ValidationMessage.Error(
                    UiText.Res(
                        R.string.bulk_validation_parse_error,
                        listOf(parseResult.exceptionOrNull()?.message.orEmpty()),
                    )
                )
            )
        }

        val config = parseResult.getOrNull()!!
        var intermediateMsg: BulkActionsViewModel.ValidationMessage? = null
        val validatedOutputFile = config.outputFile?.let { rawPath ->
            val validation = BulkConfigParser.validateOutputFile(rawPath, filesDir)
            when (validation) {
                is BulkConfigParser.OutputFileValidationResult.Valid -> {
                    intermediateMsg = BulkActionsViewModel.ValidationMessage.Success(
                        UiText.Res(R.string.bulk_validation_output_writable, listOf(rawPath))
                    )
                    rawPath
                }
                is BulkConfigParser.OutputFileValidationResult.Invalid -> {
                    intermediateMsg = BulkActionsViewModel.ValidationMessage.Info(
                        UiText.Res(
                            R.string.bulk_validation_output_not_writable,
                            listOf(rawPath, validation.suggestedPath),
                        )
                    )
                    validation.suggestedPath
                }
            }
        }

        val finalMsg = when {
            validatedOutputFile != null ->
                BulkActionsViewModel.ValidationMessage.Success(
                    UiText.Res(R.string.bulk_validation_output_validated, listOf(validatedOutputFile))
                )
            config.outputFile == null ->
                BulkActionsViewModel.ValidationMessage.Success(
                    UiText.Res(R.string.bulk_validation_commands_validated, listOf(config.commands.size))
                )
            else ->
                BulkActionsViewModel.ValidationMessage.Success(
                    UiText.Res(R.string.bulk_validation_output_validated_success)
                )
        }

        return BulkConfigValidationOutcome(
            message = finalMsg,
            validatedOutputFile = validatedOutputFile,
            intermediateMessage = intermediateMsg,
        )
    }
}
