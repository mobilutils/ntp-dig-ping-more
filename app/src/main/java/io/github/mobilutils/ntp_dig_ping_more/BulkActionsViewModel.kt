package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.logging.LogExporter
import io.github.mobilutils.ntp_dig_ping_more.presets.BulkPresetExpander
import io.github.mobilutils.ntp_dig_ping_more.presets.BulkPresetExpansionResult
import io.github.mobilutils.ntp_dig_ping_more.presets.CompiledBulkLaunch
import io.github.mobilutils.ntp_dig_ping_more.presets.ManagedPresetProvider
import io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetCatalog
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.collectKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Top-level DataStore instance for CSV output preference. */
private val Context.bulkActionsCsvDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "bulk_actions_csv")

// ────────────────────────────────────────────────────────────────────
// UI state
// ────────────────────────────────────────────────────────────────────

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

// ────────────────────────────────────────────────────────────────────
// ViewModel
// ────────────────────────────────────────────────────────────────────

class BulkActionsViewModel(
    private val context: Context,
    private val repository: BulkActionsRepository,
    private val managedConfigRepository: ManagedConfigRepository? = null,
    private val presetRepository: PresetRepository? = null,
    private val settingsRepository: SettingsRepository? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mdmAutoRunTracker: MdmBulkAutoRunTracker = MdmBulkAutoRunTracker(),
) : ViewModel() {

    private class ExecutionRunState(
        val runId: Long,
        val userStopped: AtomicBoolean = AtomicBoolean(false),
        val superseded: AtomicBoolean = AtomicBoolean(false),
    )

    internal val _uiState = MutableStateFlow(
        BulkUiState(
            hasMdmBulkActions = !managedConfigRepository?.configFlow?.value?.bulkActionsJson.isNullOrBlank(),
        )
    )
    val uiState: StateFlow<BulkUiState> = _uiState.asStateFlow()

    internal var loadedBulkConfig: BulkConfig? = null

    private val nextRunId = AtomicLong(0L)
    private val runningFileLock = Any()
    @Volatile
    private var currentRunState: ExecutionRunState? = null
    private var executionJob: Job? = null
    private var fileLoadJob: Job? = null

    /** Path to a marker file in the app's private directory. Exists while bulk actions are running. */
    private val runningFile: File by lazy {
        File(context.filesDir, ".running-tasks")
    }

    /** CSV output preference persisted in DataStore. */
    private val csvDataStore: DataStore<Preferences> by lazy {
        context.bulkActionsCsvDataStore
    }

    /** Persisted default CSV preference (distinct from per-config/post-run [BulkUiState.csvOutputEnabled]). */
    internal val persistedCsvDefault = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            runCatching {
                csvDataStore.data
                    .map { prefs -> prefs[CSV_OUTPUT_ENABLED_KEY] ?: false }
                    .distinctUntilChanged()
                    .collect { persisted ->
                        persistedCsvDefault.value = persisted
                        if (!_uiState.value.configLoaded) {
                            _uiState.value = _uiState.value.copy(csvOutputEnabled = persisted)
                        }
                    }
            }
        }

        // Synchronously consume any pre-posted compiled Preset/Environment launch (and suppress
        // startup MDM auto-run when an explicit Intent or Preset launch is pending) so initial UI
        // frame and coroutine scheduling are deterministic and race-free.
        if (PendingBulkIntentLaunchStore.pendingLaunch.value != null) {
            suppressActiveMdmAutoRunRevision()
        }
        PendingBulkLaunchStore.consume()?.let { initialLaunch ->
            loadCompiledLaunch(initialLaunch)
        }

        viewModelScope.launch {
            PendingBulkLaunchStore.pending.collect { pending ->
                if (pending != null) {
                    val consumed = PendingBulkLaunchStore.consume() ?: return@collect
                    loadCompiledLaunch(consumed)
                }
            }
        }

        settingsRepository?.let { repo ->
            viewModelScope.launch {
                repo.bulkActionsKeepScreenOnFlow.collect { keepScreenOn ->
                    _uiState.value = _uiState.value.copy(keepScreenOn = keepScreenOn)
                }
            }
        }

        // Observe MDM configuration changes and handle auto-run / live updates
        managedConfigRepository?.let { repo ->
            repo.collectKey(viewModelScope, { it.bulkActionsKeepScreenOn }) { mdmKeepScreenOn ->
                if (mdmKeepScreenOn != _uiState.value.keepScreenOn) {
                    _uiState.value = _uiState.value.copy(keepScreenOn = mdmKeepScreenOn)
                    settingsRepository?.updateBulkActionsKeepScreenOn(mdmKeepScreenOn)
                }
            }

            viewModelScope.launch {
                repo.configFlow
                    .map { it.bulkActionsJson to it.bulkActionsAutoRun }
                    .distinctUntilChanged()
                    .collect { (bulkActionsJson, bulkActionsAutoRun) ->
                        val hasMdm = !bulkActionsJson.isNullOrBlank()
                        _uiState.value = _uiState.value.copy(hasMdmBulkActions = hasMdm)
                        val hasExplicitLaunchPending =
                            PendingBulkIntentLaunchStore.pendingLaunch.value != null ||
                                PendingBulkLaunchStore.pending.value != null
                        if (hasExplicitLaunchPending) {
                            mdmAutoRunTracker.suppressCurrentRevision(bulkActionsJson, bulkActionsAutoRun)
                            return@collect
                        }
                        if (mdmAutoRunTracker.canExecute(bulkActionsJson, bulkActionsAutoRun)) {
                            presetRepository?.awaitReadyForMdmDefaults()
                            val explicitLaunchArrived =
                                PendingBulkIntentLaunchStore.pendingLaunch.value != null ||
                                    PendingBulkLaunchStore.pending.value != null
                            if (explicitLaunchArrived) {
                                mdmAutoRunTracker.suppressCurrentRevision(bulkActionsJson, bulkActionsAutoRun)
                                return@collect
                            }
                            if (mdmAutoRunTracker.consumeExecution(bulkActionsJson, bulkActionsAutoRun)) {
                                startMdmAutoRun(bulkActionsJson)
                            }
                        } else {
                            if (!bulkActionsAutoRun || !hasMdm) {
                                mdmAutoRunTracker.onPolicyObserved(bulkActionsJson, bulkActionsAutoRun)
                            }
                            if (_uiState.value.loadMdmChecked) {
                                loadMdmConfig(bulkActionsJson)
                            }
                        }
                    }
            }
        }
    }

    private fun suppressActiveMdmAutoRunRevision() {
        val currentMdm = managedConfigRepository?.configFlow?.value ?: return
        mdmAutoRunTracker.suppressCurrentRevision(
            bulkActionsJson = currentMdm.bulkActionsJson,
            bulkActionsAutoRun = currentMdm.bulkActionsAutoRun,
        )
    }

    private fun startMdmAutoRun(rawJson: String?) {
        fileLoadJob?.cancel()
        if (_uiState.value.isExecuting) {
            currentRunState?.superseded?.set(true)
            executionJob?.cancel()
            _uiState.value = _uiState.value.copy(isExecuting = false)
        }
        _uiState.value = _uiState.value.copy(
            loadMdmChecked = true,
            isMdmAutoRun = true,
        )
        clearResultsInternal(preserveMdmAutoRun = true)
        loadMdmConfig(rawJson)
        if (_uiState.value.configLoaded) {
            AppLogger.i(LogCategory.MDM, "Auto-running MDM-configured Bulk Actions diagnostics")
            onRunClicked(isMdmAutoRun = true)
        } else {
            _uiState.value = _uiState.value.copy(isMdmAutoRun = false)
        }
    }

    /**
     * Applies an in-memory [CompiledBulkLaunch] produced by Multi-Preset Run-on-All,
     * Environment Run-all, or an Ordered Workflow and optionally triggers execution.
     */
    fun loadCompiledLaunch(launch: CompiledBulkLaunch) {
        suppressActiveMdmAutoRunRevision()
        fileLoadJob?.cancel()
        if (_uiState.value.isExecuting) {
            currentRunState?.superseded?.set(true)
            executionJob?.cancel()
            _uiState.value = _uiState.value.copy(isExecuting = false)
        }
        _uiState.value = _uiState.value.copy(
            loadMdmChecked = false,
            isMdmAutoRun = false,
        )
        loadConfig(launch.config, sourceName = launch.sourceLabel)
        if (launch.autoRun) {
            onRunClicked()
        } else {
            currentRunState = null
            deleteRunningFile()
        }
    }

    /**
     * Handles a one-shot Bulk Actions launch delivered via Activity [Intent] (e.g., ADB automation).
     * Invalid/unparseable URIs are ignored gracefully so the user can still load a config manually.
     */
    fun handleIntentLaunch(launch: BulkIntentLaunch) {
        if (launch.configUri.isBlank()) return
        val uri = try {
            Uri.parse(launch.configUri)
        } catch (_: Exception) {
            return
        } ?: return
        suppressActiveMdmAutoRunRevision()
        val fileName = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "config.json"
        if (launch.autoRun) {
            onLoadAndRun(uri, fileName)
        } else {
            onFileSelected(uri, fileName)
        }
    }

    /**
     * Toggles the "load bulk actions sent by MDM" checkbox.
     * When checked, clears previous run results and attempts to load the MDM-pushed bulk actions JSON configuration.
     * When unchecked, unloads the MDM configuration if currently loaded.
     */
    fun setLoadMdmChecked(checked: Boolean) {
        _uiState.value = _uiState.value.copy(
            loadMdmChecked = checked,
            isMdmAutoRun = false,
        )
        if (checked) {
            onClearResults()
            loadMdmConfig()
        } else {
            if (_uiState.value.configFileName == MDM_SOURCE_NAME || _uiState.value.configFileName == "MDM") {
                loadedBulkConfig = null
                _uiState.value = _uiState.value.copy(
                    configLoaded = false,
                    configFileName = null,
                    configUri = null,
                    commandCount = 0,
                    configTimeoutMs = null,
                    csvOutputEnabled = persistedCsvDefault.value,
                    validatedOutputFile = null,
                    outputFilePath = null,
                    validationMessage = null,
                    isMdmAutoRun = false,
                )
            }
        }
    }

    /**
     * Loads the bulk actions JSON configuration from MDM (RestrictionsManager).
     * If empty or not configured, leaves the config unloaded.
     * If malformed, sets an error validation message.
     */
    internal fun loadMdmConfig(rawJson: String? = null) {
        val mdmJson = rawJson ?: managedConfigRepository?.configFlow?.value?.bulkActionsJson
        if (mdmJson.isNullOrBlank()) {
            if (_uiState.value.configFileName == MDM_SOURCE_NAME || _uiState.value.configFileName == "MDM") {
                loadedBulkConfig = null
                _uiState.value = _uiState.value.copy(
                    configLoaded = false,
                    configFileName = null,
                    configUri = null,
                    commandCount = 0,
                    configTimeoutMs = null,
                    csvOutputEnabled = persistedCsvDefault.value,
                    validatedOutputFile = null,
                    outputFilePath = null,
                    validationMessage = null,
                )
            }
            return
        }

        try {
            val config = BulkConfigParser.parse(mdmJson)
            if (config.commands.isEmpty()) {
                loadedBulkConfig = null
                _uiState.value = _uiState.value.copy(
                    configLoaded = false,
                    configFileName = null,
                    commandCount = 0,
                    configTimeoutMs = null,
                    validatedOutputFile = null,
                    outputFilePath = null,
                    validationMessage = null,
                )
                return
            }
            loadConfig(config, sourceName = MDM_SOURCE_NAME)
        } catch (e: Exception) {
            loadedBulkConfig = null
            _uiState.value = _uiState.value.copy(
                configLoaded = false,
                configFileName = null,
                commandCount = 0,
                configTimeoutMs = null,
                validatedOutputFile = null,
                outputFilePath = null,
                validationMessage = ValidationMessage.Error(context.getString(R.string.bulk_validation_mdm_parse_error, e.message)),
            )
        }
    }

    /**
     * Shared helper: applies a parsed [BulkConfig] to [_uiState].
     * Used by [onFileSelected], [onLoadAndRun], and the MDM init block to avoid
     * duplicating the UI state update logic.
     */
    private fun loadConfig(
        config: BulkConfig,
        sourceName: String? = null,
        configUri: String? = null,
    ) {
        val csvFromStore = persistedCsvDefault.value
        val outputFilePath = config.outputFile
        val (validatedOutputFile, validationMsg) = config.outputFile?.let { rawPath ->
            val validation = BulkConfigParser.validateOutputFile(rawPath)
            val msg = when (validation) {
                is BulkConfigParser.OutputFileValidationResult.Valid ->
                    ValidationMessage.Success(context.getString(R.string.bulk_validation_output_writable, validation.path))
                is BulkConfigParser.OutputFileValidationResult.Invalid ->
                    ValidationMessage.Info(
                        context.getString(R.string.bulk_validation_output_not_writable, rawPath, validation.suggestedPath)
                    )
            }
            val resolvedPath = when (validation) {
                is BulkConfigParser.OutputFileValidationResult.Valid   -> validation.path
                is BulkConfigParser.OutputFileValidationResult.Invalid -> validation.suggestedPath
            }
            resolvedPath to msg
        } ?: (null to null)

        loadedBulkConfig = config

        _uiState.value = _uiState.value.copy(
            configLoaded        = true,
            configFileName      = sourceName,
            configUri           = configUri,
            commandCount        = config.commands.size,
            configTimeoutMs     = config.timeoutMs,
            csvOutputEnabled    = config.outputAsCsv || csvFromStore,
            validatedOutputFile = validatedOutputFile,
            outputFilePath      = outputFilePath,
            validationMessage   = validationMsg,
            results             = emptyList(),
            comparisonTables    = emptyList(),
            progress            = 0f,
            outputFileWritten   = null,
        )
    }

    /**
     * Called when the user selects a JSON config file via the file picker (or an intent without
     * `auto_run`). Cancels any in-flight execution, parses the file, and loads it into UI state.
     */
    fun onFileSelected(uri: Uri, fileName: String) {
        suppressActiveMdmAutoRunRevision()
        val previousExecution = executionJob
        val previousRunState = currentRunState
        previousRunState?.superseded?.set(true)
        previousExecution?.cancel()
        executionJob = null
        currentRunState = null
        fileLoadJob?.cancel()

        _uiState.value = _uiState.value.copy(
            loadMdmChecked = false,
            isMdmAutoRun = false,
            isExecuting = false,
        )
        if (previousExecution != null) {
            deleteRunningFile()
        }

        fileLoadJob = viewModelScope.launch {
            previousExecution?.cancelAndJoin()
            var json: String? = null
            var readError: String? = null
            withContext(ioDispatcher) {
                try {
                    json = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                } catch (e: java.io.IOException) {
                    readError = e.message ?: "Permission denied or file not found"
                    json = ""
                }
            }
            if (json.isNullOrBlank()) {
                loadedBulkConfig = null
                _uiState.value = _uiState.value.copy(
                    configLoaded = false,
                    configFileName = null,
                    commandCount = 0,
                    loadMdmChecked = false,
                    validationMessage = ValidationMessage.Error(
                        readError ?: context.getString(R.string.bulk_validation_parse_error, "Failed to read config file: $fileName")
                    )
                )
                return@launch
            }

            try {
                val config = BulkConfigParser.parse(json)
                loadConfig(config, sourceName = fileName, configUri = uri.toString())
            } catch (e: IllegalArgumentException) {
                loadedBulkConfig = null
                _uiState.value = _uiState.value.copy(
                    configLoaded = false,
                    configFileName = null,
                    commandCount = 0,
                    loadMdmChecked = false,
                    validationMessage = ValidationMessage.Error(context.getString(R.string.bulk_validation_parse_error, e.message)),
                )
            }
        }
    }

    /**
     * Loads and runs a config from a URI — used for ADB / intent automation.
     * Cancels any in-flight execution first, reads and parses the config file, then starts
     * execution under [executionJob] so [onStopClicked] immediately cancels in-flight commands.
     */
    fun onLoadAndRun(uri: Uri, fileName: String): Job {
        suppressActiveMdmAutoRunRevision()
        fileLoadJob?.cancel()
        val previousJob = executionJob
        val previousRunState = currentRunState
        previousRunState?.superseded?.set(true)
        previousJob?.cancel()

        val runState = ExecutionRunState(runId = nextRunId.incrementAndGet())
        currentRunState = runState

        _uiState.value = _uiState.value.copy(
            isExecuting = true,
            results = emptyList(),
            comparisonTables = emptyList(),
            progress = 0f,
            currentCommand = null,
            loadMdmChecked = false,
            isMdmAutoRun = false,
        )

        val job = viewModelScope.launch {
            try {
                previousJob?.cancelAndJoin()
                if (runState.userStopped.get() || runState.superseded.get()) {
                    deleteRunningFile(expectedRunId = runState.runId)
                    return@launch
                }

                var json: String? = null
                var readError: String? = null
                withContext(ioDispatcher) {
                    try {
                        json = context.contentResolver.openInputStream(uri)?.use {
                            it.readBytes().decodeToString()
                        }
                    } catch (e: java.io.IOException) {
                        readError = e.message ?: "Permission denied or file not found"
                        json = ""
                    }
                }
                if (runState.userStopped.get() || runState.superseded.get()) {
                    deleteRunningFile(expectedRunId = runState.runId)
                    return@launch
                }
                if (json.isNullOrBlank()) {
                    loadedBulkConfig = null
                    if (currentRunState?.runId == runState.runId) {
                        _uiState.value = _uiState.value.copy(
                            configLoaded = false,
                            configFileName = null,
                            commandCount = 0,
                            isExecuting = false,
                            loadMdmChecked = false,
                            validationMessage = ValidationMessage.Error(
                                readError ?: context.getString(R.string.bulk_validation_parse_error, "Config file is empty or unreadable: $fileName")
                            )
                        )
                    }
                    deleteRunningFile(expectedRunId = runState.runId)
                    return@launch
                }

                val config = try {
                    BulkConfigParser.parse(json)
                } catch (e: IllegalArgumentException) {
                    loadedBulkConfig = null
                    if (currentRunState?.runId == runState.runId) {
                        _uiState.value = _uiState.value.copy(
                            configLoaded = false,
                            configFileName = null,
                            commandCount = 0,
                            isExecuting = false,
                            loadMdmChecked = false,
                            validationMessage = ValidationMessage.Error(context.getString(R.string.bulk_validation_parse_error, e.message)),
                        )
                    }
                    deleteRunningFile(expectedRunId = runState.runId)
                    return@launch
                }

                if (runState.userStopped.get() || runState.superseded.get()) {
                    deleteRunningFile(expectedRunId = runState.runId)
                    return@launch
                }

                loadConfig(config, sourceName = fileName, configUri = uri.toString())
                _uiState.value = _uiState.value.copy(
                    loadMdmChecked = false,
                    isMdmAutoRun = false,
                    isExecuting = true,
                    results = emptyList(),
                    comparisonTables = emptyList(),
                    progress = 0f,
                    currentCommand = null,
                )

                createRunningFile(runState.runId)
                executeConfig(config, runState)
            } catch (e: CancellationException) {
                if (currentRunState?.runId == runState.runId) {
                    _uiState.value = _uiState.value.copy(isExecuting = false)
                }
                deleteRunningFile(expectedRunId = runState.runId)
                throw e
            } catch (e: Exception) {
                if (currentRunState?.runId == runState.runId) {
                    _uiState.value = _uiState.value.copy(
                        isExecuting = false,
                        validationMessage = ValidationMessage.Error(context.getString(R.string.bulk_validation_execution_failed, e.message)),
                    )
                }
                deleteRunningFile(expectedRunId = runState.runId)
            }
        }
        executionJob = job
        return job
    }

    /** Starts executing all commands in the loaded config. */
    fun onRunClicked(isMdmAutoRun: Boolean = false) {
        if (_uiState.value.isExecuting) return

        val previousJob = executionJob
        val previousRunState = currentRunState
        previousRunState?.superseded?.set(true)
        previousJob?.cancel()

        val runState = ExecutionRunState(runId = nextRunId.incrementAndGet())
        currentRunState = runState

        createRunningFile(runState.runId)
        _uiState.value = _uiState.value.copy(
            isExecuting = true,
            isMdmAutoRun = isMdmAutoRun,
            results = emptyList(),
            comparisonTables = emptyList(),
            progress = 0f,
            currentCommand = null,
        )

        executionJob = viewModelScope.launch {
            try {
                previousJob?.cancelAndJoin()
                if (runState.userStopped.get() || runState.superseded.get()) {
                    deleteRunningFile(expectedRunId = runState.runId)
                    return@launch
                }
                val config = loadedBulkConfig ?: run {
                    val configUriStr = _uiState.value.configUri
                    if (configUriStr == null) {
                        if (currentRunState?.runId == runState.runId) {
                            _uiState.value = _uiState.value.copy(isExecuting = false)
                        }
                        deleteRunningFile(expectedRunId = runState.runId)
                        return@launch
                    }
                    withContext(ioDispatcher) {
                        val json = context.contentResolver.openInputStream(android.net.Uri.parse(configUriStr))?.use {
                            it.readBytes().decodeToString()
                        } ?: ""
                        BulkConfigParser.parse(json)
                    }
                }
                executeConfig(config, runState)
            } catch (e: CancellationException) {
                if (currentRunState?.runId == runState.runId) {
                    _uiState.value = _uiState.value.copy(isExecuting = false)
                }
                deleteRunningFile(expectedRunId = runState.runId)
                throw e
            } catch (e: Exception) {
                if (currentRunState?.runId == runState.runId) {
                    _uiState.value = _uiState.value.copy(
                        isExecuting = false,
                        validationMessage = ValidationMessage.Error(context.getString(R.string.bulk_validation_execution_failed, e.message)),
                    )
                }
                deleteRunningFile(expectedRunId = runState.runId)
            }
        }
    }

    private suspend fun executeConfig(config: BulkConfig, runState: ExecutionRunState) {
        val commands = config.commands.toList()
        val total = commands.size
        val defaultTimeoutMs = config.timeoutMs ?: 30_000L
        val allResults = mutableListOf<BulkCommandResult>()

        try {
            presetRepository?.awaitReadyForMdmDefaults()
            if (runState.superseded.get()) {
                throw CancellationException("Bulk execution superseded")
            }
            val catalogSnapshot = presetRepository?.catalog?.value ?: PresetCatalog()

            // Set up custom DNS server and proxy resolver from config-level headers (if any)
            repository.setupDnsServer(config.dnsServer)
            val pacSource = config.fileProxyPac ?: config.urlProxyPac
            repository.setupProxyResolver(pacSource, forceLogging = config.logProxy == true)
            AppLogger.i(LogCategory.BULK, "Bulk execution started ($total command(s))")

            commands.forEachIndexed { index, (name, rawCmd) ->
                if (runState.superseded.get()) {
                    throw CancellationException("Bulk execution superseded")
                }
                val startedAt = System.currentTimeMillis()
                val networkType = runCatching { LogExporter.detectActiveTransport(context) }.getOrDefault("Unknown")
                val expansion = BulkPresetExpander.expand(rawCmd, catalogSnapshot)
                if (expansion is BulkPresetExpansionResult.Error) {
                    val maskedOriginal = SensitiveHeaderHelper.maskCurlCommand(expansion.originalCommand)
                    _uiState.value = _uiState.value.copy(
                        currentCommand = "$name: $maskedOriginal",
                        progress = index.toFloat() / total,
                    )
                    val errState = if (expansion.errorMessage.contains("not found", ignoreCase = true)) {
                        BulkErrorState.PRESET_NOT_FOUND
                    } else {
                        BulkErrorState.INVALID_ARGS
                    }
                    allResults.add(
                        BulkCommandError(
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
                    )
                    return@forEachIndexed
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

                if (runState.userStopped.get()) {
                    allResults.add(
                        BulkActionsRepository.buildCancelledResult(
                            name = name,
                            displayCmd = displayCmd,
                            executedAtMs = startedAt,
                            durationMs = 0L,
                            networkType = networkType,
                            extraGlobalParams = extraGlobalParams,
                        ).withOriginalCommand(originalCommandForReport)
                    )
                    return@forEachIndexed
                }

                // Update progress
                _uiState.value = _uiState.value.copy(
                    currentCommand = "$name: $displayCmd",
                    progress = index.toFloat() / total,
                )

                val finalResult = try {
                    val result = withTimeout(outerTimeoutMs) {
                        repository.executeSingleCommand(name, cmd, commandTimeoutMs)
                    }
                    result.withAppendedGlobalParams(extraGlobalParams)
                } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                    BulkActionsRepository.buildTimeoutResult(
                        name = name,
                        displayCmd = displayCmd,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                        networkType = networkType,
                        extraGlobalParams = extraGlobalParams,
                    )
                } catch (e: CancellationException) {
                    if (runState.userStopped.get() && !runState.superseded.get()) {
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
                allResults.add(finalResult)
            }

            if (runState.superseded.get()) {
                throw CancellationException("Bulk execution superseded")
            }

            // Auto-save if output-file is defined (use NonCancellable so partial/cancelled runs still persist cleanly)
            var autoSavedPath: String? = null
            if (config.outputFile != null) {
                val outputPath = _uiState.value.validatedOutputFile ?: config.outputFile
                val saved = withContext(NonCancellable) {
                    autoSaveResults(outputPath, allResults)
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

            val comparisonTables = BulkComparisonBuilder.buildTables(allResults)
            if (currentRunState?.runId == runState.runId) {
                _uiState.value = _uiState.value.copy(
                    isExecuting = false,
                    results = allResults,
                    comparisonTables = comparisonTables,
                    progress = 1f,
                    currentCommand = null,
                    autoSaved = autoSavedPath != null,
                    autoSavedPath = autoSavedPath,
                )
            }
        } finally {
            repository.clearProxyResolver()
            repository.clearDnsServer()
            deleteRunningFile(expectedRunId = runState.runId)
        }
    }

    /** Stops the currently running execution. */
    fun onStopClicked() {
        val runState = currentRunState
        runState?.userStopped?.set(true)
        executionJob?.cancel()
        _uiState.value = _uiState.value.copy(isExecuting = false)
        deleteRunningFile(expectedRunId = runState?.runId)
    }

    /** Clears all results and progress. */
    fun onClearResults() {
        clearResultsInternal(preserveMdmAutoRun = false)
    }

    private fun clearResultsInternal(preserveMdmAutoRun: Boolean) {
        _uiState.value = _uiState.value.copy(
            results = emptyList(),
            comparisonTables = emptyList(),
            progress = 0f,
            currentCommand = null,
            autoSaved = false,
            autoSavedPath = null,
            isMdmAutoRun = if (preserveMdmAutoRun) _uiState.value.isMdmAutoRun else false,
        )
        deleteRunningFile()
    }

    /** Generates the full output file content including a summary table at the end. */
    internal fun generateOutputContent(results: List<BulkCommandResult>): String {
        val actionResults = results.filter { it !is BulkCommandComment }
        val total = actionResults.size
        val successCount = actionResults.count { it is BulkCommandSuccess }
        val errorCount = actionResults.count { it is BulkCommandError }
        val timeoutCount = actionResults.count { it is BulkCommandTimeout }
        val closedCount = actionResults.count { it is BulkCommandClosed }
        val warningCount = actionResults.count { it is BulkCommandWarning }
        val cancelledCount = actionResults.count { it is BulkCommandCancelled }
        val totalDurationMs = actionResults.sumOf { it.durationMs.coerceAtLeast(0L) }

        val lines = mutableListOf<String>()

        // Header
        lines.add("══════════════════════════════════════════════════════")
        lines.add("  BULK ACTIONS — OUTPUT REPORT")
        lines.add("══════════════════════════════════════════════════════")
        lines.add("  Generated: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        lines.add("══════════════════════════════════════════════════════")
        lines.add("")

        // Individual results
        lines.add("── COMMAND RESULTS ──────────────────────────────────")
        lines.add("")
        var actionIndex = 0
        results.forEach { result ->
            when (result) {
                is BulkCommandComment -> {
                    if (result.comment.isNotBlank()) {
                        lines.add("// ${result.commandName}: ${result.comment}")
                    } else {
                        lines.add("// ${result.commandName}")
                    }
                }
                else -> {
                    actionIndex++
                    val displayCmd = SensitiveHeaderHelper.maskCurlCommand(result.command)
                    val displayOrig = result.originalCommand?.let { SensitiveHeaderHelper.maskCurlCommand(it) }
                    val ipFamilySuffix = when {
                        result.isIpv6 -> " ( IPv6 )"
                        result.isForcedIpv4 -> " ( IPv4 )"
                        else -> ""
                    }
                    val proxySuffix = if (result.isProxyfied) " ( PROXYFIED )" else ""
                    if (displayOrig != null && displayOrig != displayCmd) {
                        lines.add("[$actionIndex] ${result.commandName}: $displayOrig$ipFamilySuffix$proxySuffix")
                        lines.add("    Expanded: $displayCmd")
                    } else {
                        lines.add("[$actionIndex] ${result.commandName}: $displayCmd$ipFamilySuffix$proxySuffix")
                    }
                    when (result) {
                        is BulkCommandSuccess -> {
                            lines.add("    Status: SUCCESS (${result.durationMs}ms)")
                            result.outputLines.forEach { line -> lines.add("     $line") }
                        }
                        is BulkCommandError -> {
                            val durSuffix = if (result.durationMs > 0L) " (${result.durationMs}ms)" else ""
                            lines.add("    Status: ERROR$durSuffix")
                            lines.add("     ${result.errorMessage}")
                        }
                        is BulkCommandTimeout -> {
                            val durSuffix = if (result.durationMs > 0L) " (${result.durationMs}ms)" else ""
                            lines.add("    Status: TIMEOUT$durSuffix")
                        }
                        is BulkCommandCancelled -> {
                            lines.add("    Status: CANCELLED (${result.durationMs}ms)")
                        }
                        is BulkCommandClosed -> {
                            lines.add("    Status: CLOSED (${result.durationMs}ms)")
                            result.outputLines.forEach { line -> lines.add("        $line") }
                        }
                        is BulkCommandWarning -> {
                            lines.add("    Status: WARNING (${result.durationMs}ms)")
                            result.outputLines.forEach { line -> lines.add("         $line") }
                        }
                        is BulkCommandComment -> Unit
                    }
                }
            }

            lines.add("")
        }

        val comparisonTables = BulkComparisonBuilder.buildTables(results)
        if (comparisonTables.isNotEmpty()) {
            lines.addAll(BulkComparisonBuilder.formatTextTables(comparisonTables))
        }

        // Summary table
        val successPct = if (total > 0) String.format(Locale.US, "%5.1f%%", successCount.toFloat() / total * 100) else "    0.0%"
        val errorPct = if (total > 0) String.format(Locale.US, "%5.1f%%", errorCount.toFloat() / total * 100) else "    0.0%"
        val timeoutPct = if (total > 0) String.format(Locale.US, "%5.1f%%", timeoutCount.toFloat() / total * 100) else "    0.0%"
        val closedPct = if (total > 0) String.format(Locale.US, "%5.1f%%", closedCount.toFloat() / total * 100) else "     0.0%"
        val warningPct = if (total > 0) String.format(Locale.US, "%5.1f%%", warningCount.toFloat() / total * 100) else "     0.0%"
        val cancelledPct = if (total > 0) String.format(Locale.US, "%5.1f%%", cancelledCount.toFloat() / total * 100) else "     0.0%"
        val successBar = "█".repeat(successCount) + "░".repeat(total - successCount)

        lines.add("── SUMMARY ──────────────────────────────────────────")
        lines.add("")
        lines.add("    ┌───────────────────────┬──────────┬─────────────┐")
        lines.add("    │ Metric                  │ Count      │ Percentage    │")
        lines.add("    ├───────────────────────┼──────────┼─────────────┤")
        lines.add("    │ Total commands          │ ${total.toString().padStart(6)} │ ${"100.0%".padStart(7)} │")
        lines.add("    ├───────────────────────┼──────────┼─────────────┤")
        lines.add("    │ ✓ SUCCESS               │ ${successCount.toString().padStart(6)} │ ${successPct.padStart(7)} │")
        lines.add("    │ ✗ ERROR                 │ ${errorCount.toString().padStart(6)} │ ${errorPct.padStart(7)} │")
        lines.add("    │ ⏱ TIMEOUT               │ ${timeoutCount.toString().padStart(6)} │ ${timeoutPct.padStart(7)} │")
        lines.add("     │ ✗ CLOSED                  │ ${closedCount.toString().padStart(6)} │ ${closedPct.padStart(7)} │")
        lines.add("    │ ⚠️ WARNING                │ ${warningCount.toString().padStart(6)} │ ${warningPct.padStart(7)} │")
        lines.add("    │ ⊘ CANCELLED             │ ${cancelledCount.toString().padStart(6)} │ ${cancelledPct.padStart(7)} │")
        lines.add("    ├───────────────────────┼──────────┼─────────────┤")
        lines.add("    │ Total duration          │ ${String.format(Locale.US, "%8d", totalDurationMs)} ms    │               │")
        lines.add("    └───────────────────────┴──────────┴─────────────┘")
        lines.add("")
        lines.add("  Progress: [$successBar] $successCount/$total")
        lines.add("")
        lines.add("══════════════════════════════════════════════════════")

        return lines.joinToString("\n")
    }

    /** Generates canonical 16-column semicolon-delimited CSV content for export. */
    internal fun generateCsvContent(results: List<BulkCommandResult>): String =
        BulkCsvExporter.export(results)

    /** Builds the currently selected export payload (CSV or plain-text) from [uiState]. */
    fun buildCurrentExportContent(): String {
        val state = _uiState.value
        return if (state.csvOutputEnabled) {
            generateCsvContent(state.results)
        } else {
            generateOutputContent(state.results)
        }
    }

    /**
     * Writes the current export payload to `cacheDir/exports/bulk-actions-yyyyMMdd-HHmmss.{csv,txt}`
     * (cleaning only stale `bulk-actions-*` files) and returns a [FileProvider] share [Intent].
     */
    suspend fun createShareIntent(chooserTitle: String): Intent = withContext(Dispatchers.IO) {
        val csv = _uiState.value.csvOutputEnabled
        val content = buildCurrentExportContent()
        val fileName = generateExportFileName(csv)
        val exportDir = File(context.cacheDir, EXPORT_SUBDIR)
        exportDir.mkdirs()

        // Clean stale bulk export files only (preserve ntp-dig-ping-more-logs-* sharing this dir)
        exportDir.listFiles()?.forEach { old ->
            if (old.isFile && old.name != fileName && old.name.startsWith(EXPORT_FILE_PREFIX)) {
                runCatching { old.delete() }
            }
        }

        val exportFile = File(exportDir, fileName)
        exportFile.writeText(content, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            exportFile,
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = if (csv) MIME_CSV else MIME_TXT
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(sendIntent, chooserTitle)
    }

    /** Auto-saves results to the validated output path after execution. */
    private suspend fun autoSaveResults(outputPath: String, results: List<BulkCommandResult>): Boolean {
        return try {
            val success = writeViaSAF(outputPath, results)
            if (!success) {
                writeDirect(outputPath, results)
            } else {
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    /** Validates the currently loaded config. */
    fun validateConfig() {
        val configUri = _uiState.value.configUri ?: run {
            _uiState.value = _uiState.value.copy(validationMessage = ValidationMessage.Info(context.getString(R.string.bulk_validation_no_config)))
            return
        }

        viewModelScope.launch {
            val json = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(android.net.Uri.parse(configUri))?.readBytes()?.decodeToString() ?: ""
            }

            if (json.isBlank()) {
                _uiState.value = _uiState.value.copy(validationMessage = ValidationMessage.Info(context.getString(R.string.bulk_validation_config_empty)))
                return@launch
            }

            val parseResult = runCatching { BulkConfigParser.parse(json) }

            if (!parseResult.isSuccess) {
                _uiState.value = _uiState.value.copy(
                    validationMessage = ValidationMessage.Error(context.getString(R.string.bulk_validation_parse_error, parseResult.exceptionOrNull()?.message)),
                )
                return@launch
            }

            val config = parseResult.getOrNull()!!

            // Validate output-file if present
            val validatedOutputFile = config.outputFile?.let { rawPath ->
                val validation = BulkConfigParser.validateOutputFile(rawPath)
                when (validation) {
                    is BulkConfigParser.OutputFileValidationResult.Valid -> {
                        _uiState.value = _uiState.value.copy(
                            validationMessage = ValidationMessage.Success(context.getString(R.string.bulk_validation_output_writable, rawPath))
                        )
                        rawPath
                    }
                    is BulkConfigParser.OutputFileValidationResult.Invalid -> {
                        _uiState.value = _uiState.value.copy(
                            validationMessage = ValidationMessage.Info(
                                context.getString(R.string.bulk_validation_output_not_writable, rawPath, validation.suggestedPath)
                            )
                        )
                        validation.suggestedPath
                    }
                }
            }

            val msg = when {
                validatedOutputFile != null ->
                    ValidationMessage.Success(context.getString(R.string.bulk_validation_output_validated, validatedOutputFile))
                config.outputFile == null ->
                    ValidationMessage.Success(context.getString(R.string.bulk_validation_commands_validated, config.commands.size))
                else ->
                    ValidationMessage.Success(context.getString(R.string.bulk_validation_output_validated_success))
            }

            _uiState.value = _uiState.value.copy(
                validationMessage = msg,
                validatedOutputFile = validatedOutputFile,
            )
        }
    }

    /** Result of config validation. */
    sealed class ValidationMessage {
        data class Info(val text: String) : ValidationMessage()
        data class Success(val text: String) : ValidationMessage()
        data class Error(val text: String) : ValidationMessage()
    }

    /** Clears the current validation message. */
    fun clearValidationMessage() {
        _uiState.value = _uiState.value.copy(validationMessage = null)
    }

    /** Toggles CSV output format for the active session (and persists when appropriate). */
    fun toggleCsvOutput() {
        setCsvOutputEnabled(!_uiState.value.csvOutputEnabled)
    }

    /**
     * Sets CSV output format immediately for manual Write / Share / Copy actions.
     *
     * Persists to DataStore except when re-enabling `true` on a config that declared
     * `"output-as-csv": true` while the user's persisted default is `false` (so a JSON
     * header override never permanently locks CSV on for future non-CSV configs).
     * Never silently overwrites an already auto-saved `output-file` on disk.
     */
    fun setCsvOutputEnabled(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(csvOutputEnabled = enabled)
        val shouldPersist = !(enabled && loadedBulkConfig?.outputAsCsv == true && !persistedCsvDefault.value)
        if (shouldPersist) {
            persistedCsvDefault.value = enabled
            viewModelScope.launch {
                runCatching {
                    csvDataStore.edit { prefs ->
                        prefs[CSV_OUTPUT_ENABLED_KEY] = enabled
                    }
                }
            }
        }
    }

    // ── .running-tasks marker file management ───────────────────────

    /** Creates the .running-tasks marker file in the app's private directory for [runId]. */
    private fun createRunningFile(runId: Long) {
        viewModelScope.launch(ioDispatcher) {
            synchronized(runningFileLock) {
                if (currentRunState?.runId != runId) return@launch
                try {
                    if (runningFile.parentFile?.exists() != true) {
                        runningFile.parentFile?.mkdirs()
                    }
                    runningFile.createNewFile()
                } catch (_: Exception) {
                    // Silently ignore — the file is just a marker
                }
            }
        }
    }

    /**
     * Deletes the .running-tasks marker file in the app's private directory.
     * When [expectedRunId] is provided, skips deletion if a newer execution has superseded it.
     */
    private fun deleteRunningFile(expectedRunId: Long? = null) {
        viewModelScope.launch(ioDispatcher) {
            synchronized(runningFileLock) {
                if (expectedRunId != null && currentRunState?.runId != expectedRunId) {
                    return@launch
                }
                try {
                    runningFile.delete()
                } catch (_: Exception) {
                    // Silently ignore
                }
            }
        }
    }

    /** Writes results via SAF to the given URI using the effective [BulkUiState.csvOutputEnabled]. */
    fun writeFileViaSAF(uri: Uri, results: List<BulkCommandResult>) {
        val csvEnabled = _uiState.value.csvOutputEnabled
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isFileWriting = true)
            val success = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                        val content = if (csvEnabled) generateCsvContent(results) else generateOutputContent(results)
                        outputStream.write(content.toByteArray(Charsets.UTF_8))
                        true
                    } ?: false
                } catch (_: Exception) {
                    false
                }
            }
            _uiState.value = _uiState.value.copy(
                isFileWriting = false,
                outputFileWritten = success,
            )
        }
    }

    /**
     * Attempt to write via SAF. Plain file paths (e.g. /sdcard/…) are not valid URI syntax,
     * so [Uri.parse] returns null and [openOutputStream] would NPE. Return false to fall
     * through to [writeDirect], which handles plain paths correctly.
     */
    private suspend fun writeViaSAF(path: String, results: List<BulkCommandResult>): Boolean {
        // Plain file paths (not content:// or file:// URIs) skip SAF and fall through to writeDirect
        if (!path.contains("://")) return false
        val uri = android.net.Uri.parse(path) ?: return false
        if (uri.scheme.isNullOrBlank()) return false
        val csvEnabled = _uiState.value.csvOutputEnabled
        return try {
            context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                val content = if (csvEnabled) generateCsvContent(results) else generateOutputContent(results)
                outputStream.write(content.toByteArray(Charsets.UTF_8))
                true
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun writeDirect(path: String, results: List<BulkCommandResult>): Boolean {
        val csvEnabled = _uiState.value.csvOutputEnabled
        return try {
            withContext(Dispatchers.IO) {
                val file = File(path)
                file.parentFile?.mkdirs()
                val content = if (csvEnabled) generateCsvContent(results) else generateOutputContent(results)
                file.writeText(content, Charsets.UTF_8)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun onCleared() {
        super.onCleared()
        currentRunState?.userStopped?.set(true)
        executionJob?.cancel()
        fileLoadJob?.cancel()
        managedConfigRepository?.unregister()
    }

    // ── Factory ──────────────────────────────────────────────

    companion object {
        const val MDM_SOURCE_NAME = "Bulk Actions JSON Config"
        private const val EXPORT_SUBDIR = "exports"
        private const val EXPORT_FILE_PREFIX = "bulk-actions-"
        private const val EXPORT_TIMESTAMP_FMT = "yyyyMMdd-HHmmss"
        const val MIME_CSV = "text/csv"
        const val MIME_TXT = "text/plain"
        private val CSV_OUTPUT_ENABLED_KEY = booleanPreferencesKey("csv_output_enabled")

        /**
         * Generates a timestamped export filename for SAF & Share
         * (e.g. `bulk-actions-20261220-203500.csv` or `.txt`).
         */
        fun generateExportFileName(
            csv: Boolean,
            nowMs: Long = System.currentTimeMillis(),
        ): String {
            val stamp = SimpleDateFormat(EXPORT_TIMESTAMP_FMT, Locale.US).format(Date(nowMs))
            val ext = if (csv) "csv" else "txt"
            return "$EXPORT_FILE_PREFIX$stamp.$ext"
        }

        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    // Set app context for BulkConfigParser to use private dir path expansion
                    val container = AppContainer.getInstance(context)
                    BulkConfigParser.appContext = container.appContext
                    container.managedPresetProvider
                    return BulkActionsViewModel(
                        context = container.appContext,
                        repository = BulkActionsRepository(container.appContext, hostResolver = container.hostResolver),
                        managedConfigRepository = container.managedConfigRepository,
                        presetRepository = container.presetRepository,
                        settingsRepository = container.settingsRepository,
                        mdmAutoRunTracker = PendingMdmBulkAutoRunStore.tracker,
                    ) as T
                }
            }
    }
}
