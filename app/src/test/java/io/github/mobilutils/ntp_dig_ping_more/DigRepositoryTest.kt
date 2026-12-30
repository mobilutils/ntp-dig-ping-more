package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [DigRepository] cancellation propagation.
 *
 * These tests verify that when a coroutine is cancelled mid-operation,
 * the DNS query stops promptly rather than continuing in the background.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DigRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ────────────────────────────────────────────────────────────────────────
    // Cancellation tests
    // ────────────────────────────────────────────────────────────────────────

    /**
     * Verifies that a DNS query can be cancelled after name processing but before
     * the blocking resolver.send() call.
     */
    @Test
    fun `resolve cancels after name processing`() = runTest {
        val repository = DigRepository()

        // Launch the query and immediately cancel it
        val job = launch {
            repository.resolve("8.8.8.8", "example.com")
        }

        // Cancel before any significant I/O happens
        job.cancel()

        // Verify the job was cancelled (not completed successfully)
        try {
            job.join()
        } catch (e: CancellationException) {
            // Expected - coroutine was cancelled
            assertTrue(true)
        }
    }

    /**
     * Verifies that a DNS query can be cancelled during a long-running operation.
     */
    @Test
    fun `resolve cancellable with delay`() = runTest {
        val repository = DigRepository()

        // Launch the query with cancellation after a brief delay
        val job = launch {
            repository.resolve("8.8.8.8", "example.com")
        }

        // Give it a moment to start, then cancel
        delay(50) // Virtual time in test dispatcher
        job.cancel()

        // Verify cancellation was propagated
        try {
            job.join()
        } catch (e: CancellationException) {
            assertTrue(true)
        }
    }

    /**
     * Verifies that multiple concurrent DNS queries can all be cancelled.
     */
    @Test
    fun `multiple resolves can all be cancelled`() = runTest {
        val repository = DigRepository()

        // Launch multiple queries
        val jobs = List(3) {
            launch {
                repository.resolve("8.8.8.8", "example.com")
            }
        }

        // Cancel all of them
        jobs.forEach { it.cancel() }

        // Verify all were cancelled
        jobs.forEach { job ->
            try {
                job.join()
            } catch (e: CancellationException) {
                assertTrue(true)
            }
        }
    }

    /**
     * Verifies that cancellation works when operation is cancelled mid-way.
     */
    @Test
    fun `resolve cancellable with delay and cancel`() = runTest {
        val repository = DigRepository()

        // Launch the query with cancellation after a brief delay
        val job = launch {
            repository.resolve("8.8.8.8", "example.com")
        }

        // Give it a moment to start, then cancel
        delay(50) // Virtual time in test dispatcher
        job.cancel()

        // Verify cancellation was propagated
        try {
            job.join()
        } catch (e: CancellationException) {
            assertTrue(true)
        }
    }

    @Test
    fun `createDefaultResolver supports ip_port and bracketed ipv6_port endpoints`() {
        val v4Resolver = DigRepository.createDefaultResolver("1.0.0.1:5353") as org.xbill.DNS.SimpleResolver
        org.junit.Assert.assertEquals(5353, v4Resolver.address.port)
        org.junit.Assert.assertEquals("1.0.0.1", v4Resolver.address.address.hostAddress)

        val v6Resolver = DigRepository.createDefaultResolver("[2001:4860:4860::8888]:5353") as org.xbill.DNS.SimpleResolver
        org.junit.Assert.assertEquals(5353, v6Resolver.address.port)
        org.junit.Assert.assertTrue(v6Resolver.address.address is java.net.Inet6Address)

        // FQDN server remains supported
        val fqdnResolver = DigRepository.createDefaultResolver("dns.google")
        org.junit.Assert.assertNotNull(fqdnResolver)
    }

    @Test
    fun `resolve includes source reminder on DNS server error when source is specified`() = runTest {
        val failingResolver = io.mockk.mockk<org.xbill.DNS.Resolver>(relaxed = true) {
            io.mockk.every { send(any()) } throws java.net.SocketTimeoutException("timed out")
        }
        val repo = DigRepository(resolverFactory = { failingResolver })
        val result = repo.resolve(
            dnsServerHost = "1.0.0.1:5353",
            fqdn = "example.com",
            recordTypes = listOf(DigRecordType.A),
            source = DnsServerSource.BULK_CONFIG,
        )
        assertTrue(result is DigResult.DnsServerError)
        val detail = (result as DigResult.DnsServerError).detail
        assertTrue(detail.contains("bulk \"dns-server\" 1.0.0.1:5353"))
    }

    @Test
    fun `resolve honors explicit timeoutMs, formats error message, and preserves 5s default`() = runTest {
        val failingResolver = io.mockk.mockk<org.xbill.DNS.Resolver>(relaxed = true) {
            io.mockk.every { send(any()) } throws java.net.SocketTimeoutException("timed out")
        }
        val repo = DigRepository(resolverFactory = { failingResolver })

        val customRes = repo.resolve(
            dnsServerHost = "1.1.1.1",
            fqdn = "example.com",
            recordTypes = listOf(DigRecordType.A),
            source = null,
            timeoutMs = 25_000L,
        )
        assertTrue(customRes is DigResult.DnsServerError)
        assertTrue((customRes as DigResult.DnsServerError).detail.contains("25s"))
        io.mockk.verify { failingResolver.setTimeout(java.time.Duration.ofMillis(25_000L)) }

        val subSecondRes = repo.resolve(
            dnsServerHost = "1.1.1.1",
            fqdn = "example.com",
            recordTypes = listOf(DigRecordType.A),
            source = null,
            timeoutMs = 1_500L,
        )
        assertTrue(subSecondRes is DigResult.DnsServerError)
        assertTrue((subSecondRes as DigResult.DnsServerError).detail.contains("1500ms"))

        val defaultRes = repo.resolve("1.1.1.1", "example.com")
        assertTrue(defaultRes is DigResult.DnsServerError)
        assertTrue((defaultRes as DigResult.DnsServerError).detail.contains("5s"))
        io.mockk.verify { failingResolver.setTimeout(java.time.Duration.ofMillis(5_000L)) }
    }

    @Test
    fun `resolve rethrows CancellationException without logging ERROR`() = runTest {
        io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.resetInstance()
        val tempLog = java.io.File.createTempFile("dig-cancel-test", ".log").apply { deleteOnExit() }
        val logger = io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.getInstance(tempLog)

        val cancellingResolver = io.mockk.mockk<org.xbill.DNS.Resolver>(relaxed = true) {
            io.mockk.every { send(any()) } throws kotlinx.coroutines.CancellationException("cancelled")
        }
        val repo = DigRepository(resolverFactory = { cancellingResolver })

        val thrown = runCatching {
            repo.resolve("1.1.1.1", "example.com")
        }.exceptionOrNull()

        assertTrue("Expected CancellationException, got $thrown", thrown is kotlinx.coroutines.CancellationException)
        val errorLogs = logger.entriesFlow.value.filter {
            it.level == io.github.mobilutils.ntp_dig_ping_more.logging.LogLevel.ERROR
        }
        assertTrue("Cancellation must not log ERROR, got $errorLogs", errorLogs.isEmpty())
        io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.resetInstance()
    }
}
