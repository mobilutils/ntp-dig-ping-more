package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xbill.DNS.ARecord
import org.xbill.DNS.AAAARecord
import org.xbill.DNS.CAARecord
import org.xbill.DNS.CNAMERecord
import org.xbill.DNS.DClass
import org.xbill.DNS.HINFORecord
import org.xbill.DNS.Header
import org.xbill.DNS.MXRecord
import org.xbill.DNS.Message
import org.xbill.DNS.NSRecord
import org.xbill.DNS.Name
import org.xbill.DNS.Rcode
import org.xbill.DNS.Record
import org.xbill.DNS.Resolver
import org.xbill.DNS.ResolverListener
import org.xbill.DNS.Section
import org.xbill.DNS.TXTRecord
import org.xbill.DNS.Type
import java.net.InetAddress
import java.time.Duration

/**
 * Offline unit tests for [DigRepository] multi-record-type resolution (`A`, `AAAA`, `CNAME`,
 * `MX`, `NS`, `TXT`, `CAA`, `ANY`) and `NOERROR` NODATA vs `Rcode.NXDOMAIN` distinction.
 */
class DigRecordTypesRepositoryTest {

    private class FakeResolver(
        private val responder: (name: Name, type: Int) -> Pair<Int, List<Record>>,
    ) : Resolver {
        override fun setPort(port: Int) = Unit
        override fun setTCP(flag: Boolean) = Unit
        override fun setIgnoreTruncation(flag: Boolean) = Unit
        override fun setEDNS(level: Int) = Unit
        override fun setEDNS(level: Int, payloadSize: Int, flags: Int, options: List<org.xbill.DNS.EDNSOption>?) = Unit
        override fun setTSIGKey(key: org.xbill.DNS.TSIG?) = Unit
        override fun setTimeout(timeout: Duration?) = Unit

        override fun send(query: Message): Message {
            val question = query.question
            val (rcode, answers) = responder(question.name, question.type)
            return Message(query.header.id).apply {
                header.rcode = rcode
                header.setFlag(Header.LENGTH.toInt().let { 0 })
                addRecord(question, Section.QUESTION)
                answers.forEach { addRecord(it, Section.ANSWER) }
            }
        }

        override fun sendAsync(query: Message, listener: ResolverListener): Any {
            throw UnsupportedOperationException("Not used in tests")
        }
    }

    @Test
    fun `resolve supports all 8 record types and builds per-type questionSections`() = runTest {
        val domain = Name.fromString("example.com.")
        val resolver = FakeResolver { name, type ->
            val records: List<Record> = when (type) {
                Type.A -> listOf(ARecord(name, DClass.IN, 300, InetAddress.getByName("93.184.216.34")))
                Type.AAAA -> listOf(AAAARecord(name, DClass.IN, 300, InetAddress.getByName("2606:2800:220:1::1")))
                Type.CNAME -> listOf(CNAMERecord(name, DClass.IN, 300, Name.fromString("alias.example.net.")))
                Type.MX -> listOf(MXRecord(name, DClass.IN, 300, 10, Name.fromString("mail.example.com.")))
                Type.NS -> listOf(NSRecord(name, DClass.IN, 300, Name.fromString("ns1.example.com.")))
                Type.TXT -> listOf(TXTRecord(name, DClass.IN, 300, "v=spf1 -all"))
                Type.CAA -> listOf(CAARecord(name, DClass.IN, 300, 0, "issue", "letsencrypt.org"))
                Type.ANY -> listOf(TXTRecord(name, DClass.IN, 3789, "RFC8482"))
                else -> emptyList()
            }
            Rcode.NOERROR to records
        }

        val repo = DigRepository(resolverFactory = { resolver })
        val result = repo.resolve("1.1.1.1", "example.com", DigRecordType.entries)

        assertTrue(result is DigResult.Success)
        val success = result as DigResult.Success
        assertEquals(8, success.questionSections.size)
        assertEquals(";example.com.    IN    ANY", success.questionSections.last())
        assertTrue(success.records.any { it.contains("  IN  A     ") && it.contains("93.184.216.34") })
        assertTrue(success.records.any { it.contains("AAAA") })
        assertTrue(success.records.any { it.contains("CNAME") })
        assertTrue(success.records.any { it.contains("MX") })
        assertTrue(success.records.any { it.contains("NS") })
        assertTrue(success.records.any { it.contains("TXT") })
        assertTrue(success.records.any { it.contains("CAA") })
        assertTrue(success.records.any { it.contains("RFC8482") })
        assertEquals(domain.toString(), "example.com.")
    }

    @Test
    fun `resolve distinguishes NOERROR NODATA from real Rcode NXDOMAIN`() = runTest {
        val nodataResolver = FakeResolver { _, _ -> Rcode.NOERROR to emptyList() }
        val nodataRepo = DigRepository(resolverFactory = { nodataResolver })
        val nodataResult = nodataRepo.resolve(
            dnsServerHost = "8.8.8.8",
            fqdn = "example.com",
            recordTypes = listOf(DigRecordType.CAA, DigRecordType.MX),
        )
        assertTrue("Expected NoMatchingRecords but got $nodataResult", nodataResult is DigResult.NoMatchingRecords)
        val noMatch = nodataResult as DigResult.NoMatchingRecords
        assertEquals(listOf(DigRecordType.MX, DigRecordType.CAA), noMatch.queriedTypes)
        assertEquals("8.8.8.8", noMatch.dnsServer)

        val nxResolver = FakeResolver { _, _ -> Rcode.NXDOMAIN to emptyList() }
        val nxRepo = DigRepository(resolverFactory = { nxResolver })
        val nxResult = nxRepo.resolve("8.8.8.8", "does-not-exist.invalid", listOf(DigRecordType.MX))
        assertTrue(nxResult is DigResult.NxDomain)
    }

    @Test
    fun `resolve returns DnsServerError when all queried types fail with SERVFAIL`() = runTest {
        val servfailResolver = FakeResolver { _, _ -> Rcode.SERVFAIL to emptyList() }
        val repo = DigRepository(resolverFactory = { servfailResolver })
        val result = repo.resolve("8.8.8.8", "example.com", listOf(DigRecordType.MX))
        assertTrue(result is DigResult.DnsServerError)
        assertTrue((result as DigResult.DnsServerError).detail.contains("SERVFAIL"))
    }

    @Test
    fun `resolve populates structured answers, MX priority, queryTimeMs, and NxDomain dnsServer`() = runTest {
        val resolver = FakeResolver { name, type ->
            val records: List<Record> = when (type) {
                Type.A -> listOf(
                    ARecord(name, DClass.IN, 120, InetAddress.getByName("172.66.147.243")),
                    ARecord(name, DClass.IN, 120, InetAddress.getByName("104.20.23.154")),
                )
                Type.AAAA -> listOf(
                    AAAARecord(name, DClass.IN, 219, InetAddress.getByName("2606:4700:10::6814:179a")),
                )
                Type.MX -> listOf(
                    MXRecord(name, DClass.IN, 300, 10, Name.fromString("mail1.example.com.")),
                    MXRecord(name, DClass.IN, 300, 0, Name.fromString(".")),
                )
                Type.TXT -> listOf(TXTRecord(name, DClass.IN, 300, "v=spf1 -all"))
                Type.NS -> listOf(NSRecord(name, DClass.IN, 3600, Name.fromString("ns1.example.com.")))
                Type.CAA -> listOf(CAARecord(name, DClass.IN, 300, 0, "issue", "pki.goog"))
                else -> emptyList()
            }
            Rcode.NOERROR to records
        }

        val repo = DigRepository(resolverFactory = { resolver })
        val result = repo.resolve(
            dnsServerHost = "1.1.1.1",
            fqdn = "example.com",
            recordTypes = listOf(
                DigRecordType.A,
                DigRecordType.AAAA,
                DigRecordType.MX,
                DigRecordType.NS,
                DigRecordType.TXT,
                DigRecordType.CAA,
            ),
        ) as DigResult.Success

        assertTrue(result.queryTimeMs >= 0L)
        assertFalse(result.isMinimalAnyRfc8482)
        assertTrue(result.cnameChain.isEmpty())

        val byType = result.answers.groupBy { it.type }
        assertEquals(2, byType[DigRecordType.A]?.size)
        assertEquals(listOf("172.66.147.243", "104.20.23.154"), byType[DigRecordType.A]?.map { it.value })
        assertEquals("example.com", byType[DigRecordType.A]?.first()?.name)
        assertEquals(120L, byType[DigRecordType.A]?.first()?.ttlSeconds)

        assertEquals(
            listOf(InetAddress.getByName("2606:4700:10::6814:179a").hostAddress),
            byType[DigRecordType.AAAA]?.map { it.value },
        )

        val mxRecords = byType[DigRecordType.MX]!!
        assertEquals(2, mxRecords.size)
        assertEquals(10, mxRecords[0].mxPriority)
        assertEquals("mail1.example.com", mxRecords[0].value)
        assertEquals("10 mail1.example.com.", mxRecords[0].rawValue)
        assertEquals(0, mxRecords[1].mxPriority)
        assertEquals(".", mxRecords[1].value)

        assertEquals("ns1.example.com", byType[DigRecordType.NS]?.single()?.value)
        assertNull(byType[DigRecordType.NS]?.single()?.mxPriority)
        assertEquals("\"v=spf1 -all\"", byType[DigRecordType.TXT]?.single()?.value)
        assertTrue(byType[DigRecordType.CAA]?.single()?.value.orEmpty().contains("pki.goog"))

        // Verify NxDomain & NoMatchingRecords carry queryTimeMs and dnsServer
        val nxRepo = DigRepository(resolverFactory = { FakeResolver { _, _ -> Rcode.NXDOMAIN to emptyList() } })
        val nx = nxRepo.resolve("10.1.0.53", "missing.corp.local", listOf(DigRecordType.A)) as DigResult.NxDomain
        assertEquals("missing.corp.local", nx.fqdn)
        assertEquals("10.1.0.53", nx.dnsServer)
        assertTrue(nx.queryTimeMs >= 0L)

        val nodataRepo = DigRepository(resolverFactory = { FakeResolver { _, _ -> Rcode.NOERROR to emptyList() } })
        val nodata = nodataRepo.resolve("1.1.1.1", "example.com", listOf(DigRecordType.CAA)) as DigResult.NoMatchingRecords
        assertTrue(nodata.queryTimeMs >= 0L)
    }

    @Test
    fun `resolve orders cnameChain from queried FQDN even when answer records arrive out of order`() = runTest {
        val resolver = FakeResolver { _, type ->
            val records: List<Record> = when (type) {
                Type.A -> listOf(
                    // Intentionally shuffled CNAME chain + terminal A record
                    CNAMERecord(Name.fromString("alias2.example.net."), DClass.IN, 60, Name.fromString("edge.cdn.example.")),
                    CNAMERecord(Name.fromString("www.example.com."), DClass.IN, 300, Name.fromString("alias1.example.com.")),
                    ARecord(Name.fromString("edge.cdn.example."), DClass.IN, 30, InetAddress.getByName("93.184.215.34")),
                    CNAMERecord(Name.fromString("alias1.example.com."), DClass.IN, 120, Name.fromString("alias2.example.net.")),
                )
                else -> emptyList()
            }
            Rcode.NOERROR to records
        }

        val repo = DigRepository(resolverFactory = { resolver })
        val result = repo.resolve("1.1.1.1", "www.example.com", listOf(DigRecordType.A)) as DigResult.Success

        assertEquals(3, result.cnameChain.size)
        assertEquals(
            listOf(
                "www.example.com" to "alias1.example.com",
                "alias1.example.com" to "alias2.example.net",
                "alias2.example.net" to "edge.cdn.example",
            ),
            result.cnameChain.map { it.name to it.value },
        )
        assertEquals(1, result.answers.count { it.type == DigRecordType.A })
    }

    @Test
    fun `resolve detects isMinimalAnyRfc8482 for HINFO RFC8482 and single-record ANY responses only`() = runTest {
        // 1. HINFO RFC8482 indicator
        val hinfoResolver = FakeResolver { name, _ ->
            Rcode.NOERROR to listOf(HINFORecord(name, DClass.IN, 3789, "RFC8482", ""))
        }
        val hinfoRes = DigRepository(resolverFactory = { hinfoResolver })
            .resolve("1.1.1.1", "example.com", listOf(DigRecordType.ANY)) as DigResult.Success
        assertTrue(hinfoRes.isMinimalAnyRfc8482)
        assertEquals("HINFO", hinfoRes.answers.single().rawTypeName)

        // 2. Single-record minimal ANY response (<= 1 record)
        val singleAnyResolver = FakeResolver { name, _ ->
            Rcode.NOERROR to listOf(ARecord(name, DClass.IN, 60, InetAddress.getByName("1.2.3.4")))
        }
        val singleAnyRes = DigRepository(resolverFactory = { singleAnyResolver })
            .resolve("1.1.1.1", "example.com", listOf(DigRecordType.ANY)) as DigResult.Success
        assertTrue(singleAnyRes.isMinimalAnyRfc8482)

        // 3. Multi-record full ANY response (no HINFO / RFC8482) -> false
        val fullAnyResolver = FakeResolver { name, _ ->
            Rcode.NOERROR to listOf(
                ARecord(name, DClass.IN, 300, InetAddress.getByName("93.184.216.34")),
                AAAARecord(name, DClass.IN, 300, InetAddress.getByName("2606:2800:220:1::1")),
                NSRecord(name, DClass.IN, 3600, Name.fromString("ns1.example.com.")),
            )
        }
        val fullAnyRes = DigRepository(resolverFactory = { fullAnyResolver })
            .resolve("1.1.1.1", "example.com", listOf(DigRecordType.ANY)) as DigResult.Success
        assertFalse(fullAnyRes.isMinimalAnyRfc8482)

        // 4. Non-ANY query returning 1 record -> false
        val singleARes = DigRepository(resolverFactory = { singleAnyResolver })
            .resolve("1.1.1.1", "example.com", listOf(DigRecordType.A)) as DigResult.Success
        assertFalse(singleARes.isMinimalAnyRfc8482)
    }
}
