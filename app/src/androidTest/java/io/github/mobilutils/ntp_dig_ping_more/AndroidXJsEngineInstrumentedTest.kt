package io.github.mobilutils.ntp_dig_ping_more

import androidx.javascriptengine.JavaScriptSandbox
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.proxy.AndroidXJsEngine
import io.github.mobilutils.ntp_dig_ping_more.proxy.PacEvaluationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Instrumented tests verifying [AndroidXJsEngine.evaluatePac] against a real
 * [JavaScriptSandbox] backed by the device/emulator WebView process.
 */
@RunWith(AndroidJUnit4::class)
class AndroidXJsEngineInstrumentedTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fakeResolver(map: Map<String, ByteArray>): HostResolver = object : HostResolver {
        override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
            resolve(host, if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM)

        override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): InetAddress {
            val bytes = map[host.lowercase()]
                ?: throw UnknownHostException("NXDOMAIN: $host")
            return InetAddress.getByAddress(host, bytes)
        }

        override fun hasDeviceIpv6Address(): Boolean = false
        override fun hasDeviceIpv4Address(): Boolean = true
    }

    @Before
    fun setUp() = runBlocking {
        assumeTrue(
            "JavaScriptSandbox is not supported on this device/emulator",
            JavaScriptSandbox.isSupported(),
        )
        AndroidXJsEngine.resetSandbox(context)
    }

    @After
    fun tearDown() = runBlocking {
        AndroidXJsEngine.resetSandbox(context)
    }

    @Test
    fun evaluatePac_supportsIsInNetLiteralsResolvedHostsAndMyIpAddress() = runBlocking {
        val engine = AndroidXJsEngine(
            context = context,
            hostResolver = fakeResolver(
                mapOf(
                    "intranet.corp" to byteArrayOf(10, 20, 30, 40),
                    "external.example" to byteArrayOf(93, 184.toByte(), 216.toByte(), 34),
                ),
            ),
            deviceIpProvider = { "192.168.50.10" },
        )

        val pacScript = """
            function FindProxyForURL(url, host) {
                if (isInNet("10.1.2.3", "10.0.0.0", "255.0.0.0") &&
                    isInNet(host, "10.20.0.0", "255.255.0.0")) {
                    return "DIRECT";
                }
                if (isInNet(myIpAddress(), "192.168.50.0", "255.255.255.0")) {
                    return "PROXY proxy.corp:8080";
                }
                return "DIRECT";
            }
        """.trimIndent()

        val intranetResult = engine.evaluatePac(pacScript, "https://intranet.corp/", "intranet.corp")
        assertEquals("DIRECT", intranetResult)

        val externalResult = engine.evaluatePac(pacScript, "https://external.example/", "external.example")
        assertEquals("PROXY proxy.corp:8080", externalResult)
    }

    @Test
    fun evaluatePac_handlesShExpMatchMetacharactersWithoutRegexErrors() = runBlocking {
        val engine = AndroidXJsEngine(
            context = context,
            hostResolver = fakeResolver(emptyMap()),
            deviceIpProvider = { "127.0.0.1" },
        )

        val pacScript = """
            function FindProxyForURL(url, host) {
                if (shExpMatch(url, "https://api.corp/v1+json/items(*)") &&
                    shExpMatch("a.b", "a.b") &&
                    !shExpMatch("axb", "a.b")) {
                    return "PROXY meta.corp:3128";
                }
                return "DIRECT";
            }
        """.trimIndent()

        val result = engine.evaluatePac(
            pacScript = pacScript,
            targetUrl = "https://api.corp/v1+json/items(42)",
            targetHost = "api.corp",
        )
        assertEquals("PROXY meta.corp:3128", result)
    }

    @Test
    fun evaluatePac_returnsNullFromDnsResolveOnDnsMiss() = runBlocking {
        val engine = AndroidXJsEngine(
            context = context,
            hostResolver = fakeResolver(emptyMap()),
            deviceIpProvider = { "10.1.2.3" },
        )

        val pacScript = """
            function FindProxyForURL(url, host) {
                if (dnsResolve(host) === null && !isResolvable(host) && !isInNet(host, "127.0.0.0", "255.0.0.0")) {
                    return "PROXY fallback.corp:8080";
                }
                return "DIRECT";
            }
        """.trimIndent()

        val result = engine.evaluatePac(
            pacScript = pacScript,
            targetUrl = "https://missing.internal/",
            targetHost = "missing.internal",
        )
        assertEquals("PROXY fallback.corp:8080", result)
    }

    @Test
    fun evaluatePac_propagatesPacEvaluationExceptionOnJsSyntaxError() = runBlocking {
        val engine = AndroidXJsEngine(
            context = context,
            hostResolver = fakeResolver(emptyMap()),
            deviceIpProvider = { "127.0.0.1" },
        )

        try {
            engine.evaluatePac(
                pacScript = "function FindProxyForURL(url, host) { return ;;; ((( }",
                targetUrl = "https://example.com/",
                targetHost = "example.com",
            )
            fail("Expected PacEvaluationException for syntax error in PAC script")
        } catch (e: PacEvaluationException) {
            assertTrue(e.message.orEmpty().isNotBlank())
        }
    }

    @Test
    fun evaluatePac_recoversAfterHungIsolateTimeout() = runBlocking {
        val sandbox = AndroidXJsEngine.getOrCreateSandbox(context)
        assumeTrue("JavaScriptSandbox connection unavailable", sandbox != null)
        assumeTrue(
            "JS_FEATURE_ISOLATE_TERMINATION is required for infinite-loop recovery",
            sandbox!!.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION),
        )

        val engine = AndroidXJsEngine(
            context = context,
            evalTimeoutMs = 500L,
            hostResolver = fakeResolver(emptyMap()),
            deviceIpProvider = { "10.0.0.5" },
        )

        try {
            engine.evaluatePac(
                pacScript = "function FindProxyForURL(url, host) { while (true) {} }",
                targetUrl = "https://hang.example/",
                targetHost = "hang.example",
            )
            fail("Expected PacEvaluationException on infinite loop timeout")
        } catch (e: PacEvaluationException) {
            assertTrue(
                "Expected timeout message, got: ${e.message}",
                e.message.orEmpty().contains("timed out", ignoreCase = true),
            )
        }

        // Subsequent evaluation on the same shared sandbox must succeed cleanly.
        val healthyResult = engine.evaluatePac(
            pacScript = "function FindProxyForURL(url, host) { return 'PROXY recovered:8080'; }",
            targetUrl = "https://ok.example/",
            targetHost = "ok.example",
        )
        assertEquals("PROXY recovered:8080", healthyResult)
    }
}
