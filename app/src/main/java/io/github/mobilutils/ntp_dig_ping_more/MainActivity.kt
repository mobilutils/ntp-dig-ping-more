package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.navigation.PendingToolShortcutStore
import io.github.mobilutils.ntp_dig_ping_more.presets.ManagedPresetProvider
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguageManager
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.launch
import java.io.File

// ─────────────────────────────────────────────────────────────────────────────
// Activity
// ─────────────────────────────────────────────────────────────────────────────

class MainActivity : ComponentActivity() {
    private var initialIntentHandled = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        initialIntentHandled = savedInstanceState?.getBoolean(
            PendingBulkIntentLaunchStore.STATE_INITIAL_INTENT_HANDLED,
            false,
        ) ?: false

        // Clean up stale .running-tasks marker from a previous crash (cold start only —
        // never delete an active marker on screen rotation or locale recreate()).
        if (savedInstanceState == null) {
            try {
                val runningFile = File(filesDir, ".running-tasks")
                if (runningFile.exists()) {
                    runningFile.delete()
                }
            } catch (_: Exception) {
                // Silently ignore - just ensure stale marker is cleared
            }
        }

        // Bootstrap AppLogger + crash handler and ProxyPacLogger from persisted/MDM settings
        // so diagnostic events are captured on every screen before Settings is ever opened.
        val appLogger = AppLogger.getInstance(
            logFile = File(applicationContext.filesDir, "app-logs.log"),
        )
        appLogger.installCrashHandler()
        // Register initial MDM presets sync guard synchronously before Compose creates ViewModels.
        ManagedPresetProvider.getInstance(applicationContext)

        lifecycleScope.launch {
            val container = AppContainer.getInstance(applicationContext)
            val versionName = runCatching {
                packageManager.getPackageInfo(packageName, 0).versionName
            }.getOrNull() ?: "unknown"
            val shouldRecreate = MdmStartupSynchronizer.syncOnStartup(
                appContext = applicationContext,
                container = container,
                appLogger = appLogger,
                versionName = versionName,
            )
            if (shouldRecreate) {
                recreate()
            }
        }

        if (!initialIntentHandled) {
            // Keep intent.data intact in onCreate so Intent.filterEquals() callers (e.g. ActivityScenario)
            // still recognize lifecycle transitions; auto_run is stripped and initialIntentHandled is
            // saved in onSaveInstanceState to prevent replay across recreation.
            handleBulkLaunchIntent(intent, sanitizeData = false)
            initialIntentHandled = true
        }

        setContent {
            NtpDigPingMoreTheme {
                AppRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleBulkLaunchIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(
            PendingBulkIntentLaunchStore.STATE_INITIAL_INTENT_HANDLED,
            initialIntentHandled,
        )
    }

    private fun handleBulkLaunchIntent(intent: Intent?, sanitizeData: Boolean = true) {
        val launch = PendingBulkIntentLaunchStore.postFromIntent(intent, sanitizeData = sanitizeData)
        if (launch != null) {
            setIntent(intent)
        } else {
            PendingToolShortcutStore.postFromIntent(intent)
        }
    }
}
