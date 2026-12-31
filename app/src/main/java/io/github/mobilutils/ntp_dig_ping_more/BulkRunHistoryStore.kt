package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.mobilutils.ntp_dig_ping_more.history.JsonHistoryStore
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Top-level DataStore instance for Bulk Actions run history – one per app process. */
private val Context.bulkRunHistoryDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "bulk_run_history")

/** Compact outcome recorded per step inside a [BulkRunHistoryEntry]. */
enum class BulkStepOutcome(val severityRank: Int) {
    SUCCESS(0),
    WARNING(1),
    CLOSED(2),
    ERROR(2),
    TIMEOUT(2),
    CANCELLED(3),
}

/** Snapshot of a single executed step in a Bulk Actions run (with masked command). */
data class BulkStepSnapshot(
    val key: String,
    val toolKeyword: String,
    val maskedCommand: String,
    val status: BulkStepOutcome,
    val durationMs: Long,
    val summary: String,
)

/** Summary entry persisted for each completed Bulk Actions run (up to [BulkRunHistoryStore.MAX_ENTRIES]). */
data class BulkRunHistoryEntry(
    val timestamp: String,         // "yyyy/MM/dd HH:mm:ss"
    val configHash: String,        // deterministic SHA-256 hex digest of normalized step keys+commands
    val sourceLabel: String,       // filename, workflow name, "Pasted JSON", or "MDM"
    val passedCount: Int,
    val warningCount: Int,
    val failedCount: Int,
    val cancelledCount: Int,
    val totalDurationMs: Long,
    val steps: List<BulkStepSnapshot>,
)

/** Cross-run comparison delta keyed by [BulkStepSnapshot.key]. */
data class BulkRunDelta(
    val fixedKeys: List<String>,
    val regressedKeys: List<String>,
    val unchangedKeys: List<String>,
    val addedKeys: List<String>,
)

/**
 * Pure calculator comparing a current run's steps against a previous [BulkRunHistoryEntry].
 *
 * Uses severity rank ordering: `SUCCESS (0) < WARNING (1) < CLOSED/ERROR/TIMEOUT (2) < CANCELLED (3)`.
 */
object BulkRunDeltaCalculator {
    fun compare(
        previous: BulkRunHistoryEntry,
        currentSteps: List<BulkStepSnapshot>,
    ): BulkRunDelta {
        val previousByKey = previous.steps.associateBy { it.key }
        val fixed = mutableListOf<String>()
        val regressed = mutableListOf<String>()
        val unchanged = mutableListOf<String>()
        val added = mutableListOf<String>()

        for (step in currentSteps) {
            val prev = previousByKey[step.key]
            if (prev == null) {
                added.add(step.key)
            } else {
                val prevRank = prev.status.severityRank
                val currRank = step.status.severityRank
                when {
                    currRank < prevRank -> fixed.add(step.key)
                    currRank > prevRank -> regressed.add(step.key)
                    else -> unchanged.add(step.key)
                }
            }
        }

        return BulkRunDelta(
            fixedKeys = fixed,
            regressedKeys = regressed,
            unchangedKeys = unchanged,
            addedKeys = added,
        )
    }
}

/**
 * Persists the last [MAX_ENTRIES] Bulk Actions run summaries in Preferences DataStore as JSON.
 *
 * Secret scrubbing at rest (GHSA-pgp5-fq5j-46v4): every step's `maskedCommand` is passed through
 * [SensitiveHeaderHelper.maskCurlCommand] both on write ([toJson]) and on read ([fromJson]),
 * and any legacy/tampered payload containing unmasked sensitive headers triggers an in-place
 * rewrite via [JsonHistoryStore]'s `needsRewriteOnRead`.
 */
class BulkRunHistoryStore internal constructor(
    dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.bulkRunHistoryDataStore)

    private val delegate = JsonHistoryStore(
        dataStore = dataStore,
        key = KEY,
        maxEntries = MAX_ENTRIES,
        toJson = Companion::toJson,
        fromJson = Companion::fromJson,
        legacyLineParser = null,
        needsRewriteOnRead = Companion::hasUnmaskedSensitiveHeaders,
    )

    companion object {
        const val MAX_ENTRIES = 5
        private val KEY = stringPreferencesKey("bulk_run_history")

        /** Computes a deterministic SHA-256 hex digest of normalized `(key, command)` pairs. */
        fun computeConfigHash(steps: List<Pair<String, String>>): String {
            val normalized = steps
                .map { (key, cmd) ->
                    val masked = SensitiveHeaderHelper.maskCurlCommand(cmd.trim())
                        .replace(Regex("\\s+"), " ")
                    "${key.trim()}=$masked"
                }
                .sorted()
                .joinToString("\n")
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        internal fun hasUnmaskedSensitiveHeaders(raw: String): Boolean {
            if (raw.isBlank()) return false
            return runCatching {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val entryObj = array.optJSONObject(i) ?: continue
                    val stepsArr = entryObj.optJSONArray("steps") ?: continue
                    for (j in 0 until stepsArr.length()) {
                        val stepObj = stepsArr.optJSONObject(j) ?: continue
                        val cmd = stepObj.optString("maskedCommand", "")
                        if (SensitiveHeaderHelper.maskCurlCommand(cmd) != cmd) {
                            return true
                        }
                    }
                }
                false
            }.getOrDefault(false)
        }

        internal fun toJson(entry: BulkRunHistoryEntry): JSONObject =
            JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("configHash", entry.configHash)
                put("sourceLabel", entry.sourceLabel)
                put("passedCount", entry.passedCount)
                put("warningCount", entry.warningCount)
                put("failedCount", entry.failedCount)
                put("cancelledCount", entry.cancelledCount)
                put("totalDurationMs", entry.totalDurationMs)
                put(
                    "steps",
                    JSONArray().apply {
                        entry.steps.forEach { step ->
                            put(
                                JSONObject().apply {
                                    put("key", step.key)
                                    put("toolKeyword", step.toolKeyword)
                                    put("maskedCommand", SensitiveHeaderHelper.maskCurlCommand(step.maskedCommand))
                                    put("status", step.status.name)
                                    put("durationMs", step.durationMs)
                                    put("summary", step.summary)
                                },
                            )
                        }
                    },
                )
            }

        internal fun fromJson(obj: JSONObject): BulkRunHistoryEntry? {
            val timestamp = obj.optString("timestamp", "")
            val stepsArr = obj.optJSONArray("steps")
            val steps = buildList {
                if (stepsArr != null) {
                    for (i in 0 until stepsArr.length()) {
                        val s = stepsArr.optJSONObject(i) ?: continue
                        val key = s.optString("key", "")
                        if (key.isBlank()) continue
                        val status = runCatching {
                            BulkStepOutcome.valueOf(s.optString("status", ""))
                        }.getOrDefault(BulkStepOutcome.ERROR)
                        add(
                            BulkStepSnapshot(
                                key = key,
                                toolKeyword = s.optString("toolKeyword", ""),
                                maskedCommand = SensitiveHeaderHelper.maskCurlCommand(
                                    s.optString("maskedCommand", ""),
                                ),
                                status = status,
                                durationMs = s.optLong("durationMs", 0L).coerceAtLeast(0L),
                                summary = s.optString("summary", ""),
                            ),
                        )
                    }
                }
            }
            if (timestamp.isBlank() && steps.isEmpty()) return null
            return BulkRunHistoryEntry(
                timestamp = timestamp,
                configHash = obj.optString("configHash", ""),
                sourceLabel = obj.optString("sourceLabel", ""),
                passedCount = obj.optInt("passedCount", 0).coerceAtLeast(0),
                warningCount = obj.optInt("warningCount", 0).coerceAtLeast(0),
                failedCount = obj.optInt("failedCount", 0).coerceAtLeast(0),
                cancelledCount = obj.optInt("cancelledCount", 0).coerceAtLeast(0),
                totalDurationMs = obj.optLong("totalDurationMs", 0L).coerceAtLeast(0L),
                steps = steps,
            )
        }

        internal fun serialise(entries: List<BulkRunHistoryEntry>): String =
            JsonHistoryStore.encodeJsonList(entries, MAX_ENTRIES, ::toJson)

        internal fun deserialise(raw: String): List<BulkRunHistoryEntry> =
            JsonHistoryStore.decodeRawEntries(raw, MAX_ENTRIES, ::fromJson)
    }

    /** Emits the current bulk run history (newest-first) whenever it changes on disk. */
    val historyFlow: Flow<List<BulkRunHistoryEntry>> = delegate.historyFlow

    /** Persists [history] to disk, replacing whatever was there before. */
    suspend fun save(history: List<BulkRunHistoryEntry>) = delegate.save(history)

    /** Prepends [entry] (deduplicating matching timestamp + configHash) and caps at [MAX_ENTRIES]. */
    suspend fun record(entry: BulkRunHistoryEntry) = delegate.record(entry) { existing, incoming ->
        existing.timestamp == incoming.timestamp && existing.configHash == incoming.configHash
    }

    /** Clears all persisted bulk run history entries. */
    suspend fun clear() = delegate.clear()
}
