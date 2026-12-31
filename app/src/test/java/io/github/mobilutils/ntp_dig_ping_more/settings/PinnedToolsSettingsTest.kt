package io.github.mobilutils.ntp_dig_ping_more.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PinnedToolsSettingsTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    @Test
    fun `defaults to NTP, DIG, PING, CURL and enforces ordering, dedup, 0 to 4 range`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmpFolder.newFolder(), "app_settings.preferences_pb")
            }
            val repo = SettingsRepository(dataStore)

            assertEquals(
                listOf(ToolId.NTP, ToolId.DIG, ToolId.PING, ToolId.CURL),
                repo.pinnedToolsFlow.first(),
            )

            // Reorder, deduplicate, and cap at 4
            repo.setPinnedTools(
                listOf(
                    ToolId.HTTPS_CERT,
                    ToolId.PING,
                    ToolId.HTTPS_CERT,
                    ToolId.TRACEROUTE,
                    ToolId.PORT_SCAN,
                    ToolId.LAN_SCAN,
                ),
            )
            assertEquals(
                listOf(ToolId.HTTPS_CERT, ToolId.PING, ToolId.TRACEROUTE, ToolId.PORT_SCAN),
                repo.pinnedToolsFlow.first(),
            )

            // Explicitly allow 0 pinned tools (must NOT revert to default)
            repo.setPinnedTools(emptyList())
            assertEquals(emptyList<ToolId>(), repo.pinnedToolsFlow.first())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `parsePinnedTools ignores unknown tokens`() {
        assertEquals(
            listOf(ToolId.CURL, ToolId.NTP),
            SettingsRepository.parsePinnedTools("CURL,UNKNOWN_TOOL,NTP,CURL"),
        )
        assertEquals(
            listOf(ToolId.NTP, ToolId.DIG, ToolId.PING, ToolId.CURL),
            SettingsRepository.parsePinnedTools(null),
        )
    }
}
