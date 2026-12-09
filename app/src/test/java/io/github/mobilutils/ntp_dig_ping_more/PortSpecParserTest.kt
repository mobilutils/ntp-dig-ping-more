package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortSpecParserTest {

    @Test
    fun `parse single port returns list of one`() {
        val result = PortSpecParser.parse("443") as PortSpecParseResult.Valid
        assertEquals(listOf(443), result.ports)
        assertEquals("443", result.canonicalSpec)
    }

    @Test
    fun `parse comma list with spaces trims and preserves order`() {
        val result = PortSpecParser.parse(" 22 , 80 , 443 ") as PortSpecParseResult.Valid
        assertEquals(listOf(22, 80, 443), result.ports)
        assertEquals("22,80,443", result.canonicalSpec)
    }

    @Test
    fun `parse range returns inclusive ports`() {
        val result = PortSpecParser.parse("8000-8003") as PortSpecParseResult.Valid
        assertEquals(listOf(8000, 8001, 8002, 8003), result.ports)
        assertEquals("8000-8003", result.canonicalSpec)
    }

    @Test
    fun `parse mixed list and overlapping ranges preserves order and deduplicates`() {
        val result = PortSpecParser.parse("443, 80, 79-82, 443") as PortSpecParseResult.Valid
        assertEquals(listOf(443, 80, 79, 81, 82), result.ports)
        assertEquals("443,80,79-82,443", result.canonicalSpec)
    }

    @Test
    fun `parse single-element range normalizes canonical spec`() {
        val result = PortSpecParser.parse("80-80") as PortSpecParseResult.Valid
        assertEquals(listOf(80), result.ports)
        assertEquals("80", result.canonicalSpec)
    }

    @Test
    fun `parse full range 1 to 65535 succeeds`() {
        val result = PortSpecParser.parse("1-65535") as PortSpecParseResult.Valid
        assertEquals(65535, result.ports.size)
        assertEquals(1, result.ports.first())
        assertEquals(65535, result.ports.last())
    }

    @Test
    fun `parse empty or blank returns Empty error`() {
        val empty = PortSpecParser.parse("") as PortSpecParseResult.Invalid
        assertEquals(PortSpecError.Empty, empty.error)

        val blank = PortSpecParser.parse("   ") as PortSpecParseResult.Invalid
        assertEquals(PortSpecError.Empty, blank.error)
    }

    @Test
    fun `parse empty segments returns EmptySegment error`() {
        assertTrue((PortSpecParser.parse("80,") as PortSpecParseResult.Invalid).error is PortSpecError.EmptySegment)
        assertTrue((PortSpecParser.parse(",80") as PortSpecParseResult.Invalid).error is PortSpecError.EmptySegment)
        assertTrue((PortSpecParser.parse("80,,443") as PortSpecParseResult.Invalid).error is PortSpecError.EmptySegment)
    }

    @Test
    fun `parse out of range ports returns PortOutOfRange error`() {
        val zero = (PortSpecParser.parse("0") as PortSpecParseResult.Invalid).error
        assertEquals(PortSpecError.PortOutOfRange(0), zero)

        val tooHigh = (PortSpecParser.parse("80,65536") as PortSpecParseResult.Invalid).error
        assertEquals(PortSpecError.PortOutOfRange(65536), tooHigh)

        val rangeTooHigh = (PortSpecParser.parse("65530-65536") as PortSpecParseResult.Invalid).error
        assertEquals(PortSpecError.PortOutOfRange(65536), rangeTooHigh)
    }

    @Test
    fun `parse reversed range returns ReversedRange error`() {
        val err = (PortSpecParser.parse("500-100") as PortSpecParseResult.Invalid).error
        assertEquals(PortSpecError.ReversedRange(500, 100), err)
    }

    @Test
    fun `parse malformed tokens returns InvalidToken error`() {
        listOf("80-", "-80", "80-90-100", "abc", "80,abc", "80|443", "+80").forEach { spec ->
            val result = PortSpecParser.parse(spec)
            assertTrue("Expected Invalid for '$spec'", result is PortSpecParseResult.Invalid)
            assertTrue(
                "Expected InvalidToken for '$spec', got ${(result as PortSpecParseResult.Invalid).error}",
                result.error is PortSpecError.InvalidToken,
            )
        }
    }
}
