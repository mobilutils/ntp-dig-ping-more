package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File

// ────────────────────────────────────────────────────────────────────
// Screen
// ────────────────────────────────────────────────────────────────────

@Composable
fun BulkActionsScreen(
    configUri: String? = null,
    autoRun: Boolean = false,
) {
    val context = LocalContext.current
    val viewModel: BulkActionsViewModel = viewModel(factory = BulkActionsViewModel.factory(context))
    val uiState by viewModel.uiState.collectAsState()
    val currentUiState by rememberUpdatedState(uiState)
    val csvOutputEnabled by viewModel.csvOutputEnabled.collectAsState()
    val view = LocalView.current

    val shouldKeepScreenOn = uiState.isExecuting && uiState.keepScreenOn
    DisposableEffect(view, shouldKeepScreenOn) {
        val previousKeepScreenOn = view.keepScreenOn
        if (shouldKeepScreenOn) {
            view.keepScreenOn = true
        }
        onDispose {
            view.keepScreenOn = previousKeepScreenOn
        }
    }

    // Auto-load + auto-run config if URI provided via intent (ADB automation)
    LaunchedEffect(configUri, autoRun) {
        configUri?.let { uriStr ->
            try {
                val uri = android.net.Uri.parse(uriStr)
                val fileName = uri.lastPathSegment ?: "config.json"
                // Use the ViewModel's onLoadAndRun which reads + executes in one coroutine
                if (autoRun) {
                    viewModel.onLoadAndRun(uri, fileName)
                } else {
                    // Just load the config without auto-running
                    var json: String? = null
                    var readError: String? = null
                    withContext(Dispatchers.IO) {
                        try {
                            json = context.contentResolver.openInputStream(uri)?.readBytes()?.decodeToString()
                        } catch (e: java.io.IOException) {
                            readError = e.message ?: "Permission denied or file not found"
                            json = ""
                        }
                    }
                    if (json.isNullOrBlank()) {
                        viewModel._uiState.value = viewModel._uiState.value.copy(
                            configLoaded = false,
                            configFileName = null,
                            commandCount = 0,
                            validationMessage = BulkActionsViewModel.ValidationMessage.Error(
                                readError ?: "Failed to read config file: $fileName"
                            ),
                        )
                        return@let
                    }

                    val config = try {
                        BulkConfigParser.parse(json)
                    } catch (e: IllegalArgumentException) {
                        viewModel._uiState.value = viewModel._uiState.value.copy(
                            configLoaded = false,
                            configFileName = null,
                            commandCount = 0,
                            validationMessage = BulkActionsViewModel.ValidationMessage.Error("Failed to parse config: ${e.message}"),
                        )
                        return@let
                    }

                    val csvFromStore = viewModel.csvOutputEnabled.first()
                    val outputFilePath = config.outputFile
                    val (validatedOutputFile, validationMsg) = config.outputFile?.let { rawPath ->
                        val validation = BulkConfigParser.validateOutputFile(rawPath)
                        val msg = when (validation) {
                            is BulkConfigParser.OutputFileValidationResult.Valid ->
                                BulkActionsViewModel.ValidationMessage.Success("output-file: ${validation.path} is writable")
                            is BulkConfigParser.OutputFileValidationResult.Invalid ->
                                BulkActionsViewModel.ValidationMessage.Info(
                                    "'$rawPath' is not writable. Use: ${validation.suggestedPath}"
                                )
                        }
                        val resolvedPath = when (validation) {
                            is BulkConfigParser.OutputFileValidationResult.Valid -> validation.path
                            is BulkConfigParser.OutputFileValidationResult.Invalid -> validation.suggestedPath
                        }
                        resolvedPath to msg
                    } ?: (null to null)

                    viewModel._uiState.value = viewModel._uiState.value.copy(
                        configLoaded = true,
                        configFileName = fileName,
                        configUri = uri.toString(),
                        commandCount = config.commands.size,
                        configTimeoutMs = config.timeoutMs,
                        csvOutputEnabled = config.outputAsCsv || csvFromStore,
                        validatedOutputFile = validatedOutputFile,
                        outputFilePath = outputFilePath,
                        validationMessage = validationMsg,
                        results = emptyList(),
                        progress = 0f,
                        outputFileWritten = null,
                    )
                }
            } catch (_: Exception) {
                // Invalid URI — ignore, user can manually load
            }
        }
    }

    // File picker launcher
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            val fileName = it.lastPathSegment ?: "config.json"
            viewModel.onFileSelected(it, fileName)
        }
    }

    // SAF launcher for output file
    val outputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.writeFileViaSAF(uri, currentUiState.results)
        }
    }

    // Wire up launcher to ViewModel
    LaunchedEffect(outputLauncher) {
        viewModel.setOutputLauncher(outputLauncher)
    }

    // Validation message display
    val validationMsg = uiState.validationMessage
    LaunchedEffect(validationMsg) {
        // Auto-dismiss info messages after 3 seconds
        if (validationMsg is BulkActionsViewModel.ValidationMessage.Info) {
            kotlinx.coroutines.delay(3000)
            viewModel.clearValidationMessage()
        }
    }

    var resultsExpanded by remember { mutableStateOf(false) }
    var showMdmHelpDialog by remember { mutableStateOf(false) }

    // Reset expanded state if results become empty
    LaunchedEffect(uiState.results.isEmpty()) {
        if (uiState.results.isEmpty()) {
            resultsExpanded = false
        }
    }

    BackHandler(enabled = resultsExpanded) {
        resultsExpanded = false
    }

    // Helper to format validation message
    fun formatValidationMessage(msg: BulkActionsViewModel.ValidationMessage): String {
        return when (msg) {
            is BulkActionsViewModel.ValidationMessage.Info -> msg.text
            is BulkActionsViewModel.ValidationMessage.Success -> "✓ $msg.text"
            is BulkActionsViewModel.ValidationMessage.Error -> "✗ $msg.text"
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ── Title ──
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Terminal,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = "Bulk Actions",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
            }

            // ── Load Config Button ──
            Button(
                onClick = { filePickerLauncher.launch("application/json") },
                enabled = !uiState.isExecuting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                ),
            ) {
                Icon(
                    imageVector = Icons.Filled.FileOpen,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.bulk_btn_load_config), fontWeight = FontWeight.Medium)
            }

            // ── Load MDM Bulk Actions Checkbox with Help mark (i) ──
            val isMdmCheckboxEnabled = !uiState.isExecuting && uiState.hasMdmBulkActions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = isMdmCheckboxEnabled) {
                            viewModel.setLoadMdmChecked(!uiState.loadMdmChecked)
                        },
                ) {
                    Checkbox(
                        checked = uiState.loadMdmChecked,
                        onCheckedChange = { checked ->
                            viewModel.setLoadMdmChecked(checked)
                        },
                        enabled = isMdmCheckboxEnabled,
                        colors = CheckboxDefaults.colors(
                            checkedColor = MaterialTheme.colorScheme.primary,
                        ),
                    )
                    Text(
                        text = stringResource(R.string.bulk_label_load_mdm),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isMdmCheckboxEnabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        },
                    )
                }
                IconButton(
                    onClick = { showMdmHelpDialog = true },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = stringResource(R.string.bulk_help_load_mdm),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // ── CSV Output Checkbox ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = csvOutputEnabled,
                    onCheckedChange = { viewModel.toggleCsvOutput() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.primary,
                    ),
                )
                Text(
                    text = "CSV output",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            // ── Config Loaded Summary ──
            AnimatedVisibility(
                visible = uiState.configLoaded,
                enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 2 },
                exit = fadeOut(tween(200)),
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = if (uiState.configFileName != null) "Config loaded (${uiState.configFileName})" else "Config loaded",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${uiState.commandCount} command(s)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.height(4.dp))
                        val (outputIcon, outputFileMessage, outputFileColor) = when (uiState.validationMessage) {
                            is BulkActionsViewModel.ValidationMessage.Success ->
                                Triple(Icons.Filled.CheckCircle, "output-file: ${uiState.validatedOutputFile}", MaterialTheme.colorScheme.secondary)
                            else ->
                                Triple(Icons.Filled.Warning, "output-file: invalid (select one after run)", MaterialTheme.colorScheme.tertiary)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = outputIcon,
                                contentDescription = null,
                                tint = outputFileColor,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = outputFileMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        uiState.configTimeoutMs?.let { timeoutMs ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "timeout: ${timeoutMs / 1000}s",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }

            // ── Run / Stop Button ──
            Button(
                onClick = {
                    if (uiState.isExecuting) {
                        viewModel.onStopClicked()
                    } else {
                        viewModel.onRunClicked()
                    }
                },
                enabled = uiState.configLoaded || uiState.isExecuting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = if (uiState.isExecuting)
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                else
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
            ) {
                if (uiState.isExecuting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onError,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Filled.Stop,
                        contentDescription = stringResource(R.string.common_cd_stop),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.bulk_btn_stop), fontWeight = FontWeight.Medium)
                } else {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = stringResource(R.string.bulk_cd_run),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.bulk_btn_run), fontWeight = FontWeight.Medium)
                }
            }

            // ── Progress Bar ──
            AnimatedVisibility(
                visible = uiState.isExecuting,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(200)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LinearProgressIndicator(
                        progress = { uiState.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primaryContainer,
                    )
                    uiState.currentCommand?.let { cmd ->
                        Text(
                            text = cmd,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }

            // ── Inline Results (Visible when not expanded) ──
            AnimatedVisibility(
                visible = uiState.results.isNotEmpty() && !resultsExpanded,
                enter = fadeIn(tween(300)),
                exit = fadeOut(tween(200)),
            ) {
                ResultsContent(
                    uiState = uiState,
                    resultsExpanded = false,
                    onToggleExpand = { resultsExpanded = true },
                    onClear = viewModel::onClearResults,
                    onWriteToFile = {
                        val filename = "bulk-output-${System.currentTimeMillis()}.txt"
                        outputLauncher.launch(filename)
                    },
                )
            }

            // ── Config parse error (always visible when config failed to load) ──
            AnimatedVisibility(
                visible = !uiState.configLoaded && uiState.validationMessage is BulkActionsViewModel.ValidationMessage.Error,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(200)),
            ) {
                val errorMsg = (uiState.validationMessage as? BulkActionsViewModel.ValidationMessage.Error)?.text ?: ""
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Error,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "Config error",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }

            // ── Config info (e.g. output-file fallback suggestion) ──
            AnimatedVisibility(
                visible = uiState.validationMessage is BulkActionsViewModel.ValidationMessage.Info,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(200)),
            ) {
                val infoMsg = (uiState.validationMessage as? BulkActionsViewModel.ValidationMessage.Info)?.text ?: ""
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = infoMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }

            // ── Error banner ──
            AnimatedVisibility(
                visible = uiState.outputFileWritten == false,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(200)),
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Error,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Failed to write output file. Check permissions or try saving to a different location.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }

        // ── Floating Overlay for Expanded Results (Above all other elements, 90% screen height) ──
        AnimatedVisibility(
            visible = uiState.results.isNotEmpty() && resultsExpanded,
            enter = fadeIn(tween(250)) + slideInVertically(tween(300)) { it / 4 },
            exit = fadeOut(tween(200)) + slideOutVertically(tween(250)) { it / 4 },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.54f))
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.9f),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                ) {
                    ResultsContent(
                        uiState = uiState,
                        resultsExpanded = true,
                        onToggleExpand = { resultsExpanded = false },
                        onClear = {
                            viewModel.onClearResults()
                            resultsExpanded = false
                        },
                        onWriteToFile = {
                            val filename = "bulk-output-${System.currentTimeMillis()}.txt"
                            outputLauncher.launch(filename)
                        },
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }

    // ── MDM Help Dialog ──
    if (showMdmHelpDialog) {
        AlertDialog(
            onDismissRequest = { showMdmHelpDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.bulk_label_load_mdm),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.bulk_help_load_mdm),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { showMdmHelpDialog = false }) {
                    Text(stringResource(R.string.common_btn_close))
                }
            },
        )
    }
}

// ────────────────────────────────────────────────────────────────────
// Results Content
// ────────────────────────────────────────────────────────────────────

@Composable
private fun ResultsContent(
    uiState: BulkUiState,
    resultsExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onClear: () -> Unit,
    onWriteToFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val actionCount = uiState.results.count { it !is BulkCommandComment }
            Text(
                text = "Results (${uiState.results.count { it is BulkCommandSuccess }}/ $actionCount)",
                style = if (resultsExpanded) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onClear,
                    enabled = !uiState.isFileWriting,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.bulk_btn_clear))
                }
                Spacer(Modifier.width(4.dp))
                TextButton(
                    onClick = onToggleExpand,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                ) {
                    Icon(
                        imageVector = if (resultsExpanded) Icons.Filled.CloseFullscreen else Icons.Filled.OpenInFull,
                        contentDescription = if (resultsExpanded) stringResource(R.string.bulk_cd_collapse_results) else stringResource(R.string.bulk_cd_expand_results),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (resultsExpanded) stringResource(R.string.bulk_btn_collapse) else stringResource(R.string.bulk_btn_expand))
                }
            }
        }

        // Comparison tables (when >= 2 commands share a tool)
        if (uiState.comparisonTables.isNotEmpty()) {
            BulkComparisonSection(tables = uiState.comparisonTables)
        }

        // Output terminal card
        Card(
            modifier = if (resultsExpanded) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Box(
                modifier = (if (resultsExpanded) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(200.dp))
                    .background(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                        shape = RoundedCornerShape(12.dp),
                    ),
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    itemsIndexed(uiState.results) { _, result ->
                        ResultItem(result, configTimeoutMs = uiState.configTimeoutMs)
                    }
                }
            }
        }

        // Write to file button
        AnimatedVisibility(
            visible = uiState.results.any { it is BulkCommandSuccess },
            enter = fadeIn(tween(200)),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onWriteToFile,
                    enabled = !uiState.isFileWriting,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                    ),
                ) {
                    if (uiState.isFileWriting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onTertiary,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.bulk_btn_writing))
                    } else {
                        Icon(
                            imageVector = Icons.Filled.UploadFile,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.bulk_btn_write_to_file), fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // ── Green success card for auto-save ──
        AnimatedVisibility(
            visible = uiState.autoSaved && uiState.autoSavedPath != null,
            enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 2 },
            exit = fadeOut(tween(200)),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "File saved to: ${uiState.autoSavedPath}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
internal fun BulkComparisonSection(
    tables: List<BulkComparisonTable>,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(tables) { mutableStateOf(true) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("bulk_comparison_section"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.bulk_comparison_title, tables.size),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = stringResource(
                        if (expanded) R.string.bulk_comparison_toggle_collapse else R.string.bulk_comparison_toggle_expand
                    ),
                )
            }

            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    tables.forEach { table ->
                        BulkComparisonTableCard(table = table)
                    }
                }
            }
        }
    }
}

@Composable
private fun BulkComparisonTableCard(table: BulkComparisonTable) {
    val colWidths = remember(table) {
        table.columns.mapIndexed { colIdx, col ->
            val maxChars = maxOf(
                col.header.length,
                table.rows.maxOfOrNull { it.cells.getOrElse(colIdx) { "-" }.length } ?: 0,
            ).coerceIn(6, 26)
            (maxChars * 8 + 16).dp
        }
    }

    Card(
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = table.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .background(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(4.dp),
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    table.columns.forEachIndexed { idx, col ->
                        Text(
                            text = col.header,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            textAlign = if (col.alignEnd) TextAlign.End else TextAlign.Start,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .widthIn(min = colWidths[idx], max = colWidths[idx])
                                .padding(horizontal = 6.dp),
                        )
                    }
                }
                table.rows.forEach { row ->
                    val statusColor = when (row.status) {
                        BulkComparisonStatus.SUCCESS -> MaterialTheme.colorScheme.secondary
                        BulkComparisonStatus.WARNING -> MaterialTheme.colorScheme.tertiary
                        BulkComparisonStatus.CLOSED -> MaterialTheme.colorScheme.error
                        BulkComparisonStatus.ERROR -> MaterialTheme.colorScheme.error
                        BulkComparisonStatus.TIMEOUT -> MaterialTheme.colorScheme.tertiary
                    }
                    Row(
                        modifier = Modifier.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        table.columns.forEachIndexed { idx, col ->
                            val value = row.cells.getOrElse(idx) { "-" }
                            Text(
                                text = value,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = if (col.alignEnd || idx == 1) FontFamily.Monospace else FontFamily.Default,
                                    fontSize = 11.sp,
                                    fontWeight = if (idx == 2) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (idx == 2) statusColor else MaterialTheme.colorScheme.onSurface,
                                ),
                                textAlign = if (col.alignEnd) TextAlign.End else TextAlign.Start,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .widthIn(min = colWidths[idx], max = colWidths[idx])
                                    .padding(horizontal = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ────────────────────────────────────────────────────────────────────
// Result item
// ────────────────────────────────────────────────────────────────────

@Composable
private fun ResultItem(result: BulkCommandResult, configTimeoutMs: Long? = null) {
    val (icon, statusText, statusColor) = when (result) {
        is BulkCommandSuccess ->
            Triple(Icons.Filled.CheckCircle, stringResource(R.string.bulk_status_success), MaterialTheme.colorScheme.secondary)
        is BulkCommandError ->
            Triple(Icons.Filled.Error, stringResource(R.string.bulk_status_error), MaterialTheme.colorScheme.error)
        is BulkCommandTimeout ->
            Triple(Icons.Filled.Close, stringResource(R.string.bulk_status_timeout), MaterialTheme.colorScheme.tertiary)
        is BulkCommandClosed ->
            Triple(Icons.Filled.Warning, stringResource(R.string.bulk_status_closed), MaterialTheme.colorScheme.error)
        is BulkCommandWarning ->
            Triple(Icons.Filled.Warning, stringResource(R.string.bulk_status_warning), MaterialTheme.colorScheme.tertiary)
        is BulkCommandComment ->
            Triple(Icons.AutoMirrored.Filled.Comment, stringResource(R.string.bulk_status_comment), MaterialTheme.colorScheme.onSurfaceVariant)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
        ),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            // Header row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = statusText,
                    tint = statusColor,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = result.commandName,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = statusColor,
                )
                val headerCommandText = if (result is BulkCommandComment) {
                    if (result.comment.isNotBlank()) "// ${result.comment}" else "//"
                } else {
                    val primaryCmd = result.originalCommand ?: result.command
                    stringResource(
                        R.string.bulk_result_command_format,
                        SensitiveHeaderHelper.maskCurlCommand(primaryCmd),
                    )
                }
                Text(
                    text = headerCommandText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (result.isIpv6 || result.isForcedIpv4 || result.isProxyfied) {
                    Spacer(Modifier.weight(1f))
                }
                when {
                    result.isIpv6 -> {
                        Ipv6Badge(
                            contentDescriptionText = stringResource(R.string.cd_ipv6_used),
                        )
                    }
                    result.isForcedIpv4 -> {
                        Ipv4Badge(
                            contentDescriptionText = stringResource(R.string.cd_ipv4_used),
                        )
                    }
                }
                if (result.isProxyfied) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_proxy),
                        contentDescription = stringResource(R.string.cd_proxy_used),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            if (result !is BulkCommandComment && result.originalCommand != null) {
                Text(
                    text = stringResource(
                        R.string.bulk_result_expanded_format,
                        SensitiveHeaderHelper.maskCurlCommand(result.command),
                    ),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
            }

            // Output lines
            if (result is BulkCommandSuccess) {
                result.outputLines.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
            } else if (result is BulkCommandError) {
                Text(
                    text = result.errorMessage,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                )
            } else if (result is BulkCommandTimeout) {
            } else if (result is BulkCommandComment) {
            } else if (result is BulkCommandClosed) {
                result.outputLines.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
                val timeoutSec = configTimeoutMs?.let { "${it / 1000}s" } ?: stringResource(R.string.bulk_result_default_timeout)
                Text(
                    text = stringResource(R.string.bulk_cmd_timed_out, timeoutSec),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
            }
        }
    }
}

// ────────────────────────────────────────────────────────────────────
// Preview
// ────────────────────────────────────────────────────────────────────

@Preview(showBackground = true)
@Composable
private fun BulkActionsScreenPreview() {
    // This is a visual preview only — the ViewModel won't function in preview
}
