package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import androidx.javascriptengine.SandboxDeadException
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.SettableFuture
import io.github.mobilutils.ntp_dig_ping_more.proxy.AndroidXJsEngine
import io.github.mobilutils.ntp_dig_ping_more.proxy.PacEvaluationException
import io.github.mobilutils.ntp_dig_ping_more.proxy.PacSandboxManager
import io.github.mobilutils.ntp_dig_ping_more.proxy.QuickJsEngine
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Unit tests for [AndroidXJsEngine] / [QuickJsEngine] — host normalization,
 * static PAC host extraction, device IP selection, pre-resolution, and
 * [AndroidXJsEngine.evaluatePac] error/recovery handling.
 *
 * Full end-to-end [AndroidXJsEngine.evaluatePac] execution against a real
 * [JavaScriptSandbox] lives in `AndroidXJsEngineInstrumentedTest` (`androidTest`).
 */
class QuickJsEngineTest {

    // ── Companion state helpers ─────────────────────────────────────────────

    @Test
    fun `resetSandbox resets connection state`() = runTest {
        val manager = PacSandboxManager()
        manager.resetSandbox()
        assertFalse(manager.isSandboxConnected())
    }

    // ── Host normalization & static PAC host extraction ─────────────────────

    @Test
    fun `normalizePacHost trims, unwraps IPv6 brackets, strips trailing dot, and lowercases`() {
        assertEquals("corp.internal", AndroidXJsEngine.normalizePacHost("  CORP.Internal. "))
        assertEquals("2001:db8::1", AndroidXJsEngine.normalizePacHost("[2001:DB8::1]"))
        assertEquals("", AndroidXJsEngine.normalizePacHost("   "))
    }

    @Test
    fun `extractStaticPacHosts finds dnsResolve, isResolvable, and isInNet literals while ignoring comments and IPs`() {
        val pac = """
            // isResolvable("commented-line.corp")
            /* dnsResolve("commented-block.corp") */
            function FindProxyForURL(url, host) {
                var prefix = "http://not-a-comment.corp/path"; // isInNet("after-url-comment.corp", "10.0.0.0", "255.0.0.0")
                if (isResolvable("Canary.Corp.Local.")) return "PROXY p1:8080";
                if (dnsResolve('proxy-A.corp.local') === '10.0.0.2') return "PROXY p2:8080";
                if (isInNet("fileserver.corp.local", "10.0.0.0", "255.0.0.0")) return "DIRECT";
                if (isInNet("10.1.2.3", "10.0.0.0", "255.0.0.0")) return "DIRECT";
                if (dnsResolve("2001:db8::1")) return "DIRECT";
                if (isResolvable("target.corp.local")) return "DIRECT";
                return "DIRECT";
            }
        """.trimIndent()

        val extracted = AndroidXJsEngine.extractStaticPacHosts(
            pacScript = pac,
            excludeNormalizedHost = "target.corp.local",
        )
        assertEquals(
            listOf("canary.corp.local", "proxy-a.corp.local", "fileserver.corp.local"),
            extracted,
        )
    }

    @Test
    fun `extractStaticPacHosts enforces maxHosts cap and deduplicates case-insensitively`() {
        val calls = (1..12).joinToString("\n") { i ->
            """if (isResolvable("host$i.corp.local") || dnsResolve("HOST$i.corp.local")) {}"""
        }
        val extracted = AndroidXJsEngine.extractStaticPacHosts(
            pacScript = "function FindProxyForURL(u, h) { $calls }",
            maxHosts = AndroidXJsEngine.MAX_EXTRA_PRERESOLVED_HOSTS,
        )
        assertEquals(8, extracted.size)
        assertEquals("host1.corp.local", extracted.first())
        assertEquals("host8.corp.local", extracted.last())
    }

    // ── Active device IP selection (myIpAddress) ────────────────────────────

    @Test
    fun `selectDeviceIp prefers routable IPv4 for SYSTEM and IPV4_ONLY, and routable IPv6 for IPV6_ONLY`() {
        val loopback4 = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        val linkLocal4 = InetAddress.getByAddress("169.254.10.20", byteArrayOf(169.toByte(), 254.toByte(), 10, 20))
        val corpIpv4 = InetAddress.getByAddress("10.24.36.48", byteArrayOf(10, 24, 36, 48))
        val linkLocal6 = DnsResolutionHelper.parseLiteralAddress("fe80::1")!!
        val globalIpv6 = DnsResolutionHelper.parseLiteralAddress("2001:db8::42")!!

        val dualStack = listOf(loopback4, linkLocal6, linkLocal4, corpIpv4, globalIpv6)

        assertEquals("10.24.36.48", AndroidXJsEngine.selectDeviceIp(dualStack, DnsAddressFamily.SYSTEM))
        assertEquals("10.24.36.48", AndroidXJsEngine.selectDeviceIp(dualStack, DnsAddressFamily.IPV4_ONLY))
        assertEquals("2001:db8:0:0:0:0:0:42", AndroidXJsEngine.selectDeviceIp(dualStack, DnsAddressFamily.IPV6_ONLY))
    }

    @Test
    fun `selectDeviceIp falls back to routable IPv6 on IPv6-only network and 127_0_0_1 when offline`() {
        val loopback4 = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        val loopback6 = DnsResolutionHelper.parseLiteralAddress("::1")!!
        val linkLocal6 = DnsResolutionHelper.parseLiteralAddress("fe80::1")!!
        val globalIpv6 = DnsResolutionHelper.parseLiteralAddress("2001:db8::99")!!

        // IPv6-only network under SYSTEM mode -> returns routable IPv6 instead of 127.0.0.1
        assertEquals(
            "2001:db8:0:0:0:0:0:99",
            AndroidXJsEngine.selectDeviceIp(listOf(loopback4, linkLocal6, globalIpv6), DnsAddressFamily.SYSTEM),
        )

        // Offline (only loopback + link-local) -> 127.0.0.1
        assertEquals(
            "127.0.0.1",
            AndroidXJsEngine.selectDeviceIp(listOf(loopback4, loopback6, linkLocal6), DnsAddressFamily.SYSTEM),
        )
        assertEquals(
            "127.0.0.1",
            AndroidXJsEngine.selectDeviceIp(emptyList(), DnsAddressFamily.IPV6_ONLY),
        )
    }

    // ── Pre-resolution & strict error propagation ───────────────────────────

    @Test
    fun `preResolvePacHosts records null on DNS miss instead of 127_0_0_1 and honors addressFamily`() = runTest {
        val observedFamilies = mutableListOf<Pair<String, DnsAddressFamily>>()
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                error("Expected resolve(host, DnsAddressFamily)")

            override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): InetAddress {
                observedFamilies.add(host to addressFamily)
                return when (host) {
                    "reachable.corp" -> InetAddress.getByAddress(host, byteArrayOf(10, 10, 0, 5))
                    else -> throw UnknownHostException("NXDOMAIN: $host")
                }
            }

            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }

        val engine = AndroidXJsEngine(
            context = mockk<Context>(relaxed = true),
            hostResolver = fakeResolver,
            deviceIpProvider = { "10.10.1.99" },
            sandboxManager = PacSandboxManager(),
        )
        val pac = """
            function FindProxyForURL(url, host) {
                if (isResolvable("reachable.corp") && !isResolvable(host)) {
                    return "PROXY corp-proxy:8080";
                }
                return "DIRECT";
            }
        """.trimIndent()

        val map = engine.preResolvePacHosts(pac, "internal-only.corp", DnsAddressFamily.IPV4_ONLY)
        assertNull("Unresolvable target must map to null, not 127.0.0.1", map["internal-only.corp"])
        assertEquals("10.10.0.5", map["reachable.corp"])
        assertTrue(observedFamilies.all { it.second == DnsAddressFamily.IPV4_ONLY })
    }

    @Test
    fun `preResolvePacHosts rethrows CancellationException`() = runTest {
        val cancellingResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                throw CancellationException("cancelled")

            override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): InetAddress =
                throw CancellationException("cancelled")

            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val engine = AndroidXJsEngine(
            context = mockk<Context>(relaxed = true),
            hostResolver = cancellingResolver,
            deviceIpProvider = { "127.0.0.1" },
            sandboxManager = PacSandboxManager(),
        )
        try {
            engine.preResolvePacHosts("function FindProxyForURL(u, h) { return 'DIRECT'; }", "example.com", DnsAddressFamily.SYSTEM)
            fail("Expected CancellationException to propagate")
        } catch (_: CancellationException) {
            // Expected
        }
    }

    @Test
    fun `evaluatePac throws PacEvaluationException when JavaScriptSandbox is unavailable instead of returning DIRECT`() = runTest {
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34))
            override fun hasDeviceIpv6Address(): Boolean = false
        }
        val engine = AndroidXJsEngine(
            context = mockk<Context>(relaxed = true),
            hostResolver = fakeResolver,
            deviceIpProvider = { "192.168.1.25" },
            sandboxManager = PacSandboxManager(),
        )

        try {
            engine.evaluatePac(
                pacScript = "function FindProxyForURL(url, host) { return 'PROXY 10.0.0.1:8080'; }",
                targetUrl = "https://example.com/",
                targetHost = "example.com",
            )
            fail("Expected PacEvaluationException on JVM where JavaScriptSandbox is unsupported")
        } catch (e: PacEvaluationException) {
            assertTrue(e.message.orEmpty().contains("JavaScriptSandbox"))
        }
    }

    @Test
    fun `evaluatePac recovers from SandboxDeadException on first attempt and throws on exhausted retries or timeout`() = runTest {
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                InetAddress.getByAddress(host, byteArrayOf(10, 0, 0, 5))
            override fun hasDeviceIpv6Address(): Boolean = false
        }

        // 1. First isolate throws a real SandboxDeadException instance, second isolate succeeds
        val realSandboxDeadEx = SandboxDeadException::class.java
            .getDeclaredConstructor()
            .apply { isAccessible = true }
            .newInstance()
        val deadIsolate = mockk<JavaScriptIsolate>(relaxed = true) {
            every { evaluateJavaScriptAsync(any<String>()) } returns
                Futures.immediateFailedFuture(realSandboxDeadEx)
        }
        val healthyIsolate = mockk<JavaScriptIsolate>(relaxed = true) {
            every { evaluateJavaScriptAsync(any<String>()) } answers {
                val code = firstArg<String>()
                val out = if (code.contains("FindProxyForURL(")) "PROXY 10.0.0.10:8080" else ""
                Futures.immediateFuture(out)
            }
        }
        var callCount = 0
        val recoveringSandbox = mockk<JavaScriptSandbox>(relaxed = true) {
            every { isFeatureSupported(any()) } returns false
            every { createIsolate(any()) } answers {
                callCount++
                if (callCount == 1) deadIsolate else healthyIsolate
            }
        }

        val recoveringEngine = AndroidXJsEngine(
            context = mockk<Context>(relaxed = true),
            hostResolver = fakeResolver,
            deviceIpProvider = { "10.0.0.20" },
            sandboxManager = PacSandboxManager(),
            sandboxProvider = { recoveringSandbox },
        )
        val result = recoveringEngine.evaluatePac(
            pacScript = "function FindProxyForURL(u, h) { return 'PROXY 10.0.0.10:8080'; }",
            targetUrl = "https://corp.local/",
            targetHost = "corp.local",
        )
        assertEquals("PROXY 10.0.0.10:8080", result)
        assertEquals(2, callCount)
        verify { deadIsolate.close() }
        verify { healthyIsolate.close() }

        // 2. Hung isolate exceeding evalTimeoutMs throws PacEvaluationException and closes isolate
        val hungIsolate = mockk<JavaScriptIsolate>(relaxed = true) {
            every { evaluateJavaScriptAsync(any<String>()) } returns SettableFuture.create()
        }
        val hungSandbox = mockk<JavaScriptSandbox>(relaxed = true) {
            every { isFeatureSupported(any()) } returns false
            every { createIsolate(any()) } returns hungIsolate
        }
        val timeoutEngine = AndroidXJsEngine(
            context = mockk<Context>(relaxed = true),
            evalTimeoutMs = 50L,
            hostResolver = fakeResolver,
            deviceIpProvider = { "10.0.0.20" },
            sandboxManager = PacSandboxManager(),
            sandboxProvider = { hungSandbox },
        )
        try {
            timeoutEngine.evaluatePac(
                pacScript = "function FindProxyForURL(u, h) { while (true) {} }",
                targetUrl = "https://corp.local/",
                targetHost = "corp.local",
            )
            fail("Expected PacEvaluationException on isolate evaluation timeout")
        } catch (e: PacEvaluationException) {
            assertTrue(e.message.orEmpty().contains("timed out"))
        }
        verify { hungIsolate.close() }
    }
}
