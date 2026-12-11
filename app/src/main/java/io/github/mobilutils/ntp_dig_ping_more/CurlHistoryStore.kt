package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

/** Top-level DataStore instance for Curl history – one per app process. */
private val Context.curlHistoryDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "curl_history")

/** A single entry in the Curl run history. */
data class CurlHistoryEntry(
    val timestamp: String,
    val target: String,
    val https: Boolean,
    val verbose: Boolean,
    val head: Boolean,
    val include: Boolean,
    val followRedirects: Boolean,
    val insecure: Boolean,
    val timing: Boolean,
    val compressed: Boolean,
    val headersRaw: String,
    val userAgent: String,
    val statusLabel: String,
    val proxyUsed: Boolean = false,
    val isIpv6: Boolean = false,
    val resolveOption: Boolean = false,
    val resolveRules: List<String> = emptyList(),
    val forceIpv4: Boolean = false,
) {
    /** Returns true when target, option flags, Advanced fields, and IPv6/IPv4/Proxy mode match [other]. */
    fun hasSameParameters(other: CurlHistoryEntry): Boolean =
        target == other.target &&
            https == other.https &&
            verbose == other.verbose &&
            head == other.head &&
            include == other.include &&
            followRedirects == other.followRedirects &&
            insecure == other.insecure &&
            timing == other.timing &&
            compressed == other.compressed &&
            headersRaw == other.headersRaw &&
            userAgent == other.userAgent &&
            proxyUsed == other.proxyUsed &&
            isIpv6 == other.isIpv6 &&
            forceIpv4 == other.forceIpv4 &&
            resolveOption == other.resolveOption &&
            resolveRules == other.resolveRules
}

/**
 * Persists the Curl run history (up to [MAX_ENTRIES] entries) using
 * Preferences DataStore and `org.json` serialisation.
 */
class CurlHistoryStore(private val context: Context) {

    companion object {
        const val MAX_ENTRIES = 5
        private val KEY = stringPreferencesKey("curl_history_json")

        internal fun serialise(entries: List<CurlHistoryEntry>): String {
            val array = JSONArray()
            entries.take(MAX_ENTRIES).forEach { e ->
                val obj = JSONObject().apply {
                    put("timestamp", e.timestamp)
                    put("target", e.target)
                    put("https", e.https)
                    put("verbose", e.verbose)
                    put("head", e.head)
                    put("include", e.include)
                    put("followRedirects", e.followRedirects)
                    put("insecure", e.insecure)
                    put("timing", e.timing)
                    put("compressed", e.compressed)
                    put("headersRaw", e.headersRaw)
                    put("userAgent", e.userAgent)
                    put("statusLabel", e.statusLabel)
                    put("proxyUsed", e.proxyUsed)
                    put("isIpv6", e.isIpv6)
                    if (e.forceIpv4) {
                        put("forceIpv4", true)
                    }
                    if (e.resolveOption) {
                        put("resolveOption", true)
                    }
                    if (e.resolveRules.isNotEmpty()) {
                        put("resolveRules", JSONArray(e.resolveRules))
                    }
                }
                array.put(obj)
            }
            return array.toString()
        }

        internal fun deserialise(raw: String): List<CurlHistoryEntry> {
            if (raw.isBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                val out = mutableListOf<CurlHistoryEntry>()
                for (i in 0 until minOf(array.length(), MAX_ENTRIES)) {
                    val obj = array.optJSONObject(i) ?: continue
                    val target = obj.optString("target", "")
                    if (target.isBlank()) continue
                    val resolveArr = obj.optJSONArray("resolveRules")
                    val resolveRules = buildList {
                        if (resolveArr != null) {
                            for (j in 0 until resolveArr.length()) {
                                val spec = resolveArr.optString(j, "").trim()
                                if (spec.isNotEmpty()) add(spec)
                            }
                        }
                    }
                    out.add(
                        CurlHistoryEntry(
                            timestamp = obj.optString("timestamp", ""),
                            target = target,
                            https = obj.optBoolean("https", true),
                            verbose = obj.optBoolean("verbose", false),
                            head = obj.optBoolean("head", false),
                            include = obj.optBoolean("include", false),
                            followRedirects = obj.optBoolean("followRedirects", false),
                            insecure = obj.optBoolean("insecure", false),
                            timing = obj.optBoolean("timing", false),
                            compressed = obj.optBoolean("compressed", false),
                            headersRaw = obj.optString("headersRaw", ""),
                            userAgent = obj.optString("userAgent", ""),
                            statusLabel = obj.optString("statusLabel", ""),
                            proxyUsed = obj.optBoolean("proxyUsed", false),
                            isIpv6 = obj.optBoolean("isIpv6", false),
                            resolveOption = obj.optBoolean("resolveOption", false),
                            resolveRules = resolveRules,
                            forceIpv4 = obj.optBoolean("forceIpv4", false),
                        )
                    )
                }
                out
            }.getOrDefault(emptyList())
        }
    }

    /** Emits the current history list (newest-first) whenever it changes on disk. */
    val historyFlow: Flow<List<CurlHistoryEntry>> =
        context.curlHistoryDataStore.data.map { prefs ->
            prefs[KEY]?.let { deserialise(it) } ?: emptyList()
        }

    /** Persists [history] to disk, replacing whatever was there before. */
    suspend fun save(history: List<CurlHistoryEntry>) {
        context.curlHistoryDataStore.edit { prefs ->
            prefs[KEY] = serialise(history)
        }
    }
}
