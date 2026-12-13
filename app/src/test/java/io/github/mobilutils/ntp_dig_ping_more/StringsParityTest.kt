package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class StringsParityTest {

    private val formatRegex = Regex("%\\d+\\$[sd]|%[sd]")

    private fun resolveResFile(relativeFromApp: String): File {
        val candidates = listOf(
            File(relativeFromApp),
            File("app", relativeFromApp),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativeFromApp from ${File(".").absolutePath}")
    }

    private fun loadStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.documentElement.getElementsByTagName("string")
        val map = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i)
            val name = el.attributes?.getNamedItem("name")?.nodeValue ?: continue
            map[name] = el.textContent ?: ""
        }
        return map
    }

    @Test
    fun `englishAndFrenchStringsHaveFullKeyAndFormatSpecifierParity`() {
        val en = loadStrings(resolveResFile("src/main/res/values/strings.xml"))
        val fr = loadStrings(resolveResFile("src/main/res/values-fr/strings.xml"))

        val missingInFr = en.keys - fr.keys
        val missingInEn = fr.keys - en.keys
        assertTrue("Strings missing in values-fr/strings.xml: $missingInFr", missingInFr.isEmpty())
        assertTrue("Extra strings in values-fr/strings.xml: $missingInEn", missingInEn.isEmpty())

        en.forEach { (key, enVal) ->
            val frVal = fr.getValue(key)
            val enPlaceholders = formatRegex.findAll(enVal).map { it.value }.toList()
            val frPlaceholders = formatRegex.findAll(frVal).map { it.value }.toList()
            assertEquals("Format specifier mismatch for '$key'", enPlaceholders, frPlaceholders)
        }
    }
}
