package io.github.mobilutils.ntp_dig_ping_more

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.test.runner.AndroidJUnitRunner

/**
 * Custom [AndroidJUnitRunner] for instrumented UI tests that keeps the display awake and turns
 * the screen on for every launched [Activity] in the app under test.
 *
 * Prevents `IllegalStateException: No compose hierarchies found in the app` on physical devices
 * whose screen-off timeout (or MDM-enforced lock timeout) fires mid-suite while `Stay awake` is
 * disabled. Lives strictly in `androidTest` with zero production manifest/permission impact.
 */
class KeepScreenOnTestRunner : AndroidJUnitRunner() {

    override fun callApplicationOnCreate(app: Application) {
        super.callApplicationOnCreate(app)
        app.registerActivityLifecycleCallbacks(KeepScreenOnLifecycleCallbacks)
    }

    override fun onStart() {
        runCatching {
            uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP").use { pfd ->
                // Drain output so the shell command completes before the first test starts.
                android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            }
            uiAutomation.executeShellCommand("wm dismiss-keyguard").use { pfd ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            }
        }
        super.onStart()
    }

    private object KeepScreenOnLifecycleCallbacks : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            applyWakeFlags(activity)
        }

        override fun onActivityStarted(activity: Activity) = Unit

        override fun onActivityResumed(activity: Activity) {
            applyWakeFlags(activity)
        }

        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit

        private fun applyWakeFlags(activity: Activity) {
            val window = activity.window ?: return
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                activity.setShowWhenLocked(true)
                activity.setTurnScreenOn(true)
            } else {
                @Suppress("DEPRECATION")
                window.addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
                )
            }
        }
    }
}
