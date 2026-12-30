package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

class SubprocessRunnerTest {

    @Test
    fun `runStreaming merges stdout and stderr via redirectErrorStream`() = runBlocking {
        val lines = mutableListOf<String>()
        val exitCode = SubprocessRunner.runStreaming(
            args = listOf("sh", "-c", "echo stdout_line; echo stderr_line >&2"),
            ioDispatcher = Dispatchers.IO,
            onLine = { lines.add(it) },
        )

        assertEquals(0, exitCode)
        assertTrue("Expected stdout_line in $lines", lines.contains("stdout_line"))
        assertTrue("Expected stderr_line in $lines", lines.contains("stderr_line"))
    }

    @Test
    fun `runStreaming falls back to fallbackArgs when primary command throws IOException`() = runBlocking {
        val attempted = mutableListOf<List<String>>()
        val collected = SubprocessRunner.runCollectingText(
            args = listOf("nonexistent_ping6_binary_xyz", "-c", "1"),
            fallbackArgs = listOf("sh", "-c", "echo fallback_ok"),
            ioDispatcher = Dispatchers.IO,
            processStarter = { cmd ->
                attempted.add(cmd)
                if (cmd.first() == "nonexistent_ping6_binary_xyz") {
                    throw IOException("No such file or directory")
                }
                ProcessBuilder(cmd).redirectErrorStream(true).start()
            },
        )

        assertEquals(2, attempted.size)
        assertEquals(0, collected.exitCode)
        assertEquals("fallback_ok", collected.output)
    }

    @Test
    fun `cancelling coroutine immediately destroys blocked child process and rethrows CancellationException`() =
        runBlocking {
            val ready = CompletableDeferred<Process>()
            var startedProcess: Process? = null
            var caughtCancellation = false

            val job = launch(Dispatchers.IO) {
                try {
                    SubprocessRunner.runStreaming(
                        args = listOf("sh", "-c", "echo started; exec sleep 30"),
                        ioDispatcher = Dispatchers.IO,
                        onProcessStarted = { proc -> startedProcess = proc },
                        onLine = { line ->
                            if (line == "started") {
                                ready.complete(startedProcess!!)
                            }
                        },
                    )
                } catch (e: CancellationException) {
                    caughtCancellation = true
                    throw e
                }
            }

            val proc = withTimeout(5_000L) { ready.await() }
            assertNotNull(proc)
            assertTrue("Process should be alive before cancellation", proc.isAlive)

            job.cancel()
            withTimeout(5_000L) { job.join() }

            val exitedPromptly = proc.waitFor(2, TimeUnit.SECONDS)
            assertTrue("Child process must terminate promptly upon cancellation", exitedPromptly)
            assertFalse("Child process must not remain alive after cancellation", proc.isAlive)
            assertTrue("SubprocessRunner must rethrow CancellationException", caughtCancellation)
        }
}
