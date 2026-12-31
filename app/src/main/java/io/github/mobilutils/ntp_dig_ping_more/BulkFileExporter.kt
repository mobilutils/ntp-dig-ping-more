package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

/** Top-level DataStore instance for CSV output preference. */
private val Context.bulkActionsCsvDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "bulk_actions_csv")

/**
 * Abstraction over Bulk Actions file, SAF, `FileProvider`, DataStore, and `.running-tasks` I/O
 * so [BulkActionsViewModel] holds zero `Context` references.
 */
interface BulkFileStorage {
    val filesDir: File? get() = null
    val csvPreferenceFlow: Flow<Boolean> get() = emptyFlow()
    suspend fun saveCsvPreference(enabled: Boolean) {}
    suspend fun readTextFromUri(uri: Uri): String? = null
    suspend fun writeToSafUri(uri: Uri, content: String): Boolean = false
    suspend fun autoSaveOutput(outputPath: String, content: String): Boolean = false
    suspend fun createShareIntent(content: String, csv: Boolean, chooserTitle: String): Intent = Intent()
    fun writeRunningMarker() {}
    fun deleteRunningMarker() {}
}

/**
 * Android implementation of [BulkFileStorage] backed by an application [Context].
 */
class AndroidBulkFileExporter(
    context: Context,
) : BulkFileStorage {

    private val appContext: Context = context.applicationContext ?: context
    private val runningFile: File by lazy { File(appContext.filesDir, ".running-tasks") }
    private val csvDataStore: DataStore<Preferences> by lazy { appContext.bulkActionsCsvDataStore }

    override val filesDir: File
        get() = appContext.filesDir

    override val csvPreferenceFlow: Flow<Boolean>
        get() = csvDataStore.data
            .map { prefs -> prefs[CSV_OUTPUT_ENABLED_KEY] ?: false }
            .distinctUntilChanged()

    override suspend fun saveCsvPreference(enabled: Boolean) {
        runCatching {
            csvDataStore.edit { prefs ->
                prefs[CSV_OUTPUT_ENABLED_KEY] = enabled
            }
        }
    }

    override suspend fun readTextFromUri(uri: Uri): String? =
        appContext.contentResolver.openInputStream(uri)?.use {
            it.readBytes().decodeToString()
        }

    override suspend fun writeToSafUri(uri: Uri, content: String): Boolean = try {
        appContext.contentResolver.openOutputStream(uri)?.use { outputStream ->
            outputStream.write(content.toByteArray(Charsets.UTF_8))
            true
        } ?: false
    } catch (_: Exception) {
        false
    }

    override suspend fun autoSaveOutput(outputPath: String, content: String): Boolean = try {
        val wroteViaSaf = writeViaSafIfUri(outputPath, content)
        if (wroteViaSaf) {
            true
        } else {
            writeDirect(outputPath, content)
        }
    } catch (_: Exception) {
        false
    }

    override suspend fun createShareIntent(
        content: String,
        csv: Boolean,
        chooserTitle: String,
    ): Intent = withContext(Dispatchers.IO) {
        val fileName = BulkReportFormatter.generateExportFileName(csv)
        val exportDir = File(appContext.cacheDir, BulkReportFormatter.EXPORT_SUBDIR)
        exportDir.mkdirs()

        // Clean stale bulk export files only (preserve ntp-dig-ping-more-logs-* sharing this dir)
        exportDir.listFiles()?.forEach { old ->
            if (old.isFile && old.name != fileName && old.name.startsWith(BulkReportFormatter.EXPORT_FILE_PREFIX)) {
                runCatching { old.delete() }
            }
        }

        val exportFile = File(exportDir, fileName)
        exportFile.writeText(content, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            exportFile,
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = if (csv) BulkReportFormatter.MIME_CSV else BulkReportFormatter.MIME_TXT
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(sendIntent, chooserTitle)
    }

    override fun writeRunningMarker() {
        try {
            if (runningFile.parentFile?.exists() != true) {
                runningFile.parentFile?.mkdirs()
            }
            runningFile.createNewFile()
        } catch (_: Exception) {
            // Silently ignore — the file is just a marker
        }
    }

    override fun deleteRunningMarker() {
        try {
            runningFile.delete()
        } catch (_: Exception) {
            // Silently ignore
        }
    }

    /**
     * Attempt to write via SAF. Plain file paths (e.g. /sdcard/…) are not valid URI syntax,
     * so [Uri.parse] returns null and [openOutputStream] would NPE. Return false to fall
     * through to [writeDirect], which handles plain paths correctly.
     */
    private fun writeViaSafIfUri(path: String, content: String): Boolean {
        if (!path.contains("://")) return false
        val uri = Uri.parse(path) ?: return false
        if (uri.scheme.isNullOrBlank()) return false
        return try {
            appContext.contentResolver.openOutputStream(uri)?.use { outputStream ->
                outputStream.write(content.toByteArray(Charsets.UTF_8))
                true
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun writeDirect(path: String, content: String): Boolean = try {
        withContext(Dispatchers.IO) {
            val file = File(path)
            file.parentFile?.mkdirs()
            file.writeText(content, Charsets.UTF_8)
        }
        true
    } catch (_: Exception) {
        false
    }

    private companion object {
        val CSV_OUTPUT_ENABLED_KEY = booleanPreferencesKey("csv_output_enabled")
    }
}
