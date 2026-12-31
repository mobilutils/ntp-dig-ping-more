package io.github.mobilutils.ntp_dig_ping_more

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class BulkRunHistoryStoreTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    @Test
    fun `json round-trip preserves fields and caps history at 5 entries`() = runTest {
        val entries = (1..7).map { idx ->
            BulkRunHistoryEntry(
                timestamp = "2026/12/31 10:0$idx:00",
                configHash = "hash-$idx",
                sourceLabel = "Suite $idx",
                passedCount = idx,
                warningCount = 0,
                failedCount = if (idx % 2 == 0) 1 else 0,
                cancelledCount = 0,
                totalDurationMs = idx * 100L,
                steps = listOf(
                    BulkStepSnapshot(
                        key = "01_ping",
                        toolKeyword = "ping",
                        maskedCommand = "ping host$idx.example.com",
                        status = BulkStepOutcome.SUCCESS,
                        durationMs = 50L,
                        summary = "ok",
                    ),
                ),
            )
        }

        val raw = BulkRunHistoryStore.serialise(entries)
        val decoded = BulkRunHistoryStore.deserialise(raw)
        assertEquals(5, decoded.size)
        assertEquals(entries.take(5), decoded)
    }

    @Test
    fun `masks Authorization, Cookie, and X-Api-Key headers in curl steps on write and read`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmpFolder.newFolder(), "bulk_run_history.preferences_pb")
            }
            val store = BulkRunHistoryStore(dataStore)

            val secretEntry = BulkRunHistoryEntry(
                timestamp = "2026/12/31 12:00:00",
                configHash = "abc",
                sourceLabel = "API check",
                passedCount = 1,
                warningCount = 0,
                failedCount = 0,
                cancelledCount = 0,
                totalDurationMs = 250L,
                steps = listOf(
                    BulkStepSnapshot(
                        key = "01_curl",
                        toolKeyword = "curl",
                        maskedCommand = """curl -H "Authorization: Bearer top-secret-jwt" -H "Cookie: sid=my-cookie" -H "X-Api-Key: secret-key-42" -H "X-Probe: visible" https://api.example.com/health""",
                        status = BulkStepOutcome.SUCCESS,
                        durationMs = 250L,
                        summary = "HTTP 200",
                    ),
                ),
            )

            store.record(secretEntry)
            val stored = store.historyFlow.first()
            assertEquals(1, stored.size)
            val cmd = stored.first().steps.first().maskedCommand
            assertFalse("Authorization token must be masked", cmd.contains("top-secret-jwt"))
            assertFalse("Cookie secret must be masked", cmd.contains("my-cookie"))
            assertFalse("X-Api-Key secret must be masked", cmd.contains("secret-key-42"))
            assertTrue("Non-sensitive header must remain readable", cmd.contains("X-Probe: visible"))

            // Inject legacy unmasked payload and verify detection + scrubbing on read
            val key = stringPreferencesKey("bulk_run_history")
            val unmaskedLegacy = """
                [{"timestamp":"2026/12/30 09:00:00","configHash":"old","sourceLabel":"Legacy","passedCount":1,"warningCount":0,"failedCount":0,"cancelledCount":0,"totalDurationMs":100,"steps":[{"key":"01_curl","toolKeyword":"curl","maskedCommand":"curl -H \"Authorization: Bearer legacy-leak\" https://example.com","status":"SUCCESS","durationMs":100,"summary":"200"}]}]
            """.trimIndent()
            assertTrue(BulkRunHistoryStore.hasUnmaskedSensitiveHeaders(unmaskedLegacy))
            dataStore.edit { it[key] = unmaskedLegacy }

            val scrubbed = store.historyFlow.first().first().steps.first().maskedCommand
            assertFalse(scrubbed.contains("legacy-leak"))
            assertTrue(scrubbed.contains("Authorization: ${SensitiveHeaderHelper.MASK}"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `delta calculator classifies fixed, regressed, unchanged, and added keys`() {
        val previous = BulkRunHistoryEntry(
            timestamp = "2026/12/30 12:00:00",
            configHash = "h1",
            sourceLabel = "Suite",
            passedCount = 1,
            warningCount = 1,
            failedCount = 2,
            cancelledCount = 0,
            totalDurationMs = 1000L,
            steps = listOf(
                BulkStepSnapshot("a_fixed", "ping", "ping a", BulkStepOutcome.ERROR, 100, "err"),
                BulkStepSnapshot("b_regressed", "curl", "curl b", BulkStepOutcome.SUCCESS, 100, "200"),
                BulkStepSnapshot("c_unchanged", "dig", "dig c", BulkStepOutcome.WARNING, 100, "nodata"),
                BulkStepSnapshot("d_cancelled_to_err", "ntp", "ntp d", BulkStepOutcome.CANCELLED, 100, "cancelled"),
            ),
        )

        val currentSteps = listOf(
            BulkStepSnapshot("a_fixed", "ping", "ping a", BulkStepOutcome.SUCCESS, 80, "ok"),
            BulkStepSnapshot("b_regressed", "curl", "curl b", BulkStepOutcome.TIMEOUT, 5000, "timeout"),
            BulkStepSnapshot("c_unchanged", "dig", "dig c", BulkStepOutcome.WARNING, 90, "nodata"),
            BulkStepSnapshot("d_cancelled_to_err", "ntp", "ntp d", BulkStepOutcome.CLOSED, 50, "closed"),
            BulkStepSnapshot("e_added", "checkcert", "checkcert -p 443 e", BulkStepOutcome.SUCCESS, 120, "valid"),
        )

        val delta = BulkRunDeltaCalculator.compare(previous, currentSteps)
        assertEquals(listOf("a_fixed", "d_cancelled_to_err"), delta.fixedKeys)
        assertEquals(listOf("b_regressed"), delta.regressedKeys)
        assertEquals(listOf("c_unchanged"), delta.unchangedKeys)
        assertEquals(listOf("e_added"), delta.addedKeys)
    }

    @Test
    fun `computeConfigHash is deterministic and masks secrets`() {
        val h1 = BulkRunHistoryStore.computeConfigHash(
            listOf(
                "02_curl" to """curl -H "Authorization: Bearer secret-a" https://example.com""",
                "01_ping" to "ping example.com",
            ),
        )
        val h2 = BulkRunHistoryStore.computeConfigHash(
            listOf(
                "01_ping" to "ping example.com",
                "02_curl" to """curl -H "Authorization: Bearer secret-b" https://example.com""",
            ),
        )
        assertEquals(h1, h2)
        assertEquals(64, h1.length)
    }
}
