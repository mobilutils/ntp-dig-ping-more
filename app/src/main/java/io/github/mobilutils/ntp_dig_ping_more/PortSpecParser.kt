package io.github.mobilutils.ntp_dig_ping_more

/**
 * Shared parser and validator for port list / range specifications such as:
 * - `"80"`
 * - `"22, 80, 443"`
 * - `"8000-8100"`
 * - `"22, 80, 443, 8000-8100"`
 *
 * Preserves user-specified port order while deduplicating overlapping ports/ranges.
 */
sealed class PortSpecParseResult {
    data class Valid(
        val ports: List<Int>,
        val canonicalSpec: String,
    ) : PortSpecParseResult()

    data class Invalid(
        val error: PortSpecError,
    ) : PortSpecParseResult()
}

sealed class PortSpecError {
    data object Empty : PortSpecError()
    data class EmptySegment(val spec: String) : PortSpecError()
    data class InvalidToken(val token: String) : PortSpecError()
    data class PortOutOfRange(val port: Int) : PortSpecError()
    data class ReversedRange(val start: Int, val end: Int) : PortSpecError()

    fun toDiagnosticMessage(): String = when (this) {
        Empty -> "Empty port specification"
        is EmptySegment -> "Empty segment in port list: '$spec'"
        is InvalidToken -> "Invalid port or range: '$token'"
        is PortOutOfRange -> "Port $port out of range (must be 1-65535)"
        is ReversedRange -> "Invalid range $start-$end (start port must be <= end port)"
    }
}

object PortSpecParser {

    const val MIN_PORT = 1
    const val MAX_PORT = 65535

    fun parse(raw: String): PortSpecParseResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return PortSpecParseResult.Invalid(PortSpecError.Empty)
        }

        val rawSegments = trimmed.split(",")
        val seen = BooleanArray(MAX_PORT + 1)
        val ports = ArrayList<Int>()
        val canonicalSegments = ArrayList<String>(rawSegments.size)

        for (rawSegment in rawSegments) {
            val segment = rawSegment.trim()
            if (segment.isEmpty()) {
                return PortSpecParseResult.Invalid(PortSpecError.EmptySegment(trimmed))
            }

            if (segment.contains('-')) {
                val bounds = segment.split('-')
                if (bounds.size != 2) {
                    return PortSpecParseResult.Invalid(PortSpecError.InvalidToken(segment))
                }
                val startStr = bounds[0].trim()
                val endStr = bounds[1].trim()
                if (!isAsciiDigits(startStr) || !isAsciiDigits(endStr)) {
                    return PortSpecParseResult.Invalid(PortSpecError.InvalidToken(segment))
                }
                val start = startStr.toIntOrNull()
                    ?: return PortSpecParseResult.Invalid(PortSpecError.InvalidToken(segment))
                val end = endStr.toIntOrNull()
                    ?: return PortSpecParseResult.Invalid(PortSpecError.InvalidToken(segment))

                if (start !in MIN_PORT..MAX_PORT) {
                    return PortSpecParseResult.Invalid(PortSpecError.PortOutOfRange(start))
                }
                if (end !in MIN_PORT..MAX_PORT) {
                    return PortSpecParseResult.Invalid(PortSpecError.PortOutOfRange(end))
                }
                if (start > end) {
                    return PortSpecParseResult.Invalid(PortSpecError.ReversedRange(start, end))
                }

                for (p in start..end) {
                    if (!seen[p]) {
                        seen[p] = true
                        ports.add(p)
                    }
                }
                canonicalSegments.add(if (start == end) "$start" else "$start-$end")
            } else {
                if (!isAsciiDigits(segment)) {
                    return PortSpecParseResult.Invalid(PortSpecError.InvalidToken(segment))
                }
                val port = segment.toIntOrNull()
                    ?: return PortSpecParseResult.Invalid(PortSpecError.InvalidToken(segment))
                if (port !in MIN_PORT..MAX_PORT) {
                    return PortSpecParseResult.Invalid(PortSpecError.PortOutOfRange(port))
                }
                if (!seen[port]) {
                    seen[port] = true
                    ports.add(port)
                }
                canonicalSegments.add("$port")
            }
        }

        return PortSpecParseResult.Valid(
            ports = ports,
            canonicalSpec = canonicalSegments.joinToString(","),
        )
    }

    private fun isAsciiDigits(value: String): Boolean =
        value.isNotEmpty() && value.all { it in '0'..'9' }
}
