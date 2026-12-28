package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Regression guard for GHSA-pgp5-fq5j-46v4 (CWE-530): verifies that AndroidManifest.xml
 * disables backup and configures explicit backup_rules.xml (API 26–30) and
 * data_extraction_rules.xml (API 31+) excluding all app storage domains.
 */
class BackupRulesXmlSchemaTest {

    companion object {
        private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        private val EXPECTED_DOMAINS = setOf("root", "file", "database", "sharedpref", "external")
    }

    private fun resolveProjectFile(relativeFromModule: String): File {
        val candidates = listOf(
            File(relativeFromModule),
            File("app/$relativeFromModule"),
            File("../app/$relativeFromModule"),
        )
        val match = candidates.firstOrNull { it.exists() }
        assertNotNull("$relativeFromModule must exist in project", match)
        return match!!
    }

    private fun parseXml(file: File) =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)

    @Test
    fun `manifest disables allowBackup and wires backup_rules and data_extraction_rules`() {
        val manifestFile = resolveProjectFile("src/main/AndroidManifest.xml")
        val doc = parseXml(manifestFile)
        val appNodes = doc.getElementsByTagName("application")
        assertEquals("AndroidManifest.xml must have one <application> element", 1, appNodes.length)

        val appEl = appNodes.item(0) as Element
        val allowBackup = appEl.getAttributeNS(ANDROID_NS, "allowBackup")
            .ifEmpty { appEl.getAttribute("android:allowBackup") }
        val fullBackupContent = appEl.getAttributeNS(ANDROID_NS, "fullBackupContent")
            .ifEmpty { appEl.getAttribute("android:fullBackupContent") }
        val dataExtractionRules = appEl.getAttributeNS(ANDROID_NS, "dataExtractionRules")
            .ifEmpty { appEl.getAttribute("android:dataExtractionRules") }

        assertEquals("android:allowBackup must be false", "false", allowBackup)
        assertEquals("@xml/backup_rules", fullBackupContent)
        assertEquals("@xml/data_extraction_rules", dataExtractionRules)
    }

    @Test
    fun `backup_rules excludes all storage domains and contains no include rules`() {
        val xmlFile = resolveProjectFile("src/main/res/xml/backup_rules.xml")
        val doc = parseXml(xmlFile)
        assertEquals("full-backup-content", doc.documentElement.tagName)
        assertEquals("backup_rules.xml must not contain <include> rules", 0, doc.getElementsByTagName("include").length)

        val excludes = doc.getElementsByTagName("exclude")
        val excludedRootPaths = mutableMapOf<String, String>()
        for (i in 0 until excludes.length) {
            val el = excludes.item(i) as Element
            excludedRootPaths[el.getAttribute("domain")] = el.getAttribute("path")
        }

        assertEquals(EXPECTED_DOMAINS, excludedRootPaths.keys)
        EXPECTED_DOMAINS.forEach { domain ->
            assertEquals("Domain '$domain' must exclude '.'", ".", excludedRootPaths[domain])
        }
    }

    @Test
    fun `data_extraction_rules excludes all storage domains for cloud-backup and device-transfer`() {
        val xmlFile = resolveProjectFile("src/main/res/xml/data_extraction_rules.xml")
        val doc = parseXml(xmlFile)
        assertEquals("data-extraction-rules", doc.documentElement.tagName)
        assertEquals(
            "data_extraction_rules.xml must not contain <include> rules",
            0,
            doc.getElementsByTagName("include").length,
        )

        listOf("cloud-backup", "device-transfer").forEach { sectionName ->
            val sectionNodes = doc.getElementsByTagName(sectionName)
            assertEquals("Missing <$sectionName> section", 1, sectionNodes.length)
            val sectionEl = sectionNodes.item(0) as Element
            val excludes = sectionEl.getElementsByTagName("exclude")
            val excludedRootPaths = mutableMapOf<String, String>()
            for (i in 0 until excludes.length) {
                val el = excludes.item(i) as Element
                excludedRootPaths[el.getAttribute("domain")] = el.getAttribute("path")
            }
            assertEquals("Section <$sectionName> must exclude all domains", EXPECTED_DOMAINS, excludedRootPaths.keys)
            EXPECTED_DOMAINS.forEach { domain ->
                assertEquals("Section <$sectionName> domain '$domain' must exclude '.'", ".", excludedRootPaths[domain])
            }
        }
    }
}
