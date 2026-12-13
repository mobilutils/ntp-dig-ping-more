package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xbill.DNS.ARecord
import org.xbill.DNS.AAAARecord
import org.xbill.DNS.CAARecord
import org.xbill.DNS.CNAMERecord
import org.xbill.DNS.DClass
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
}
