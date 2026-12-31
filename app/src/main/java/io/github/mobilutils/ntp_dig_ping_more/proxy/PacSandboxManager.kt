package io.github.mobilutils.ntp_dig_ping_more.proxy

import android.content.Context
import android.util.Log
import androidx.javascriptengine.JavaScriptSandbox
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-scoped owner of the single [JavaScriptSandbox] connection allowed per app process.
 *
 * Kept as an instance owned by [io.github.mobilutils.ntp_dig_ping_more.di.AppContainer] rather
 * than a `companion object` / static field so Android Lint does not report `StaticFieldLeak`
 * for [JavaScriptSandbox]'s internal `Context` reference.
 */
class PacSandboxManager {

    private val sandboxMutex = Mutex()

    @Volatile
    private var sharedSandbox: JavaScriptSandbox? = null

    /**
     * Returns the process-wide [JavaScriptSandbox] connection, initializing it if necessary.
     *
     * [JavaScriptSandbox] allows only one active connection per application process.
     * Sharing this single connection across all [AndroidXJsEngine] instances avoids
     * "Binding to already bound service" [IllegalStateException] errors and eliminates
     * process spawning overhead.
     */
    suspend fun getOrCreateSandbox(context: Context): JavaScriptSandbox? = sandboxMutex.withLock {
        sharedSandbox?.let { return it }

        val isSupported = runCatching { JavaScriptSandbox.isSupported() }
            .onFailure { e -> logW("JavaScriptSandbox support check failed", e) }
            .getOrDefault(false)
        if (!isSupported) {
            logW("JavaScriptSandbox is not supported on this device")
            return null
        }

        val appContext = context.applicationContext ?: context
        return try {
            val sandbox = JavaScriptSandbox
                .createConnectedInstanceAsync(appContext)
                .await()
            sharedSandbox = sandbox
            logD("Successfully connected to process-wide JavaScriptSandbox")
            sandbox
        } catch (e: Exception) {
            logE("Failed to create JavaScriptSandbox connection", e)
            null
        }
    }

    /**
     * Closes and resets the process-wide [JavaScriptSandbox] connection.
     */
    suspend fun resetSandbox() = sandboxMutex.withLock {
        runCatching { sharedSandbox?.close() }
        sharedSandbox = null
        logD("Process-wide JavaScriptSandbox reset")
    }

    /**
     * Returns `true` if a process-wide [JavaScriptSandbox] instance is currently connected.
     */
    fun isSandboxConnected(): Boolean = sharedSandbox != null

    private companion object {
        private const val TAG = "PacSandboxManager"

        private fun logD(msg: String) {
            runCatching { Log.d(TAG, msg) }
            AppLogger.d(LogCategory.PROXY, msg)
        }

        private fun logW(msg: String, tr: Throwable? = null) {
            runCatching { Log.w(TAG, msg, tr) }
            AppLogger.w(LogCategory.PROXY, msg, throwable = tr)
        }

        private fun logE(msg: String, tr: Throwable? = null) {
            runCatching { Log.e(TAG, msg, tr) }
            AppLogger.e(LogCategory.PROXY, msg, throwable = tr)
        }
    }
}
