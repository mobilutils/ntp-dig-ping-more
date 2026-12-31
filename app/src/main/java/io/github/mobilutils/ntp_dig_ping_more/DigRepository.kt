package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.xbill.DNS.AAAARecord
import org.xbill.DNS.ARecord
import org.xbill.DNS.CAARecord
import org.xbill.DNS.CNAMERecord
import org.xbill.DNS.DClass
import org.xbill.DNS.MXRecord
import org.xbill.DNS.Message
import org.xbill.DNS.NSRecord
import org.xbill.DNS.Name
import org.xbill.DNS.Rcode
import org.xbill.DNS.Record
import org.xbill.DNS.Resolver
import org.xbill.DNS.Section
import org.xbill.DNS.SimpleResolver
import org.xbill.DNS.TXTRecord
import org.xbill.DNS.Type
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.time.Duration

/**
 * Supported DNS resource record types selectable in the DIG tool, Presets, and Bulk Actions.
 */
enum class DigRecordType(val dnsJavaType: Int, val displayName: String) {
    A(Type.A, "A"),
    AAAA(Type.AAAA, "AAAA"),
    CNAME(Type.CNAME, "CNAME"),
    MX(Type.MX, "MX"),
    NS(Type.NS, "NS"),
    TXT(Type.TXT, "TXT"),
    CAA(Type.CAA, "CAA"),
    ANY(Type.ANY, "ANY");

    companion object {
        val DEFAULT_SELECTION: List<DigRecordType> = listOf(A, AAAA)

        fun parseOrNull(raw: String): DigRecordType? =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }

        fun canonicalOrder(types: Collection<DigRecordType>): List<DigRecordType> {
            val distinct = types.toSet()
            if (distinct.isEmpty()) return DEFAULT_SELECTION
            return entries.filter { it in distinct }
        }
    }
}

/**
 * Structured DNS answer record parsed directly from `org.xbill.DNS.Record` so UI screens
 * can group answers by type, highlight MX priority, and render CNAME chains without parsing
 * padded dig text.
 */
data class DigAnswerRecord(
    val name: String,          // owner name without trailing dot for display (unless root ".")
    val ttlSeconds: Long,
    val type: DigRecordType,
    val value: String,         // rdata value (for MX: target host; full "10 mail..." kept in rawValue)
    val mxPriority: Int? = null,
    val rawValue: String = value,
    val rawTypeName: String = type.displayName,
)

// ─────────────────────────────────────────────────────────────────────────────
// Result sealed hierarchy
// ─────────────────────────────────────────────────────────────────────────────

sealed class DigResult {
    /**
     * Successful DNS response.
     *
     * @param questionSection     Formatted question block (one or more `;name IN TYPE` lines).
     * @param records             Answer-section records formatted like real dig output,
     *                            e.g. `"pool.ntp.org.  300  IN  A  1.2.3.4"`
     * @param dnsServer           Server that was queried.
     * @param questionSections    Individual formatted question lines, one per queried record type.
     * @param queryTimeMs         Elapsed latency in milliseconds across `resolver.send(...)`.
     * @param answers             Structured DNS answer records in response order.
     * @param cnameChain          Ordered CNAME alias chain starting from the queried FQDN.
     * @param isMinimalAnyRfc8482 True when [DigRecordType.ANY] was queried and the server
     *                            returned an RFC 8482 HINFO / minimal (`<= 1`) answer.
     */
    data class Success(
        val questionSection: String,
        val records: List<String>,
        val dnsServer: String,
        val questionSections: List<String> = listOf(questionSection),
        val queryTimeMs: Long = 0L,
        val answers: List<DigAnswerRecord> = emptyList(),
        val cnameChain: List<DigAnswerRecord> = emptyList(),
        val isMinimalAnyRfc8482: Boolean = false,
    ) : DigResult()

    /** The domain exists (`NOERROR`), but returned 0 records for any requested type. */
    data class NoMatchingRecords(
        val fqdn: String,
        val queriedTypes: List<DigRecordType>,
        val dnsServer: String,
        val queryTimeMs: Long = 0L,
    ) : DigResult()

    /** The FQDN does not exist (Rcode.NXDOMAIN). */
    data class NxDomain(
        val fqdn: String,
        val dnsServer: String = "",
        val queryTimeMs: Long = 0L,
    ) : DigResult()

    /** The DNS server itself could not be reached. */
    data class DnsServerError(val detail: String) : DigResult()

    /** Device has no network. */
    object NoNetwork : DigResult()

    /** Any other failure. */
    data class Error(
        val message: String,
        val uiMessage: UiText? = null,
    ) : DigResult()
}

// ─────────────────────────────────────────────────────────────────────────────
// Repository
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Performs DNS queries for [fqdn] against [dnsServerHost] across one or more
 * [DigRecordType]s, returning full dig-style answer-section records (name, TTL, class, type, rdata).
 *
 * Uses **dnsjava** which works on all API levels and sends queries directly
 * to the specified server — no OS resolver involved.
 */
class DigRepository(
    private val resolverFactory: (String) -> Resolver = { host ->
        createDefaultResolver(host)
    },
) {

    companion object {
        private val TIMEOUT = Duration.ofSeconds(5)

        internal fun createDefaultResolver(host: String, timeout: Duration = TIMEOUT): Resolver {
            val spec = DnsServerSpec.parse(host)
            return if (spec != null) {
                SimpleResolver().apply {
                    setAddress(InetSocketAddress(spec.address, spec.port))
                    setTimeout(timeout)
                }
            } else {
                SimpleResolver(host).apply { setTimeout(timeout) }
            }
        }

        private fun formatTimeout(timeoutMs: Long): String =
            if (timeoutMs % 1_000L == 0L) "${timeoutMs / 1_000L}s" else "${timeoutMs}ms"
    }

    suspend fun resolve(dnsServerHost: String, fqdn: String): DigResult =
        resolve(dnsServerHost, fqdn, DigRecordType.DEFAULT_SELECTION, null)

    suspend fun resolve(
        dnsServerHost: String,
        fqdn: String,
        recordTypes: List<DigRecordType>,
    ): DigResult = resolve(dnsServerHost, fqdn, recordTypes, null)

    suspend fun resolve(
        dnsServerHost: String,
        fqdn: String,
        recordTypes: List<DigRecordType>,
        source: DnsServerSource?,
        timeoutMs: Long? = null,
    ): DigResult =
        withContext(Dispatchers.IO) {
            val effectiveTimeoutMs = (timeoutMs ?: TIMEOUT.toMillis()).coerceAtLeast(1L)
            val effectiveTimeoutLabel = formatTimeout(effectiveTimeoutMs)
            val fqdn = HostValidator.validateTargetHost(fqdn).getOrElse { err ->
                val msg = err.message ?: "Invalid FQDN"
                AppLogger.e(LogCategory.DNS, "DIG rejected invalid FQDN: $msg")
                return@withContext DigResult.Error(
                    message = msg,
                    uiMessage = (err as? HostValidationException)?.let(HostValidator::toUiText),
                )
            }
            val server = if (dnsServerHost.isBlank()) {
                "8.8.8.8"
            } else {
                HostValidator.validateDnsServerHost(dnsServerHost).getOrElse { err ->
                    val msg = err.message ?: "Invalid DNS server"
                    AppLogger.e(LogCategory.DNS, "DIG rejected invalid DNS server: $msg")
                    return@withContext DigResult.Error(
                        message = msg,
                        uiMessage = (err as? HostValidationException)?.let(HostValidator::toUiText),
                    )
                }
            }
            val parsedSpec = source?.let { DnsServerSpec.parse(server, it) }
            val sourceTag = parsedSpec?.formatFailureSource()
            val effectiveTypes = DigRecordType.canonicalOrder(recordTypes)
            try {
                val resolver = resolverFactory(server)
                resolver.setTimeout(Duration.ofMillis(effectiveTimeoutMs))

                // Check for cancellation before DNS processing
                ensureActive()

                // Ensure the FQDN is absolute (trailing dot)
                val name: Name = try {
                    val raw = if (fqdn.endsWith(".")) fqdn else "$fqdn."
                    Name.fromString(raw)
                } catch (e: Exception) {
                    return@withContext DigResult.Error("Invalid FQDN: $fqdn")
                }

                val questionSections = mutableListOf<String>()
                val collectedRecords = mutableListOf<Record>()
                val anyQueryRecords = mutableListOf<Record>()
                var totalQueryNs = 0L
                var sawNoError = false
                var sawNxDomain = false
                var lastFailureRcode: Int? = null

                for (recordType in effectiveTypes) {
                    ensureActive()
                    val questionRecord = Record.newRecord(name, recordType.dnsJavaType, DClass.IN)
                    val query = Message.newQuery(questionRecord)
                    val questionLine = ";${name}    IN    ${recordType.displayName}"
                    questionSections.add(questionLine)

                    ensureActive()
                    val sendStartNs = System.nanoTime()
                    val response: Message = resolver.send(query)
                    totalQueryNs += (System.nanoTime() - sendStartNs).coerceAtLeast(0L)
                    val rcode = response.header.rcode
                    when (rcode) {
                        Rcode.NXDOMAIN -> sawNxDomain = true
                        Rcode.NOERROR -> sawNoError = true
                        else -> lastFailureRcode = rcode
                    }

                    val answers = response.getSection(Section.ANSWER)
                    if (!answers.isNullOrEmpty()) {
                        collectedRecords.addAll(answers)
                        if (recordType == DigRecordType.ANY) {
                            anyQueryRecords.addAll(answers)
                        }
                    }
                }

                val queryTimeMs = (totalQueryNs / 1_000_000L).coerceAtLeast(0L)
                val allRecords = collectedRecords.distinctBy { it.toString() }
                if (allRecords.isEmpty()) {
                    val typeListStr = effectiveTypes.joinToString(",") { it.displayName }
                    if (sawNoError) {
                        AppLogger.i(LogCategory.DNS, "DIG $fqdn @$server [$typeListStr] -> NOERROR (0 records)")
                        return@withContext DigResult.NoMatchingRecords(
                            fqdn = fqdn,
                            queriedTypes = effectiveTypes,
                            dnsServer = server,
                            queryTimeMs = queryTimeMs,
                        )
                    }
                    if (sawNxDomain) {
                        AppLogger.w(LogCategory.DNS, "DIG $fqdn @$server [$typeListStr] -> NXDOMAIN")
                        return@withContext DigResult.NxDomain(
                            fqdn = fqdn,
                            dnsServer = server,
                            queryTimeMs = queryTimeMs,
                        )
                    }
                    lastFailureRcode?.let { errCode ->
                        val rcodeText = Rcode.string(errCode)
                        AppLogger.w(LogCategory.DNS, "DIG $fqdn @$server [$typeListStr] -> $rcodeText")
                        val detail = if (sourceTag != null) {
                            "DNS lookup for \"$fqdn\" via $sourceTag failed: server responded with $rcodeText"
                        } else {
                            "DNS server responded with $rcodeText"
                        }
                        return@withContext DigResult.DnsServerError(detail)
                    }
                    AppLogger.w(LogCategory.DNS, "DIG $fqdn @$server [$typeListStr] -> NXDOMAIN")
                    return@withContext DigResult.NxDomain(
                        fqdn = fqdn,
                        dnsServer = server,
                        queryTimeMs = queryTimeMs,
                    )
                }

                val structuredAnswers = allRecords.map(::toAnswerRecord)
                val cnameChain = buildCnameChain(fqdn, structuredAnswers)
                val queriedAny = DigRecordType.ANY in effectiveTypes
                val distinctAnyRecords = anyQueryRecords.distinctBy { it.toString() }
                val isMinimalAnyRfc8482 = queriedAny && (
                    distinctAnyRecords.size <= 1 ||
                        distinctAnyRecords.any { rec ->
                            rec.type == Type.HINFO ||
                                rec.rdataToString().contains("RFC8482", ignoreCase = true)
                        }
                    )

                val typeListStr = effectiveTypes.joinToString(",") { it.displayName }
                AppLogger.i(LogCategory.DNS, "DIG $fqdn @$server [$typeListStr] -> ${allRecords.size} record(s)")
                DigResult.Success(
                    questionSection = questionSections.joinToString("\n"),
                    records = formatRecords(allRecords),
                    dnsServer = server,
                    questionSections = questionSections,
                    queryTimeMs = queryTimeMs,
                    answers = structuredAnswers,
                    cnameChain = cnameChain,
                    isMinimalAnyRfc8482 = isMinimalAnyRfc8482,
                )

            } catch (e: UnknownHostException) {
                ensureActive()
                // The DNS *server* host itself can't be resolved
                AppLogger.e(LogCategory.DNS, "DIG $fqdn @$server unknown DNS server", throwable = e)
                val detail = if (sourceTag != null) {
                    "DNS lookup for \"$fqdn\" via $sourceTag failed: ${e.localizedMessage ?: e.message ?: "unknown host"}"
                } else {
                    "Cannot reach DNS server \"$dnsServerHost\": ${e.localizedMessage}"
                }
                DigResult.DnsServerError(detail)
            } catch (e: java.net.SocketTimeoutException) {
                ensureActive()
                AppLogger.w(LogCategory.DNS, "DIG $fqdn @$server timed out after $effectiveTimeoutLabel")
                val detail = if (sourceTag != null) {
                    "DNS lookup for \"$fqdn\" via $sourceTag failed: timed out after $effectiveTimeoutLabel"
                } else {
                    "DNS server \"$dnsServerHost\" did not respond within $effectiveTimeoutLabel"
                }
                DigResult.DnsServerError(detail)
            } catch (e: java.net.SocketException) {
                ensureActive()
                val msg = e.message ?: ""
                if (msg.contains("unreachable", ignoreCase = true) ||
                    msg.contains("connect failed", ignoreCase = true)
                ) {
                    AppLogger.w(LogCategory.DNS, "DIG $fqdn @$server no network: $msg")
                    DigResult.NoNetwork
                } else {
                    AppLogger.e(LogCategory.DNS, "DIG $fqdn @$server socket error: $msg", throwable = e)
                    val detail = if (sourceTag != null) {
                        "DNS lookup for \"$fqdn\" via $sourceTag failed: Socket error: $msg"
                    } else {
                        "Socket error: $msg"
                    }
                    DigResult.DnsServerError(detail)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                AppLogger.e(LogCategory.DNS, "DIG $fqdn @$server failed", throwable = e)
                DigResult.Error(e.localizedMessage ?: e.toString())
            }
        }

    // ── Structured answer mapping ─────────────────────────────────────────────

    private fun toAnswerRecord(record: Record): DigAnswerRecord {
        val ownerName = formatDisplayName(record.name.toString())
        val rawValue = record.rdataToString()
        val rawTypeName = Type.string(record.type)
        val digType = DigRecordType.entries
            .firstOrNull { it.dnsJavaType == record.type && it != DigRecordType.ANY }
            ?: DigRecordType.ANY

        val value: String
        var mxPriority: Int? = null
        when (record) {
            is MXRecord -> {
                mxPriority = record.priority
                value = formatDisplayName(record.target.toString())
            }
            is CNAMERecord -> value = formatDisplayName(record.target.toString())
            is NSRecord -> value = formatDisplayName(record.target.toString())
            is ARecord -> value = rawValue
            is AAAARecord -> value = rawValue
            is TXTRecord -> value = rawValue
            is CAARecord -> value = rawValue
            else -> value = rawValue
        }

        return DigAnswerRecord(
            name = ownerName,
            ttlSeconds = record.ttl,
            type = digType,
            value = value,
            mxPriority = mxPriority,
            rawValue = rawValue,
            rawTypeName = rawTypeName,
        )
    }

    private fun buildCnameChain(
        queriedFqdn: String,
        answers: List<DigAnswerRecord>,
    ): List<DigAnswerRecord> {
        val cnames = answers.filter { it.type == DigRecordType.CNAME }
        if (cnames.isEmpty()) return emptyList()

        val ordered = mutableListOf<DigAnswerRecord>()
        val usedIndices = mutableSetOf<Int>()
        var currentOwner = formatDisplayName(queriedFqdn)

        while (true) {
            val nextIdx = cnames.indices.firstOrNull { idx ->
                idx !in usedIndices && cnames[idx].name.equals(currentOwner, ignoreCase = true)
            } ?: break
            usedIndices.add(nextIdx)
            val hop = cnames[nextIdx]
            ordered.add(hop)
            currentOwner = hop.value
        }

        cnames.forEachIndexed { idx, rec ->
            if (idx !in usedIndices) {
                ordered.add(rec)
            }
        }
        return ordered
    }

    private fun formatDisplayName(raw: String): String =
        if (raw == ".") "." else raw.removeSuffix(".")

    // ── Formatting ────────────────────────────────────────────────────────────

    /**
     * Formats a list of dnsjava [Record]s as dig-style answer lines with
     * proper column alignment:
     *
     *   name (padded)   ttl (right-aligned)   IN   type (padded)   rdata
     *
     * The name column width is derived from the longest name in [records].
     */
    private fun formatRecords(records: List<Record>): List<String> {
        if (records.isEmpty()) return emptyList()

        // Compute column widths from the actual data
        val nameWidth = records.maxOf { it.name.toString().length }.coerceAtLeast(20)
        val ttlWidth  = records.maxOf { it.ttl.toString().length }.coerceAtLeast(5)
        val typeWidth = records.maxOf { Type.string(it.type).length }.coerceAtLeast(5)

        return records.map { record ->
            val name  = record.name.toString().padEnd(nameWidth)
            val ttl   = record.ttl.toString().padStart(ttlWidth)
            val type  = Type.string(record.type).padEnd(typeWidth)
            val rdata = record.rdataToString()
            "$name  $ttl  IN  $type  $rdata"
        }
    }
}
