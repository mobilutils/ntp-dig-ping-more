package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.presets.CompiledBulkLaunch
import io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.collectKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

// ────────────────────────────────────────────────────────────────────
// ViewModel
// ────────────────────────────────────────────────────────────────────

class BulkActionsViewModel(
    private val repository: BulkActionsRepository,
    private val fileStorage: BulkFileStorage = object : BulkFileStorage {},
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

    /** Persisted default CSV preference (distinct from per-config/post-run [BulkUiState.csvOutputEnabled]). */
    internal val persistedCsvDefault = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            runCatching {
                fileStorage.csvPreferenceFlow.collect { persisted ->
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
            unloadMdmIfActive()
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
            unloadMdmIfActive()
            return
        }

        try {
            val config = BulkConfigParser.parse(mdmJson, fileStorage.filesDir)
            if (config.commands.isEmpty()) {
                resetConfigState(validationMessage = null)
                return
            }
            loadConfig(config, sourceName = MDM_SOURCE_NAME)
        } catch (e: Exception) {
            resetConfigState(
                validationMessage = ValidationMessage.Error(
                    UiText.Res(R.string.bulk_validation_mdm_parse_error, listOf(e.message.orEmpty()))
                ),
            )
        }
    }

    private fun unloadMdmIfActive() {
        if (_uiState.value.configFileName == MDM_SOURCE_NAME || _uiState.value.configFileName == "MDM") {
            resetConfigState(resetCsvToPersisted = true, validationMessage = null, clearUri = true)
        }
    }

    private fun resetConfigState(
        resetCsvToPersisted: Boolean = false,
        validationMessage: ValidationMessage? = null,
        clearUri: Boolean = false,
    ) {
        loadedBulkConfig = null
        _uiState.value = _uiState.value.copy(
            configLoaded = false,
            configFileName = null,
            configUri = if (clearUri) null else _uiState.value.configUri,
            commandCount = 0,
            configTimeoutMs = null,
            csvOutputEnabled = if (resetCsvToPersisted) persistedCsvDefault.value else _uiState.value.csvOutputEnabled,
            validatedOutputFile = null,
            outputFilePath = null,
            validationMessage = validationMessage,
            isMdmAutoRun = false,
        )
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
        val (validatedOutputFile, validationMsg) =
            BulkConfigLoader.evaluateOutputFile(config, fileStorage.filesDir)

        loadedBulkConfig = config

        _uiState.value = _uiState.value.copy(
            configLoaded = true,
            configFileName = sourceName,
            configUri = configUri,
            commandCount = config.commands.size,
            configTimeoutMs = config.timeoutMs,
            csvOutputEnabled = config.outputAsCsv || csvFromStore,
            validatedOutputFile = validatedOutputFile,
            outputFilePath = config.outputFile,
            validationMessage = validationMsg,
            results = emptyList(),
            comparisonTables = emptyList(),
            progress = 0f,
            outputFileWritten = null,
        )
    }

    /**
     * Loads and parses a config file selected by the user via SAF.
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
            when (
                val outcome = BulkConfigLoader.readAndParseFromUri(
                    uri = uri,
                    fileName = fileName,
                    emptyMessage = "Failed to read config file",
                    fileStorage = fileStorage,
                    ioDispatcher = ioDispatcher,
                )
            ) {
                is BulkConfigReadResult.Loaded ->
                    loadConfig(outcome.config, sourceName = fileName, configUri = uri.toString())
                is BulkConfigReadResult.Error -> {
                    loadedBulkConfig = null
                    _uiState.value = _uiState.value.copy(
                        configLoaded = false,
                        configFileName = null,
                        commandCount = 0,
                        loadMdmChecked = false,
                        validationMessage = outcome.message,
                    )
                }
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

                val config = when (
                    val outcome = BulkConfigLoader.readAndParseFromUri(
                        uri = uri,
                        fileName = fileName,
                        emptyMessage = "Config file is empty or unreadable",
                        fileStorage = fileStorage,
                        ioDispatcher = ioDispatcher,
                    )
                ) {
                    is BulkConfigReadResult.Loaded -> outcome.config
                    is BulkConfigReadResult.Error -> {
                        if (runState.userStopped.get() || runState.superseded.get()) {
                            deleteRunningFile(expectedRunId = runState.runId)
                            return@launch
                        }
                        loadedBulkConfig = null
                        if (currentRunState?.runId == runState.runId) {
                            _uiState.value = _uiState.value.copy(
                                configLoaded = false,
                                configFileName = null,
                                commandCount = 0,
                                isExecuting = false,
                                loadMdmChecked = false,
                                validationMessage = outcome.message,
                            )
                        }
                        deleteRunningFile(expectedRunId = runState.runId)
                        return@launch
                    }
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
                        validationMessage = ValidationMessage.Error(
                            UiText.Res(R.string.bulk_validation_execution_failed, listOf(e.message.orEmpty()))
                        ),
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
                        val json = fileStorage.readTextFromUri(Uri.parse(configUriStr)) ?: ""
                        BulkConfigParser.parse(json, fileStorage.filesDir)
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
                        validationMessage = ValidationMessage.Error(
                            UiText.Res(R.string.bulk_validation_execution_failed, listOf(e.message.orEmpty()))
                        ),
                    )
                }
                deleteRunningFile(expectedRunId = runState.runId)
            }
        }
    }

    private suspend fun executeConfig(config: BulkConfig, runState: ExecutionRunState) {
        val outcome = executeBulkBatch(
            config = config,
            csvOutputEnabled = _uiState.value.csvOutputEnabled,
            validatedOutputFile = _uiState.value.validatedOutputFile,
            repository = repository,
            fileStorage = fileStorage,
            presetRepository = presetRepository,
            isUserStopped = { runState.userStopped.get() },
            isSuperseded = { runState.superseded.get() },
            onProgress = { current, progress ->
                _uiState.value = _uiState.value.copy(
                    currentCommand = current,
                    progress = progress,
                )
            },
            onCleanupMarker = { deleteRunningFile(expectedRunId = runState.runId) },
        )
        if (currentRunState?.runId == runState.runId) {
            _uiState.value = _uiState.value.copy(
                isExecuting = false,
                results = outcome.results,
                comparisonTables = outcome.comparisonTables,
                progress = 1f,
                currentCommand = null,
                autoSaved = outcome.autoSavedPath != null,
                autoSavedPath = outcome.autoSavedPath,
            )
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

    private fun formatResults(results: List<BulkCommandResult>, csvEnabled: Boolean): String =
        if (csvEnabled) generateCsvContent(results) else generateOutputContent(results)

    /** Generates the full output file content including a summary table at the end. */
    internal fun generateOutputContent(results: List<BulkCommandResult>): String =
        BulkReportFormatter.formatTextReport(results)

    /** Generates canonical 16-column semicolon-delimited CSV content for export. */
    internal fun generateCsvContent(results: List<BulkCommandResult>): String =
        BulkCsvExporter.export(results)

    /** Builds the currently selected export payload (CSV or plain-text) from [uiState]. */
    fun buildCurrentExportContent(): String {
        val state = _uiState.value
        return formatResults(state.results, state.csvOutputEnabled)
    }

    /**
     * Writes the current export payload to `cacheDir/exports/bulk-actions-yyyyMMdd-HHmmss.{csv,txt}`
     * and returns a `FileProvider` share [Intent].
     */
    suspend fun createShareIntent(chooserTitle: String): Intent =
        fileStorage.createShareIntent(
            content = buildCurrentExportContent(),
            csv = _uiState.value.csvOutputEnabled,
            chooserTitle = chooserTitle,
        )

    /** Validates the currently loaded config. */
    fun validateConfig() {
        val configUri = _uiState.value.configUri ?: run {
            _uiState.value = _uiState.value.copy(
                validationMessage = ValidationMessage.Info(UiText.Res(R.string.bulk_validation_no_config))
            )
            return
        }

        viewModelScope.launch {
            val json = withContext(ioDispatcher) {
                fileStorage.readTextFromUri(Uri.parse(configUri)) ?: ""
            }
            val outcome = BulkConfigLoader.validateJson(json, fileStorage.filesDir)
            outcome.intermediateMessage?.let {
                _uiState.value = _uiState.value.copy(validationMessage = it)
            }
            _uiState.value = _uiState.value.copy(
                validationMessage = outcome.message,
                validatedOutputFile = outcome.validatedOutputFile,
            )
        }
    }

    /** Result of config validation. */
    sealed class ValidationMessage {
        abstract val message: UiText

        data class Info(override val message: UiText) : ValidationMessage()
        data class Success(override val message: UiText) : ValidationMessage()
        data class Error(override val message: UiText) : ValidationMessage()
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
                fileStorage.saveCsvPreference(enabled)
            }
        }
    }

    // ── .running-tasks marker file management ───────────────────────

    /** Creates the .running-tasks marker file in the app's private directory for [runId]. */
    private fun createRunningFile(runId: Long) {
        viewModelScope.launch(ioDispatcher) {
            synchronized(runningFileLock) {
                if (currentRunState?.runId != runId) return@launch
                fileStorage.writeRunningMarker()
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
                fileStorage.deleteRunningMarker()
            }
        }
    }

    /** Writes results via SAF to the given URI using the effective [BulkUiState.csvOutputEnabled]. */
    fun writeFileViaSAF(uri: Uri, results: List<BulkCommandResult>) {
        val csvEnabled = _uiState.value.csvOutputEnabled
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isFileWriting = true)
            val success = withContext(ioDispatcher) {
                fileStorage.writeToSafUri(uri, formatResults(results, csvEnabled))
            }
            _uiState.value = _uiState.value.copy(
                isFileWriting = false,
                outputFileWritten = success,
            )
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
        const val MIME_CSV = BulkReportFormatter.MIME_CSV
        const val MIME_TXT = BulkReportFormatter.MIME_TXT

        /**
         * Generates a timestamped export filename for SAF & Share
         * (e.g. `bulk-actions-20261220-203500.csv` or `.txt`).
         */
        fun generateExportFileName(
            csv: Boolean,
            nowMs: Long = System.currentTimeMillis(),
        ): String = BulkReportFormatter.generateExportFileName(csv, nowMs)

        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    container.managedPresetProvider
                    return BulkActionsViewModel(
                        repository = BulkActionsRepository(container.appContext, hostResolver = container.hostResolver),
                        fileStorage = AndroidBulkFileExporter(container.appContext),
                        managedConfigRepository = container.managedConfigRepository,
                        presetRepository = container.presetRepository,
                        settingsRepository = container.settingsRepository,
                        mdmAutoRunTracker = PendingMdmBulkAutoRunStore.tracker,
                    ) as T
                }
            }
    }
}
