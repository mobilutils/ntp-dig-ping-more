package io.github.mobilutils.ntp_dig_ping_more

import android.os.Environment
import org.json.JSONObject
import java.io.File
import java.util.Locale

// ────────────────────────────────────────────────────────────────────
// JSON parser
// ────────────────────────────────────────────────────────────────────

object BulkConfigParser {

    /** When true, skip file existence checks during parse (for unit tests). Default: false. */
    @Volatile
    internal var skipFileValidation: Boolean = false

    /**
     * Returns a fuzzy "Did you mean?" tool keyword suggestion for an unrecognized Bulk
     * command keyword (e.g. `portscan` -> `port-scan`, `traceroute` -> `tracert`).
     */
    fun suggestToolKeyword(rawKeyword: String): String? = didYouMeanHint(rawKeyword)

    /**
     * Parses a per-command timeout from the command string (`-m`/`--max-time` for `curl`,
     * `-t` for other commands). Returns the timeout in milliseconds, or null if not present.
     */
    fun extractCommandTimeout(cmd: String): Long? {
        val trimmed = cmd.trim()
        val firstWord = trimmed.split(Regex("\\s+")).firstOrNull()?.lowercase()
        if (firstWord == "curl") {
            return BulkCurlCommandParser.extractMaxTimeMs(trimmed)
        }
        val parts = trimmed.split(Regex("\\s+"))
        val tIdx = parts.lastIndexOf("-t")
        if (tIdx >= 0 && tIdx < parts.size - 1) {
            return parts[tIdx + 1].toLongOrNull()?.takeIf { it > 0 }?.let { it * 1000L }
        }
        return null
    }

    /**
     * Returns the outer coroutine `withTimeout` budget for [cmd].
     * For `curl`, adds a 1.5 s grace buffer so [CurlRepository] emits its own `curl: (28)`
     * timeout trace before the outer coroutine wrapper fires.
     */
    fun outerTimeoutWithGrace(cmd: String, commandTimeoutMs: Long): Long {
        val firstWord = cmd.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
        return if (firstWord == "curl") commandTimeoutMs + 1_500L else commandTimeoutMs
    }

    /**
     * Parses a JSON string into a [BulkConfig].
     *
     * Pass [filesDir] explicitly to expand leading `~/` paths into the app's private files
     * directory without storing any static `Context`.
     */
    @Throws(IllegalArgumentException::class)
    fun parse(json: String, filesDir: File? = null): BulkConfig {
        val root = try {
            JSONObject(json)
        } catch (e: org.json.JSONException) {
            throw IllegalArgumentException("Malformed JSON: ${e.message}", e)
        }

        val outputFile = runCatching {
            val path = root.optString("output-file", "")
            if (path.isNullOrBlank()) null
            else expandTilde(path, filesDir)
        }.getOrNull()

        val timeoutMs = runCatching {
            val seconds = root.optLong("timeout", 0L)
            if (seconds <= 0) null
            else seconds * 1000L
        }.getOrNull()

        val outputAsCsv = runCatching {
            resolveOutputAsCsv { key ->
                if (root.has(key)) root.optBoolean(key, false) else null
            }
        }.getOrDefault(false)

        val urlProxyPac = runCatching {
            val url = root.optString("url-proxypac", "")
            if (url.isNullOrBlank()) null else url.trim()
        }.getOrNull()

        val fileProxyPac = runCatching {
            val path = root.optString("file-proxypac", "")
            if (path.isNullOrBlank()) null else expandTilde(path.trim(), filesDir)
        }.getOrNull()

        // Mutual exclusion validation — throw if both are present
        if (!urlProxyPac.isNullOrBlank() && !fileProxyPac.isNullOrBlank()) {
            throw IllegalArgumentException(
                "Cannot specify both 'url-proxypac' and 'file-proxypac'. They are mutually exclusive."
            )
        }

        // Validate file-proxypac exists and is readable (parse-time validation, skippable in tests)
        if (!fileProxyPac.isNullOrBlank() && !skipFileValidation) {
            val file = File(fileProxyPac)
            if (!file.exists()) {
                throw IllegalArgumentException(
                    "file-proxypac file not found: $fileProxyPac. " +
                        "Ensure the file exists and is readable by the app."
                )
            }
            if (!file.canRead()) {
                throw IllegalArgumentException(
                    "file-proxypac is not readable: $fileProxyPac. " +
                        "The app cannot access /sdcard/Download/ directly. " +
                        "Solutions:\n" +
                        "   1. Move the .pac file to the app's private dir via ADB:\n" +
                        "     adb shell run-as io.github.mobilutils.ntp_dig_ping_more cp /sdcard/Download/factorized_proxy.pac files/\n" +
                        "     Then set \"file-proxypac\": \"files/factorized_proxy.pac\"\n" +
                        "   2. Use url-proxypac instead (HTTP/HTTPS URL).\n" +
                        "   3. When using the ADB script, it auto-copies /sdcard/ PAC files to the app's private dir."
                )
            }
        }

        val logProxy: Boolean? = if (root.has("log-proxy")) {
            runCatching { root.optBoolean("log-proxy", false) }.getOrNull()
        } else {
            null
        }

        val dnsServer: String? = if (root.has("dns-server") && !root.isNull("dns-server")) {
            val rawDns = root.optString("dns-server", "").trim()
            if (rawDns.isEmpty()) {
                null
            } else {
                if (DnsServerSpec.parse(rawDns, DnsServerSource.BULK_CONFIG) == null) {
                    throw IllegalArgumentException(
                        "Invalid 'dns-server' value: \"$rawDns\". Expected an IPv4 or IPv6 literal with optional :port (brackets required for IPv6 port)."
                    )
                }
                rawDns
            }
        } else {
            null
        }

        val runObj = root.optJSONObject("run")
            ?: throw IllegalArgumentException("Missing required 'run' object in configuration")

        val commands = mutableMapOf<String, String>()
        val keys = runObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = runObj.getString(key).trim()
            if (value.isNotBlank()) {
                val firstToken = value.split(Regex("\\s+"), limit = 2).firstOrNull().orEmpty()
                val canonical = firstToken.lowercase(Locale.US)
                if (canonical !in SUPPORTED_COMMANDS) {
                    val hint = suggestToolKeyword(firstToken)
                    val message = buildString {
                        append("Unknown command '$firstToken' in step '$key'.")
                        if (hint != null) {
                            append(" Did you mean '$hint'?")
                        } else {
                            append(" Supported commands: $SUPPORTED_COMMAND_LIST.")
                        }
                    }
                    throw IllegalArgumentException(message)
                }
                commands[key] = value
            }
        }

        return BulkConfig(outputFile, commands, timeoutMs, outputAsCsv, urlProxyPac, fileProxyPac, logProxy, dnsServer)
    }

    /**
     * Resolves the CSV output flag. Both spellings are accepted:
     * `output-as-csv` (documented, consistent with the other header keys) takes precedence,
     * `outputAsCsv` is kept as a backward-compatible alias. [readFlag] returns the boolean
     * value of a key (JSON `true` or the string `"true"`), or null when the key is absent.
     */
    internal fun resolveOutputAsCsv(readFlag: (String) -> Boolean?): Boolean =
        readFlag("output-as-csv") ?: readFlag("outputAsCsv") ?: false

    /** Expands `~` to the app's private files directory (no permissions needed on SDK 33+). */
    private fun expandTilde(path: String, filesDir: File?): String {
        if (!path.startsWith("~/")) return path
        val privateDir = filesDir?.absolutePath
            ?: Environment.getExternalStorageDirectory().absolutePath
        return "$privateDir${path.substring(1)}"
    }

    private val PROTECTED_APP_DIRS = setOf(
        "datastore",
        "shared_prefs",
        "databases",
        "code_cache",
        "no_backup",
    )

    private val PROTECTED_APP_FILES = setOf(
        "app-logs.log",
        "proxypac-logs.txt",
        ".running-tasks",
    )

    /**
     * Returns `true` if [file] resolves inside a protected app internal directory
     * (`datastore`, `shared_prefs`, `databases`, `code_cache`, `no_backup`) or targets
     * a protected internal state file (`app-logs.log`, `proxypac-logs.txt`, `.running-tasks`).
     */
    internal fun isProtectedOutputPath(file: File, filesDir: File? = null): Boolean {
        val canonical = runCatching { file.canonicalFile }.getOrElse { file.absoluteFile }
        val normalized = canonical.path.replace('\\', '/')
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        val fileName = segments.lastOrNull() ?: return true
        if (fileName in PROTECTED_APP_FILES) return true
        if (segments.dropLast(1).any { it in PROTECTED_APP_DIRS }) return true
        val appDataDir = runCatching {
            filesDir?.parentFile?.canonicalPath?.replace('\\', '/')
        }.getOrNull()
        if (appDataDir != null) {
            val filesDirPath = "$appDataDir/files"
            if (normalized.startsWith("$appDataDir/") && !normalized.startsWith("$filesDirPath/")) {
                return true
            }
        }
        return false
    }

    /**
     * Validates whether [rawPath] can be written to. If not, suggests a fallback path.
     *
     * Validates already-existing files non-destructively (`exists() && isFile && canWrite()`)
     * and blocks canonical path traversal into protected app directories.
     *
     * @return `OutputFileValid(path)` if writable, or `OutputFileInvalid(original, suggested)` if not.
     */
    fun validateOutputFile(rawPath: String, filesDir: File? = null): OutputFileValidationResult {
        val expanded = expandTilde(rawPath, filesDir)
        val targetFile = File(expanded)

        if (isProtectedOutputPath(targetFile, filesDir)) {
            return OutputFileValidationResult.Invalid(rawPath, suggestFallbackPath(rawPath, filesDir))
        }

        // If the target file already exists (e.g. re-running the same config), validate
        // non-destructively without calling createNewFile() or deleting the existing file.
        if (targetFile.exists()) {
            val canOverwrite = runCatching { targetFile.isFile && targetFile.canWrite() }.getOrDefault(false)
            return if (canOverwrite) {
                OutputFileValidationResult.Valid(expanded)
            } else {
                OutputFileValidationResult.Invalid(rawPath, suggestFallbackPath(rawPath, filesDir))
            }
        }

        // Try to create parent dirs and probe writability for a new file
        val parent = targetFile.parentFile
        val canCreateDirs = parent == null || parent.exists() || parent.mkdirs()
        if (!canCreateDirs) {
            return OutputFileValidationResult.Invalid(rawPath, suggestFallbackPath(rawPath, filesDir))
        }

        val canWrite = try {
            val created = targetFile.createNewFile()
            val writable = created && targetFile.canWrite()
            if (created) {
                runCatching { targetFile.delete() }
            }
            writable
        } catch (_: Exception) {
            false
        }

        return if (canWrite) {
            OutputFileValidationResult.Valid(expanded)
        } else {
            OutputFileValidationResult.Invalid(rawPath, suggestFallbackPath(rawPath, filesDir))
        }
    }

    /** Suggests a fallback writable path using the app's private directory. */
    private fun suggestFallbackPath(rawPath: String, filesDir: File?): String {
        val privateDir = filesDir?.absolutePath
            ?: Environment.getExternalStorageDirectory().absolutePath
        val bulkDir = "$privateDir/BulkActions"
        val rawName = rawPath.replace('\\', '/').substringAfterLast('/').trim()
        val safeName = if (rawName.isEmpty() || rawName == "." || rawName == ".." || rawName in PROTECTED_APP_FILES) {
            "bulk-output.txt"
        } else {
            rawName
        }
        return "$bulkDir/$safeName"
    }

    /** Result of output file validation. */
    sealed class OutputFileValidationResult {
        data class Valid(val path: String) : OutputFileValidationResult()
        data class Invalid(val originalPath: String, val suggestedPath: String) : OutputFileValidationResult()
    }
}
