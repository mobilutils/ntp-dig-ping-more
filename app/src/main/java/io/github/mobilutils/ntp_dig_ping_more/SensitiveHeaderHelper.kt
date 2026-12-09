package io.github.mobilutils.ntp_dig_ping_more

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Shared detector and masker for sensitive HTTP headers (`Authorization`, `Cookie`,
 * `X-Api-Key`, tokens, secrets, passwords, session/signature headers, etc.).
 *
 * Non-secret diagnostic headers (`Host`, `Accept`, `User-Agent`, `X-Probe`, ...)
 * are left readable so troubleshooting is never degraded.
 */
object SensitiveHeaderHelper {

    const val MASK = "••••••"
    const val JSON_MASK = "[REDACTED]"
    const val MASK_CHAR = '•'

    private val EXACT_SENSITIVE_NAMES = setOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "set-cookie",
        "x-api-key",
        "api-key",
    )

    private val SENSITIVE_KEYWORD_REGEX = Regex(
        pattern = "(auth|token|secret|key|pass|pwd|cookie|session|cred)",
        option = RegexOption.IGNORE_CASE,
    )

    private val SENSITIVE_SIG_REGEX = Regex(
        pattern = "(?:^|[-_])sig(?:nature)?(?:$|[-_])",
        option = RegexOption.IGNORE_CASE,
    )

    fun isSensitiveHeaderName(name: String): Boolean {
        val normalized = name.trim().lowercase(Locale.US)
        if (normalized.isEmpty()) return false
        return normalized in EXACT_SENSITIVE_NAMES ||
            SENSITIVE_KEYWORD_REGEX.containsMatchIn(normalized) ||
            SENSITIVE_SIG_REGEX.containsMatchIn(normalized)
    }

    /** Returns `true` if multi-line `Name: value` text contains at least one sensitive header with a value. */
    fun hasSensitiveHeader(rawHeaders: String): Boolean {
        if (rawHeaders.isBlank()) return false
        return rawHeaders.lineSequence().any { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) return@any false
            val name = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            value.isNotEmpty() && isSensitiveHeaderName(name)
        }
    }

    /** Masks sensitive header values in multi-line `Name: value` text with [mask]. */
    fun maskRawHeaders(rawHeaders: String, mask: String = MASK): String {
        if (rawHeaders.isEmpty()) return rawHeaders
        return rawHeaders.lines().joinToString("\n") { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) return@joinToString line
            val rawName = line.substring(0, colon)
            val rawValue = line.substring(colon + 1)
            if (rawValue.isBlank() || !isSensitiveHeaderName(rawName)) {
                line
            } else {
                val leadingSpaces = rawValue.takeWhile { it == ' ' || it == '\t' }
                val space = if (leadingSpaces.isNotEmpty()) leadingSpaces else " "
                "$rawName:$space$mask"
            }
        }
    }

    /**
     * Masks every non-whitespace value character of sensitive headers with [MASK_CHAR]
     * preserving exact string length (1:1) for Compose `VisualTransformation` (`OffsetMapping.Identity`).
     */
    fun maskRawHeadersInPlace(rawHeaders: String): String {
        if (rawHeaders.isEmpty()) return rawHeaders
        val out = StringBuilder(rawHeaders.length)
        var i = 0
        while (i < rawHeaders.length) {
            val lineEnd = rawHeaders.indexOf('\n', i).let { if (it < 0) rawHeaders.length else it }
            val line = rawHeaders.substring(i, lineEnd)
            val colon = line.indexOf(':')
            if (colon > 0 && isSensitiveHeaderName(line.substring(0, colon))) {
                out.append(line, 0, colon + 1)
                var j = colon + 1
                while (j < line.length && (line[j] == ' ' || line[j] == '\t')) {
                    out.append(line[j])
                    j++
                }
                while (j < line.length) {
                    val ch = line[j]
                    out.append(if (ch == '\r') ch else MASK_CHAR)
                    j++
                }
            } else {
                out.append(line)
            }
            if (lineEnd < rawHeaders.length) {
                out.append('\n')
            }
            i = lineEnd + 1
        }
        return out.toString()
    }

    /** Returns `true` if a `curl` command string contains at least one sensitive `-H` / `--header` value. */
    fun hasSensitiveHeaderInCurlCommand(cmd: String): Boolean =
        maskCurlCommand(cmd) != cmd

    /**
     * Masks sensitive `-H` / `--header` argument values inside a `curl` command string
     * while preserving all non-secret headers, flags, whitespace, and target URLs.
     */
    fun maskCurlCommand(cmd: String, mask: String = MASK): String {
        if (cmd.isBlank()) return cmd
        val tokens = tokenizeWithSpans(cmd) ?: return maskCurlCommandFallback(cmd, mask)
        if (tokens.isEmpty() || !tokens[0].value.equals("curl", ignoreCase = true)) {
            return cmd
        }

        val replacements = mutableListOf<Triple<Int, Int, String>>()
        var i = 1
        while (i < tokens.size) {
            val tok = tokens[i]
            when {
                tok.value == "-H" || tok.value == "--header" -> {
                    val next = tokens.getOrNull(i + 1)
                    if (next != null) {
                        maskHeaderSpec(next.value, mask)?.let { masked ->
                            replacements.add(Triple(next.start, next.end, "\"$masked\""))
                        }
                        i += 2
                        continue
                    }
                }
                tok.value.startsWith("--header=") -> {
                    val rawHeader = tok.value.substringAfter('=')
                    maskHeaderSpec(rawHeader, mask)?.let { masked ->
                        replacements.add(Triple(tok.start, tok.end, "--header=\"$masked\""))
                    }
                }
                tok.value.startsWith("-H") && tok.value.length > 2 -> {
                    val rawHeader = tok.value.substring(2)
                    maskHeaderSpec(rawHeader, mask)?.let { masked ->
                        replacements.add(Triple(tok.start, tok.end, "-H\"$masked\""))
                    }
                }
            }
            i++
        }

        if (replacements.isEmpty()) return cmd
        val sb = StringBuilder(cmd.length)
        var cursor = 0
        for ((start, end, replacement) in replacements) {
            sb.append(cmd, cursor, start)
            sb.append(replacement)
            cursor = end
        }
        sb.append(cmd, cursor, cmd.length)
        return sb.toString()
    }

    /**
     * Masks sensitive `curl -H` / `--header` arguments even when `curl` appears
     * mid-line in a log message (e.g. `"Running curl -H ..."`).
     */
    fun maskCurlCommandInText(text: String, mask: String = MASK): String {
        val match = Regex("""(?i)\bcurl\s+""").find(text) ?: return text
        val prefix = text.substring(0, match.range.first)
        val curlPart = text.substring(match.range.first)
        return prefix + maskCurlCommand(curlPart, mask)
    }

    /**
     * Redacts sensitive HTTP header values inside MDM JSON payloads (`bulk_actions_json`
     * and `presets_json`) for safe UI display, copy, and export.
     */
    fun redactJsonForMdmDisplay(key: String, rawValue: String): String = when (key) {
        "bulk_actions_json" -> redactBulkActionsJson(rawValue)
        "presets_json" -> redactPresetsJson(rawValue)
        else -> rawValue
    }

    internal fun redactBulkActionsJson(rawJson: String): String {
        return runCatching {
            val root = JSONObject(rawJson)
            val runObj = root.optJSONObject("run") ?: return rawJson
            val keys = runObj.keys()
            var changed = false
            while (keys.hasNext()) {
                val cmdKey = keys.next()
                val cmdVal = runObj.opt(cmdKey) as? String ?: continue
                val masked = maskCurlCommand(cmdVal, mask = JSON_MASK)
                if (masked != cmdVal) {
                    runObj.put(cmdKey, masked)
                    changed = true
                }
            }
            if (changed) root.toString() else rawJson
        }.getOrElse {
            maskCurlCommandFallback(rawJson, mask = JSON_MASK)
        }
    }

    internal fun redactPresetsJson(rawJson: String): String {
        if (rawJson.isBlank()) return rawJson
        return runCatching {
            val root = JSONObject(rawJson)
            val presetsObj = root.optJSONObject("presets") ?: return rawJson

            var totalPresets = 0
            var featureCount = 0
            var hasNonExportable = false
            val allKeys = presetsObj.keys()
            while (allKeys.hasNext()) {
                val key = allKeys.next()
                val arr = presetsObj.optJSONArray(key) ?: continue
                if (arr.length() > 0) {
                    featureCount++
                    totalPresets += arr.length()
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        if (!item.optBoolean("exportable", true)) {
                            hasNonExportable = true
                        }
                    }
                }
            }
            if (hasNonExportable) {
                return "[Redacted: contains non-exportable managed presets ($totalPresets preset(s) across $featureCount tool(s))]"
            }

            val curlArr = presetsObj.optJSONArray("curl") ?: return rawJson
            var changed = false
            for (i in 0 until curlArr.length()) {
                val item = curlArr.optJSONObject(i) ?: continue
                val headersObj = item.optJSONObject("headers")
                if (headersObj != null) {
                    val hKeys = headersObj.keys()
                    while (hKeys.hasNext()) {
                        val hName = hKeys.next()
                        val hVal = headersObj.opt(hName) as? String ?: continue
                        if (hVal.isNotBlank() && isSensitiveHeaderName(hName)) {
                            headersObj.put(hName, JSON_MASK)
                            changed = true
                        }
                    }
                }
                val headersArr = item.optJSONArray("headers")
                if (headersArr != null) {
                    val newArr = JSONArray()
                    var arrChanged = false
                    for (j in 0 until headersArr.length()) {
                        when (val rawEntry = headersArr.opt(j)) {
                            is String -> {
                                val masked = maskHeaderSpec(rawEntry, JSON_MASK)
                                if (masked != null) {
                                    newArr.put(masked)
                                    arrChanged = true
                                } else {
                                    newArr.put(rawEntry)
                                }
                            }
                            is JSONObject -> {
                                val hName = (rawEntry.opt("name") as? String).orEmpty()
                                val hVal = rawEntry.opt("value") as? String
                                if (hVal != null && hVal.isNotBlank() && isSensitiveHeaderName(hName)) {
                                    val copy = JSONObject(rawEntry.toString())
                                    copy.put("value", JSON_MASK)
                                    newArr.put(copy)
                                    arrChanged = true
                                } else {
                                    newArr.put(rawEntry)
                                }
                            }
                            else -> newArr.put(rawEntry)
                        }
                    }
                    if (arrChanged) {
                        item.put("headers", newArr)
                        changed = true
                    }
                }
                val headersRaw = item.opt("headersRaw") as? String
                if (headersRaw != null) {
                    val maskedRaw = maskRawHeaders(headersRaw, mask = JSON_MASK)
                    if (maskedRaw != headersRaw) {
                        item.put("headersRaw", maskedRaw)
                        changed = true
                    }
                }
            }
            if (changed) root.toString() else rawJson
        }.getOrElse {
            rawJson
        }
    }

    private fun maskHeaderSpec(rawHeader: String, mask: String = MASK): String? {
        val colon = rawHeader.indexOf(':')
        if (colon <= 0) return null
        val name = rawHeader.substring(0, colon).trim()
        val value = rawHeader.substring(colon + 1).trim()
        if (name.isEmpty() || value.isEmpty() || !isSensitiveHeaderName(name)) return null
        return "$name: $mask"
    }

    private fun maskCurlCommandFallback(cmd: String, mask: String = MASK): String {
        val regex = Regex("""(-H|--header)(?:\s+|=)(["'])([^"']+)\2""")
        return regex.replace(cmd) { match ->
            val flag = match.groupValues[1]
            val quote = match.groupValues[2]
            val body = match.groupValues[3]
            val masked = maskHeaderSpec(body, mask) ?: return@replace match.value
            val sep = if (match.value.contains("$flag=")) "=" else " "
            "$flag$sep$quote$masked$quote"
        }
    }

    private data class TokenSpan(
        val value: String,
        val start: Int,
        val end: Int,
    )

    private fun tokenizeWithSpans(input: String): List<TokenSpan>? {
        val tokens = mutableListOf<TokenSpan>()
        val current = StringBuilder()
        var inToken = false
        var tokenStart = -1
        var i = 0

        while (i < input.length) {
            val c = input[i]
            when {
                c.isWhitespace() -> {
                    if (inToken) {
                        tokens.add(TokenSpan(current.toString(), tokenStart, i))
                        current.clear()
                        inToken = false
                        tokenStart = -1
                    }
                    i++
                }
                c == '\'' -> {
                    if (!inToken) {
                        inToken = true
                        tokenStart = i
                    }
                    i++
                    var closed = false
                    while (i < input.length) {
                        if (input[i] == '\'') {
                            closed = true
                            i++
                            break
                        }
                        current.append(input[i])
                        i++
                    }
                    if (!closed) return null
                }
                c == '"' -> {
                    if (!inToken) {
                        inToken = true
                        tokenStart = i
                    }
                    i++
                    var closed = false
                    while (i < input.length) {
                        val q = input[i]
                        if (q == '"') {
                            closed = true
                            i++
                            break
                        }
                        if (q == '\\' && i + 1 < input.length) {
                            val next = input[i + 1]
                            if (next == '"' || next == '\\') {
                                current.append(next)
                                i += 2
                                continue
                            }
                        }
                        current.append(q)
                        i++
                    }
                    if (!closed) return null
                }
                else -> {
                    if (!inToken) {
                        inToken = true
                        tokenStart = i
                    }
                    current.append(c)
                    i++
                }
            }
        }
        if (inToken) {
            tokens.add(TokenSpan(current.toString(), tokenStart, input.length))
        }
        return tokens
    }
}
