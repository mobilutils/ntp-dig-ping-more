package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader

/**
 * Shared cancellable [ProcessBuilder] execution helper.
 *
 * Always merges stderr into stdout (`redirectErrorStream(true)`), forcibly destroys the child
 * OS process immediately when the calling coroutine enters cancellation (unblocking pipe reads
 * and `waitFor()`), and ensures `destroyForcibly()` runs in `finally`.
 */
internal object SubprocessRunner {

    internal data class CollectedOutput(
        val exitCode: Int,
        val output: String,
    )

    suspend fun runStreaming(
        args: List<String>,
        fallbackArgs: List<String>? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        processStarter: (List<String>) -> Process = ::defaultStartProcess,
        onProcessStarted: ((Process) -> Unit)? = null,
        onLine: suspend (String) -> Unit,
    ): Int {
        currentCoroutineContext().ensureActive()
        var process: Process? = null
        try {
            val startedProcess = withContext(ioDispatcher) {
                startWithOptionalFallback(args, fallbackArgs, processStarter)
            }
            process = startedProcess
            currentCoroutineContext().ensureActive()
            onProcessStarted?.invoke(startedProcess)

            return coroutineScope {
                val scope = this
                val cancelWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } catch (_: CancellationException) {
                        if (!scope.isActive) {
                            runCatching { startedProcess.destroyForcibly() }
                        }
                    }
                }
                try {
                    withContext(ioDispatcher) {
                        BufferedReader(InputStreamReader(startedProcess.inputStream, Charsets.UTF_8)).use { reader ->
                            while (isActive) {
                                val line = reader.readLine() ?: break
                                onLine(line)
                            }
                        }
                        currentCoroutineContext().ensureActive()
                        val exitCode = startedProcess.waitFor()
                        currentCoroutineContext().ensureActive()
                        exitCode
                    }
                } finally {
                    cancelWatcher.cancel()
                }
            }
        } catch (t: Throwable) {
            currentCoroutineContext().ensureActive()
            throw t
        } finally {
            process?.let(::cleanupProcess)
        }
    }

    suspend fun runCollectingText(
        args: List<String>,
        fallbackArgs: List<String>? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        processStarter: (List<String>) -> Process = ::defaultStartProcess,
    ): CollectedOutput {
        val lines = mutableListOf<String>()
        val exitCode = runStreaming(
            args = args,
            fallbackArgs = fallbackArgs,
            ioDispatcher = ioDispatcher,
            processStarter = processStarter,
            onLine = { lines.add(it) },
        )
        return CollectedOutput(
            exitCode = exitCode,
            output = lines.joinToString("\n"),
        )
    }

    private fun startWithOptionalFallback(
        args: List<String>,
        fallbackArgs: List<String>?,
        processStarter: (List<String>) -> Process,
    ): Process {
        return if (fallbackArgs != null) {
            try {
                processStarter(args)
            } catch (_: IOException) {
                processStarter(fallbackArgs)
            }
        } else {
            processStarter(args)
        }
    }

    internal fun defaultStartProcess(command: List<String>): Process =
        ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()

    private fun cleanupProcess(process: Process) {
        runCatching { process.destroyForcibly() }
        runCatching { process.inputStream.close() }
        runCatching { process.outputStream.close() }
        runCatching { process.errorStream.close() }
    }
}
