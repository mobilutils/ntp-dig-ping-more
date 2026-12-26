package io.github.mobilutils.ntp_dig_ping_more

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.launch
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
fun BulkActionsScreen() {
    val context = LocalContext.current
    val viewModel: BulkActionsViewModel = viewModel(factory = BulkActionsViewModel.factory(context))
    val uiState by viewModel.uiState.collectAsState()
    val currentUiState by rememberUpdatedState(uiState)
    val coroutineScope = rememberCoroutineScope()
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

    // Consume one-shot Bulk Actions launch requests delivered via MainActivity intent (cold or warm).
    val pendingIntentLaunch by PendingBulkIntentLaunchStore.pendingLaunch.collectAsState()
    LaunchedEffect(pendingIntentLaunch?.requestId) {
        val launch = pendingIntentLaunch ?: return@LaunchedEffect
        val consumed = PendingBulkIntentLaunchStore.consumeLaunch(launch.requestId) ?: return@LaunchedEffect
        viewModel.handleIntentLaunch(consumed)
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

    // Dual-MIME SAF launchers for CSV and TXT output
    val csvOutputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(BulkActionsViewModel.MIME_CSV)
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.writeFileViaSAF(uri, currentUiState.results)
        }
    }
    val txtOutputLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(BulkActionsViewModel.MIME_TXT)
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.writeFileViaSAF(uri, currentUiState.results)
        }
    }

    val shareChooserTitle = stringResource(R.string.bulk_share_chooser_title)
    val shareFailedMessage = stringResource(R.string.bulk_share_failed)
    val copiedCsvMessage = stringResource(R.string.bulk_copied_csv)
    val copiedTxtMessage = stringResource(R.string.bulk_copied_txt)

    val launchWriteToFile: () -> Unit = {
        val isCsv = currentUiState.csvOutputEnabled
        val filename = BulkActionsViewModel.generateExportFileName(isCsv)
        if (isCsv) {
            csvOutputLauncher.launch(filename)
        } else {
            txtOutputLauncher.launch(filename)
        }
    }

    val launchShareReport: () -> Unit = {
        coroutineScope.launch {
            runCatching {
                val intent = viewModel.createShareIntent(shareChooserTitle)
                context.startActivity(intent)
            }.onFailure {
                Toast.makeText(context, shareFailedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val copyReportToClipboard: () -> Unit = {
        val isCsv = currentUiState.csvOutputEnabled
        val content = viewModel.buildCurrentExportContent()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Bulk Actions Report", content))
        Toast.makeText(
            context,
            if (isCsv) copiedCsvMessage else copiedTxtMessage,
            Toast.LENGTH_SHORT,
        ).show()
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
                    text = stringResource(R.string.bulk_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
            }

            // ── MDM Diagnostics Attribution Indicator ──
            val isMdmExecuting = uiState.isExecuting && (uiState.isMdmAutoRun || uiState.loadMdmChecked)
            val isMdmAutoRunCompleted = !uiState.isExecuting && uiState.isMdmAutoRun && uiState.results.isNotEmpty()
            AnimatedVisibility(
                visible = isMdmExecuting || isMdmAutoRunCompleted,
                enter = fadeIn(tween(200)) + slideInVertically(tween(200)) { -it / 3 },
                exit = fadeOut(tween(150)),
            ) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bulk_mdm_attribution_banner"),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (isMdmExecuting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.AdminPanelSettings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(
                                if (isMdmExecuting) {
                                    R.string.bulk_mdm_running_indicator
                                } else {
                                    R.string.bulk_mdm_completed_indicator
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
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

            // ── CSV Output Checkbox (toggleable before and after a run) ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp)
                    .clickable(enabled = !uiState.isExecuting) {
                        viewModel.toggleCsvOutput()
                    },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = uiState.csvOutputEnabled,
                    onCheckedChange = { viewModel.setCsvOutputEnabled(it) },
                    enabled = !uiState.isExecuting,
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.primary,
                    ),
                )
                Text(
                    text = stringResource(R.string.bulk_label_csv_output),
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
                            text = if (uiState.configFileName != null) {
                                stringResource(R.string.bulk_config_loaded_with_name, uiState.configFileName!!)
                            } else {
                                stringResource(R.string.bulk_config_loaded_title)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.bulk_config_commands_count, uiState.commandCount),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.height(4.dp))
                        val (outputIcon, outputFileMessage, outputFileColor) = when (uiState.validationMessage) {
                            is BulkActionsViewModel.ValidationMessage.Success ->
                                Triple(
                                    Icons.Filled.CheckCircle,
                                    stringResource(R.string.bulk_config_output_file_valid, uiState.validatedOutputFile.orEmpty()),
                                    MaterialTheme.colorScheme.secondary,
                                )
                            else ->
                                Triple(
                                    Icons.Filled.Warning,
                                    stringResource(R.string.bulk_config_output_file_invalid),
                                    MaterialTheme.colorScheme.tertiary,
                                )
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
                                text = stringResource(R.string.bulk_config_timeout, (timeoutMs / 1000).toInt()),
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
                    onToggleCsvOutput = viewModel::setCsvOutputEnabled,
                    onWriteToFile = launchWriteToFile,
                    onShare = launchShareReport,
                    onCopy = copyReportToClipboard,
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
                                text = stringResource(R.string.bulk_config_error_title),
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
                            text = stringResource(R.string.bulk_error_write_failed),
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
                        onToggleCsvOutput = viewModel::setCsvOutputEnabled,
                        onWriteToFile = launchWriteToFile,
                        onShare = launchShareReport,
                        onCopy = copyReportToClipboard,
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
    onToggleCsvOutput: (Boolean) -> Unit,
    onWriteToFile: () -> Unit,
    onShare: () -> Unit,
    onCopy: () -> Unit,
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
                text = stringResource(
                    R.string.bulk_results_header,
                    uiState.results.count { it is BulkCommandSuccess },
                    actionCount,
                ),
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

        // Post-run export controls (visible on any completed/failed/cancelled run)
        AnimatedVisibility(
            visible = uiState.results.isNotEmpty() && !uiState.isExecuting,
            enter = fadeIn(tween(200)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (resultsExpanded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !uiState.isFileWriting) {
                                onToggleCsvOutput(!uiState.csvOutputEnabled)
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(
                            checked = uiState.csvOutputEnabled,
                            onCheckedChange = onToggleCsvOutput,
                            enabled = !uiState.isFileWriting,
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                        Text(
                            text = stringResource(R.string.bulk_label_csv_output),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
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
                            Text(stringResource(R.string.bulk_btn_writing), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } else {
                            Icon(
                                imageVector = Icons.Filled.UploadFile,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(
                                    if (uiState.csvOutputEnabled) R.string.bulk_btn_write_csv else R.string.bulk_btn_write_txt
                                ),
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onShare,
                        enabled = !uiState.isFileWriting,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = stringResource(R.string.bulk_btn_share),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.bulk_btn_share), maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onCopy,
                        enabled = !uiState.isFileWriting,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = stringResource(R.string.bulk_btn_copy),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.bulk_btn_copy), maxLines = 1)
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
                        text = stringResource(R.string.bulk_file_saved, uiState.autoSavedPath.orEmpty()),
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
                        BulkComparisonStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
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
        is BulkCommandCancelled ->
            Triple(Icons.Filled.Close, stringResource(R.string.bulk_status_cancelled), MaterialTheme.colorScheme.onSurfaceVariant)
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
                    ProxyBadge(size = 16.dp)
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
            when (result) {
                is BulkCommandSuccess, is BulkCommandWarning, is BulkCommandClosed -> {
                    val lines = when (result) {
                        is BulkCommandSuccess -> result.outputLines
                        is BulkCommandWarning -> result.outputLines
                        is BulkCommandClosed -> result.outputLines
                        else -> emptyList()
                    }
                    lines.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
                is BulkCommandError -> {
                    Text(
                        text = result.errorMessage,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    )
                }
                is BulkCommandTimeout -> {
                    val effectiveTimeoutMs = BulkConfigParser.extractCommandTimeout(result.command) ?: configTimeoutMs
                    val timeoutSec = effectiveTimeoutMs?.let { "${it / 1000}s" }
                        ?: stringResource(R.string.bulk_result_default_timeout)
                    Text(
                        text = stringResource(R.string.bulk_cmd_timed_out, timeoutSec),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
                is BulkCommandCancelled -> {
                    Text(
                        text = stringResource(R.string.bulk_cmd_cancelled),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
                is BulkCommandComment -> Unit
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
