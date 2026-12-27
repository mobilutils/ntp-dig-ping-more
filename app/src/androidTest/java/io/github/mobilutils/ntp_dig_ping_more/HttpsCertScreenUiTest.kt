package io.github.mobilutils.ntp_dig_ping_more

import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class HttpsCertScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleChain(
        leafStatus: CertValidityStatus = CertValidityStatus.VALID,
        leafDays: Long = 90L,
        emptyLeafSubject: Boolean = false,
    ): List<CertificateInfo> {
        val leaf = CertificateInfo(
            host = "example.com",
            port = 443,
            subject = if (emptyLeafSubject) {
                DistinguishedName(cn = null, o = null, ou = null, c = null)
            } else {
                DistinguishedName(cn = "example.com", o = "Example Org", ou = null, c = "US")
            },
            issuer = DistinguishedName(cn = "Intermediate CA", o = "Example CA", ou = null, c = "US"),
            notBefore = "2026-01-01 00:00:00 UTC",
            notAfter = "2027-01-01 00:00:00 UTC",
            validityStatus = leafStatus,
            daysUntilExpiry = leafDays,
            serialNumber = "01AB",
            sha256Fingerprint = "AA:AA:AA:AA:AA:AA",
            sha1Fingerprint = "11:11:11:11:11:11",
            subjectAltNames = emptyList(),
            keyAlgorithm = "RSA",
            keySize = 2048,
            version = 3,
            signatureAlgorithm = "SHA256withRSA",
            chainDepth = 3,
            chainPosition = 0,
        )
        val intermediate = leaf.copy(
            subject = DistinguishedName(cn = "Intermediate CA", o = "Example CA", ou = null, c = "US"),
            issuer = DistinguishedName(cn = "Root CA", o = "Example Root", ou = null, c = "US"),
            notBefore = "2024-01-01 00:00:00 UTC",
            notAfter = "2030-01-01 00:00:00 UTC",
            validityStatus = CertValidityStatus.VALID,
            daysUntilExpiry = 1000L,
            sha256Fingerprint = "BB:BB:BB:BB:BB:BB",
            sha1Fingerprint = "22:22:22:22:22:22",
            chainPosition = 1,
        )
        val root = intermediate.copy(
            subject = DistinguishedName(cn = null, o = null, ou = null, c = null),
            issuer = DistinguishedName(cn = "Root CA", o = "Example Root", ou = null, c = "US"),
            notBefore = "2020-01-01 00:00:00 UTC",
            notAfter = "2035-01-01 00:00:00 UTC",
            sha256Fingerprint = "CC:CC:CC:CC:CC:CC",
            sha1Fingerprint = "33:33:33:33:33:33",
            chainPosition = 2,
        )
        return listOf(leaf, intermediate, root)
    }

    private fun readClipboard(context: Context): String? {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    }

    @Test
    fun chainCopyButtons_copyIntermediateAndRootSha256_andAutoReset() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val chain = sampleChain()
        val cdCopy = context.getString(R.string.common_cd_copy)
        val cdCopied = context.getString(R.string.common_cd_copied)

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = false) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    CertResultContent(
                        info = chain.first(),
                        chain = chain,
                        warning = null,
                        onRetry = {},
                    )
                }
            }
        }

        // Order without SANs: [0] leaf SHA-256, [1] leaf SHA-1, [2] intermediate SHA-256, [3] root SHA-256
        composeRule.onAllNodesWithContentDescription(cdCopy).assertCountEquals(4)

        // Tap intermediate SHA-256 copy icon
        composeRule.onAllNodesWithContentDescription(cdCopy)[2].performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals("BB:BB:BB:BB:BB:BB", readClipboard(context))
        }
        composeRule.onAllNodesWithContentDescription(cdCopied).assertCountEquals(1)

        // Auto-reset back to Copy after 2s
        composeRule.waitUntil(timeoutMillis = 4_000L) {
            composeRule.onAllNodesWithContentDescription(cdCopied).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onAllNodesWithContentDescription(cdCopy).assertCountEquals(4)

        // Tap root SHA-256 copy icon
        composeRule.onAllNodesWithContentDescription(cdCopy)[3].performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals("CC:CC:CC:CC:CC:CC", readClipboard(context))
        }
        composeRule.onAllNodesWithContentDescription(cdCopied).assertCountEquals(1)
    }

    @Test
    fun chainEntries_useOneBasedIntermediateLabel_andToggleCollapseReactively() {
        val baseContext = InstrumentationRegistry.getInstrumentation().targetContext
        val enConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale.ENGLISH)
        }
        val enContext = baseContext.createConfigurationContext(enConfig)
        val chain = sampleChain()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalContext provides enContext,
                LocalConfiguration provides enContext.resources.configuration,
            ) {
                NtpDigPingMoreTheme(darkTheme = false) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        CertResultContent(
                            info = chain.first(),
                            chain = chain,
                            warning = null,
                            onRetry = {},
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("[Intermediate 1]").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("BB:BB:BB:BB:BB:BB").performScrollTo().assertIsDisplayed()

        // Collapse intermediate entry and verify details disappear
        composeRule.onNodeWithText("[Intermediate 1]").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 2_000L) {
            composeRule.onAllNodesWithText("BB:BB:BB:BB:BB:BB").fetchSemanticsNodes().isEmpty()
        }

        // Re-expand intermediate entry and verify details return
        composeRule.onNodeWithText("[Intermediate 1]").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 2_000L) {
            composeRule.onAllNodesWithText("BB:BB:BB:BB:BB:BB").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("BB:BB:BB:BB:BB:BB").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun validityChip_rendersExpiringSoonAndTrustWarningOverride_inDarkTheme() {
        val expiringChain = sampleChain(leafStatus = CertValidityStatus.EXPIRING_SOON, leafDays = 14L)
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = true) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    CertResultContent(
                        info = expiringChain.first(),
                        chain = expiringChain,
                        warning = null,
                        onRetry = {},
                    )
                    CertResultContent(
                        info = sampleChain(leafStatus = CertValidityStatus.EXPIRED, leafDays = -10L).first(),
                        chain = expiringChain,
                        warning = "Expired warning",
                        onRetry = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText(
            context.getString(R.string.https_cert_validity_expiring_soon, 14L)
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.https_cert_validity_invalid)
        ).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun validityChip_rendersValidAndExpiredWithoutWarning() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val longValid = sampleChain(leafStatus = CertValidityStatus.VALID, leafDays = 400L).first()
        val expired = sampleChain(leafStatus = CertValidityStatus.EXPIRED, leafDays = -10L).first()

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = false) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    CertResultContent(info = longValid, chain = listOf(longValid), warning = null, onRetry = {})
                    CertResultContent(info = expired, chain = listOf(expired), warning = null, onRetry = {})
                }
            }
        }

        composeRule.onNodeWithText(
            context.getString(R.string.https_cert_validity_valid)
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.https_cert_validity_expired, 10L)
        ).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun frenchLocale_localizesValidityChipChainHeadersAndMetadataValues() {
        val baseContext = InstrumentationRegistry.getInstrumentation().targetContext
        val frConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale.FRENCH)
        }
        val frContext = baseContext.createConfigurationContext(frConfig)
        val chain = sampleChain(leafStatus = CertValidityStatus.VALID, leafDays = 90L, emptyLeafSubject = true)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalContext provides frContext,
                LocalConfiguration provides frContext.resources.configuration,
            ) {
                NtpDigPingMoreTheme(darkTheme = false) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        CertResultContent(
                            info = chain.first(),
                            chain = chain,
                            warning = null,
                            onRetry = {},
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("Valide · expire dans 90j").assertIsDisplayed()
        composeRule.onNodeWithText("Chaîne de certificats : 3 certificat(s)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("2048 bits").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("X.509 v3").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("3 certificat(s)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Chaîne de certificats (2 supplémentaire(s))").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("[Intermédiaire 1]").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("[Racine]").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("2024-01-01 00:00:00 UTC au 2030-01-01 00:00:00 UTC").performScrollTo().assertIsDisplayed()
        // Leaf empty DN + root empty DN both render localized "(aucun)"
        composeRule.onAllNodesWithText("(aucun)").assertCountEquals(2)
    }
}
