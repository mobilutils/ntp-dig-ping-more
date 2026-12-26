package io.github.mobilutils.ntp_dig_ping_more

/**
 * Reason code explaining why a candidate target host or DNS server host was rejected.
 */
enum class HostValidationFailureReason {
    BLANK,
    LEADING_HYPHEN,
    CONTAINS_SLASH,
    CONTAINS_WHITESPACE_OR_CONTROL,
    INVALID_CHARACTERS,
}

/**
 * Thrown when a target hostname or IP literal fails [HostValidator] checks.
 */
class HostValidationException(
    val rawHost: String,
    val reason: HostValidationFailureReason,
    message: String = HostValidator.diagnosticMessage(rawHost, reason),
) : IllegalArgumentException(message)

/**
 * Centralized target-host validation shared across subprocess tools (`ping`, `ping6`, `tracert`),
 * socket/TLS tools (`CONNECT`, Curl, HTTPS Cert, NTP, DIG, Port Scanner), Presets, MDM pre-fills,
 * and Bulk Actions.
 *
 * Rejects:
 * - Blank inputs
 * - Leading `-` (prevents option/argument injection when passed to native binaries or CLI expanders)
 * - Any control characters (`U+0000`..`U+001F`, `U+007F`, Unicode `Cc`) anywhere in the raw input
 *   (including trailing `\r` / `\n` before space-trimming)
 * - Internal whitespace (ASCII or Unicode)
 * - Path separators (`/` and `\`)
 * - URI / shell / header metacharacters (`?`, `#`, `@`, quotes, `;`, `&`, `|`, `$`, `<`, `>`, `()`, `{}`)
 * - Brackets `[` / `]` unless wrapping a valid IPv6 literal (`[2001:db8::1]`, `[fe80::1%wlan0]`)
 * - Unbracketed `:` unless forming a valid IPv6 literal (`2001:db8::1`, `fe80::1%wlan0`)
 */
object HostValidator {

    private const val MAX_HOST_LENGTH = 255

    private val DISALLOWED_HOST_CHARS: Set<Char> = setOf(
        '?', '#', '@', '"', '\'', '`', ';', '&', '|', '$', '<', '>', '(', ')', '{', '}',
    )

    /**
     * Validates [rawHost] as a bare target hostname or IPv4/IPv6 literal (bracketed or unbracketed,
     * with optional `%zone` scope ID on IPv6 literals).
     *
     * Outer ASCII space characters (`' '`) are trimmed; any control character (`\r`, `\n`, `\t`,
     * NUL, etc.) anywhere in [rawHost] is rejected without silent stripping.
     */
    fun validateTargetHost(rawHost: String): Result<String> {
        // Check raw input BEFORE trimming so leading/trailing CR, LF, TAB, or NUL cannot slip through.
        if (rawHost.any { isControlChar(it) }) {
            return Result.failure(
                HostValidationException(rawHost, HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL)
            )
        }

        val trimmed = rawHost.trim { it == ' ' }
        if (trimmed.isEmpty()) {
            return Result.failure(
                HostValidationException(rawHost, HostValidationFailureReason.BLANK)
            )
        }

        if (trimmed.startsWith("-")) {
            return Result.failure(
                HostValidationException(trimmed, HostValidationFailureReason.LEADING_HYPHEN)
            )
        }

        if (trimmed.any { it.isWhitespace() || isControlChar(it) }) {
            return Result.failure(
                HostValidationException(trimmed, HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL)
            )
        }

        if (trimmed.contains('/') || trimmed.contains('\\')) {
            return Result.failure(
                HostValidationException(trimmed, HostValidationFailureReason.CONTAINS_SLASH)
            )
        }

        if (trimmed.length > MAX_HOST_LENGTH) {
            return Result.failure(
                HostValidationException(trimmed, HostValidationFailureReason.INVALID_CHARACTERS)
            )
        }

        if (trimmed.any { it in DISALLOWED_HOST_CHARS }) {
            return Result.failure(
                HostValidationException(trimmed, HostValidationFailureReason.INVALID_CHARACTERS)
            )
        }

        if (trimmed.contains('[') || trimmed.contains(']')) {
            val validBracketedIpv6 = trimmed.startsWith("[") &&
                trimmed.endsWith("]") &&
                trimmed.length > 2 &&
                DnsResolutionHelper.parseIpv6LiteralStrict(trimmed.substring(1, trimmed.length - 1)) != null
            if (!validBracketedIpv6) {
                return Result.failure(
                    HostValidationException(trimmed, HostValidationFailureReason.INVALID_CHARACTERS)
                )
            }
            return Result.success(trimmed)
        }

        if (trimmed.contains(':') && DnsResolutionHelper.parseIpv6LiteralStrict(trimmed) == null) {
            return Result.failure(
                HostValidationException(trimmed, HostValidationFailureReason.INVALID_CHARACTERS)
            )
        }

        return Result.success(trimmed)
    }

    /**
     * Validates an optional DIG DNS server specification, which may be either a valid
     * [DnsServerSpec] (`IP[:port]` or `[IPv6]:port`) or a bare target hostname / IP literal.
     */
    fun validateDnsServerHost(rawServer: String): Result<String> {
        if (rawServer.any { isControlChar(it) }) {
            return Result.failure(
                HostValidationException(rawServer, HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL)
            )
        }
        val trimmed = rawServer.trim { it == ' ' }
        if (trimmed.isEmpty()) {
            return Result.failure(
                HostValidationException(rawServer, HostValidationFailureReason.BLANK)
            )
        }
        if (DnsServerSpec.parse(trimmed) != null) {
            return Result.success(trimmed)
        }
        return validateTargetHost(trimmed)
    }

    /**
     * Returns the validated, space-trimmed host string or throws [HostValidationException].
     */
    fun requireValidTargetHost(rawHost: String): String =
        validateTargetHost(rawHost).getOrThrow()

    /**
     * Returns `true` when [rawHost] passes [validateTargetHost].
     */
    fun isValidTargetHost(rawHost: String): Boolean =
        validateTargetHost(rawHost).isSuccess

    /**
     * Returns `true` when [rawServer] passes [validateDnsServerHost].
     */
    fun isValidDnsServerHost(rawServer: String): Boolean =
        validateDnsServerHost(rawServer).isSuccess

    /**
     * Maps a [HostValidationException] to a localized [UiText] resource.
     */
    fun toUiText(exception: HostValidationException): UiText {
        val safeDisplay = sanitizeForDisplay(exception.rawHost)
        return when (exception.reason) {
            HostValidationFailureReason.BLANK ->
                UiText.Res(R.string.preset_error_host_required)
            HostValidationFailureReason.LEADING_HYPHEN ->
                UiText.Res(R.string.error_invalid_host_leading_hyphen, listOf(safeDisplay))
            HostValidationFailureReason.CONTAINS_SLASH,
            HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL,
            HostValidationFailureReason.INVALID_CHARACTERS ->
                UiText.Res(R.string.error_invalid_host_format, listOf(safeDisplay))
        }
    }

    /**
     * Formats a single-line diagnostic error message suitable for logs, exceptions, and Bulk reports.
     */
    fun diagnosticMessage(rawHost: String, reason: HostValidationFailureReason): String {
        val safe = sanitizeForDisplay(rawHost)
        return when (reason) {
            HostValidationFailureReason.BLANK ->
                "Target host must not be blank"
            HostValidationFailureReason.LEADING_HYPHEN ->
                "Invalid host '$safe': host must not start with '-'"
            HostValidationFailureReason.CONTAINS_SLASH ->
                "Invalid host '$safe': host must not contain path separators"
            HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL ->
                "Invalid host '$safe': host must not contain whitespace or control characters"
            HostValidationFailureReason.INVALID_CHARACTERS ->
                "Invalid host '$safe': host contains disallowed characters"
        }
    }

    internal fun isControlChar(ch: Char): Boolean =
        ch.code <= 0x1F || ch.code == 0x7F || ch.category == CharCategory.CONTROL

    /**
     * Escapes control characters and caps length so untrusted input never injects newlines into UI or logs.
     */
    internal fun sanitizeForDisplay(raw: String, maxLen: Int = 64): String {
        val trimmedSpaces = raw.trim { it == ' ' }
        val sb = StringBuilder(minOf(trimmedSpaces.length, maxLen))
        for (ch in trimmedSpaces) {
            if (sb.length >= maxLen) {
                sb.append("...")
                break
            }
            when {
                ch == '\r' -> sb.append("\\r")
                ch == '\n' -> sb.append("\\n")
                ch == '\t' -> sb.append("\\t")
                isControlChar(ch) -> sb.append(String.format("\\u%04x", ch.code))
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
