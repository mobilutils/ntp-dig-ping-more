package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.mobilutils.ntp_dig_ping_more.history.JsonHistoryStore
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** Top-level DataStore instance for HTTPS cert history – one per app process. */
private val Context.httpsCertHistoryDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "https_cert_history")

/** Validity status stored in a history entry. */
enum class CertHistoryStatus { VALID, EXPIRING_SOON, EXPIRED, UNTRUSTED, ERROR }

/** A single entry in the HTTPS cert lookup history. */
data class HttpsCertHistoryEntry(
    val timestamp: String,   // "yyyy/MM/dd HH:mm:ss"
    val host: String,
    val port: Int,
    val status: CertHistoryStatus,
    /** Short label: e.g. "valid · 47d", "expired", "RSA 2048". */
    val summary: String,
    val isProxyfied: Boolean = false,
    val isIpv6: Boolean = false,
    val forceIpv4: Boolean = false,
)

/**
 * Persists the HTTPS cert query history (up to [MAX_ENTRIES] entries) using
 * Preferences DataStore as JSON.
 *
 * Legacy pipe-delimited entries (`timestamp|host|port|status[|isProxyfied|isIpv6|forceIpv4]|summary`)
 * are read seamlessly and rewritten as JSON on the next [save].
 */
class HttpsCertHistoryStore(private val context: Context) {

    private val delegate = JsonHistoryStore(
        dataStore = context.httpsCertHistoryDataStore,
        key = KEY,
        maxEntries = MAX_ENTRIES,
        toJson = Companion::toJson,
        fromJson = Companion::fromJson,
        legacyLineParser = Companion::parseLegacyLine,
    )

    companion object {
        internal const val MAX_ENTRIES = 5
        private val KEY = stringPreferencesKey("https_cert_history")
        private const val FIELD_SEP = "|"

        internal fun toJson(entry: HttpsCertHistoryEntry): JSONObject =
            JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("host", entry.host)
                put("port", entry.port)
                put("status", entry.status.name)
                put("summary", entry.summary)
                put("isProxyfied", entry.isProxyfied)
                put("isIpv6", entry.isIpv6)
                put("forceIpv4", entry.forceIpv4)
            }

        internal fun fromJson(obj: JSONObject): HttpsCertHistoryEntry? {
            val status = runCatching {
                CertHistoryStatus.valueOf(obj.optString("status", ""))
            }.getOrDefault(CertHistoryStatus.ERROR)
            return HttpsCertHistoryEntry(
                timestamp = obj.optString("timestamp", ""),
                host = obj.optString("host", ""),
                port = obj.optInt("port", 443),
                status = status,
                summary = obj.optString("summary", ""),
                isProxyfied = obj.optBoolean("isProxyfied", false),
                isIpv6 = obj.optBoolean("isIpv6", false),
                forceIpv4 = obj.optBoolean("forceIpv4", false),
            )
        }

        internal fun parseLegacyLine(line: String): HttpsCertHistoryEntry? {
            val parts = line.split(FIELD_SEP)
            if (parts.size < 5) return null
            val status = runCatching {
                CertHistoryStatus.valueOf(parts[3])
            }.getOrDefault(CertHistoryStatus.ERROR)
            val p4Bool = parts.getOrNull(4)?.toBooleanStrictOrNull()
            val p5Bool = parts.getOrNull(5)?.toBooleanStrictOrNull()
            val p6Bool = parts.getOrNull(6)?.toBooleanStrictOrNull()
            val proxyfied = p4Bool ?: false
            val ipv6 = if (p4Bool != null) (p5Bool ?: false) else false
            val forceIpv4 = if (p4Bool != null && p5Bool != null) (p6Bool ?: false) else false
            val summary = when {
                p4Bool != null && p5Bool != null && p6Bool != null -> parts.drop(7).joinToString(FIELD_SEP)
                p4Bool != null && p5Bool != null -> parts.drop(6).joinToString(FIELD_SEP)
                p4Bool != null -> parts.drop(5).joinToString(FIELD_SEP)
                else -> parts.drop(4).joinToString(FIELD_SEP)
            }
            return HttpsCertHistoryEntry(
                timestamp = parts[0],
                host = parts[1],
                port = parts[2].toIntOrNull() ?: 443,
                status = status,
                summary = summary,
                isProxyfied = proxyfied,
                isIpv6 = ipv6,
                forceIpv4 = forceIpv4,
            )
        }
    }

    /** Emits the current history list (newest-first) whenever it changes on disk. */
    val historyFlow: Flow<List<HttpsCertHistoryEntry>> = delegate.historyFlow

    /** Persists [history] to disk, replacing whatever was there before. */
    suspend fun save(history: List<HttpsCertHistoryEntry>) = delegate.save(history)

    /** Clears all persisted history entries. */
    suspend fun clear() = delegate.clear()
}
