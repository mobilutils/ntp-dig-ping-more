package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.proxy.AndroidXJsEngine
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Executes [AndroidXJsEngine.PAC_UTILS_JS], [AndroidXJsEngine.buildInitJs], and
 * [AndroidXJsEngine.buildEvalJs] inside a real V8 engine (`node`) to verify PAC standard
 * function behavior for issue #212:
 *  - `shExpMatch` escaping of all regex metacharacters (`+`, `[]`, `()`, `{}`, `^`, `$`, `|`, `\`, `.`)
 *  - `myIpAddress()`, `dnsResolve()`, `isResolvable()`, and `null`-safe `isInNet()`
 *  - `weekdayRange()`, `dateRange()`, and `timeRange()` across local and `"GMT"` modes
 *  - `FindProxyForURL` contract validation (missing function / non-string return errors)
 */
class PacUtilsJsTest {

    companion object {
        private val nodeBinary: String? by lazy {
            val candidates = listOf(
                "node",
                "/opt/homebrew/bin/node",
                "/usr/local/bin/node",
            )
            candidates.firstOrNull { bin ->
                try {
                    if (bin.startsWith("/") && !File(bin).canExecute()) {
                        false
                    } else {
                        val proc = ProcessBuilder(bin, "-v")
                            .redirectErrorStream(true)
                            .start()
                        proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0
                    }
                } catch (_: Exception) {
                    false
                }
            }
        }

        private fun runInV8(jsBody: String): Pair<Int, String> {
            val bin = nodeBinary
            assumeTrue("Node.js (V8) binary is required for PAC_UTILS_JS execution tests", bin != null)
            val proc = ProcessBuilder(bin!!, "-")
                .redirectErrorStream(true)
                .start()
            proc.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(jsBody)
            }
            val finished = proc.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                error("Node V8 process timed out")
            }
            val output = proc.inputStream.bufferedReader(Charsets.UTF_8).readText().trim()
            return proc.exitValue() to output
        }

        private fun assertV8AssertionsPass(extraInitJs: String = "", assertionsJs: String) {
            val script = """
                'use strict';
                var assert = require('assert');
                $extraInitJs
                ${AndroidXJsEngine.PAC_UTILS_JS}
                $assertionsJs
                console.log('PAC_V8_OK');
            """.trimIndent()
            val (code, output) = runInV8(script)
            assertEquals("V8 PAC assertions failed:\n$output", 0, code)
            assertEquals("PAC_V8_OK", output.lines().lastOrNull())
        }
    }

    @Test
    fun `shExpMatch safely escapes all regex metacharacters without SyntaxError`() {
        assertV8AssertionsPass(
            assertionsJs = """
                // Unbalanced brackets, parens, plus, trailing backslash previously threw SyntaxError
                assert.strictEqual(shExpMatch('http://[::1]:8080/status', 'http://[*]:8080/*'), true);
                assert.strictEqual(shExpMatch('file[1', 'file[1'), true);
                assert.strictEqual(shExpMatch('file(1', 'file(1'), true);
                assert.strictEqual(shExpMatch('a+b', '+*'), false);
                assert.strictEqual(shExpMatch('+abc', '+*'), true);
                assert.strictEqual(shExpMatch('https://api.corp/v1+json/items(42)', 'https://api.corp/v1+json/items(*)'), true);

                // Quantifier braces, alternation pipes, anchors, dots, and backslashes match literally
                assert.strictEqual(shExpMatch('aa', 'a{2}'), false);
                assert.strictEqual(shExpMatch('a{2}', 'a{2}'), true);
                assert.strictEqual(shExpMatch('a', 'a|b'), false);
                assert.strictEqual(shExpMatch('a|b', 'a|b'), true);
                assert.strictEqual(shExpMatch('${'$'}price^2', '${'$'}price^?'), true);
                assert.strictEqual(shExpMatch('axb.com', 'a.b.com'), false);
                assert.strictEqual(shExpMatch('a.b.com', 'a.b.com'), true);
                assert.strictEqual(shExpMatch('C:\\corp\\pac\\', 'C:\\corp\\*\\'), true);
                assert.strictEqual(shExpMatch('trailing\\', 'trailing\\'), true);

                // Standard * and ? wildcards + null safety
                assert.strictEqual(shExpMatch('intranet.corp.local', '*.corp.local'), true);
                assert.strictEqual(shExpMatch('host1.corp', 'host?.corp'), true);
                assert.strictEqual(shExpMatch('host12.corp', 'host?.corp'), false);
                assert.strictEqual(shExpMatch(null, '*.corp'), false);
                assert.strictEqual(shExpMatch('host.corp', null), false);
            """.trimIndent(),
        )
    }

    @Test
    fun `myIpAddress, dnsResolve, isResolvable, and isInNet reflect actual IP and null on DNS miss`() {
        val initUnresolvableTarget = AndroidXJsEngine.buildInitJs(
            deviceIp = "192.168.42.15",
            targetHost = "internal-only.corp",
            resolvedTargetIp = null,
            resolvedHosts = mapOf(
                "internal-only.corp" to null,
                "canary.corp.local" to "10.20.30.40",
                "offline.corp.local" to null,
            ),
        )
        val pacScript = """
            function FindProxyForURL(url, host) {
                if (!isResolvable(host)) {
                    if (isInNet(myIpAddress(), "192.168.0.0", "255.255.0.0")) {
                        return "PROXY 192.168.1.10:8080";
                    }
                }
                return "DIRECT";
            }
        """.trimIndent()
        val evalCall = AndroidXJsEngine.buildEvalJs("https://internal-only.corp/app", "internal-only.corp")

        assertV8AssertionsPass(
            extraInitJs = initUnresolvableTarget,
            assertionsJs = """
                // Device IP injected accurately
                assert.strictEqual(myIpAddress(), '192.168.42.15');
                assert.strictEqual(isInNet(myIpAddress(), '192.168.0.0', '255.255.0.0'), true);
                assert.strictEqual(isInNet(myIpAddress(), '10.0.0.0', '255.0.0.0'), false);

                // Unresolvable target returns null / false (never poisoned with 127.0.0.1!)
                assert.strictEqual(dnsResolve('internal-only.corp'), null);
                assert.strictEqual(dnsResolve('INTERNAL-ONLY.CORP.'), null);
                assert.strictEqual(isResolvable('internal-only.corp'), false);
                assert.strictEqual(isInNet('internal-only.corp', '127.0.0.0', '255.0.0.0'), false);

                // Pre-resolved static extra hosts & unknown hosts
                assert.strictEqual(dnsResolve('Canary.Corp.Local.'), '10.20.30.40');
                assert.strictEqual(isResolvable('canary.corp.local'), true);
                assert.strictEqual(isInNet('canary.corp.local', '10.20.0.0', '255.255.0.0'), true);
                assert.strictEqual(dnsResolve('offline.corp.local'), null);
                assert.strictEqual(isResolvable('offline.corp.local'), false);
                assert.strictEqual(dnsResolve('unknown-dynamic.corp'), null);
                assert.strictEqual(isResolvable('unknown-dynamic.corp'), false);

                // IPv4 & IPv6 literals pass through cleanly; malformed octets rejected
                assert.strictEqual(dnsResolve('10.1.2.3'), '10.1.2.3');
                assert.strictEqual(isResolvable('10.1.2.3'), true);
                assert.strictEqual(dnsResolve('[2001:db8::1]'), '2001:db8::1');
                assert.strictEqual(isResolvable('2001:db8::1'), true);
                assert.strictEqual(dnsResolve('10abc.0.0.1'), null);
                assert.strictEqual(isInNet('10abc.0.0.1', '10.0.0.0', '255.0.0.0'), false);

                // End-to-end issue #212 reproduction scenarios
                $pacScript
                assert.strictEqual($evalCall, 'PROXY 192.168.1.10:8080');
            """.trimIndent(),
        )
    }

    @Test
    fun `weekdayRange, dateRange, and timeRange evaluate real local and GMT ranges including wrap-around`() {
        assertV8AssertionsPass(
            assertionsJs = """
                // Fixed instant: Saturday 2026-12-26 23:30:15 UTC
                var _pacNowProvider = function() {
                    return new Date(Date.UTC(2026, 11, 26, 23, 30, 15));
                };

                // weekdayRange in GMT (Saturday = 6)
                assert.strictEqual(weekdayRange('SAT', 'GMT'), true);
                assert.strictEqual(weekdayRange('SUN', 'GMT'), false);
                assert.strictEqual(weekdayRange('MON', 'FRI', 'GMT'), false);
                assert.strictEqual(weekdayRange('FRI', 'MON', 'GMT'), true);   // weekend wrap-around
                assert.strictEqual(weekdayRange('SAT', 'SUN', 'GMT'), true);
                assert.strictEqual(weekdayRange('INVALID', 'GMT'), false);
                assert.strictEqual(weekdayRange(), false);

                // dateRange in GMT (26 DEC 2026)
                assert.strictEqual(dateRange(26, 'GMT'), true);
                assert.strictEqual(dateRange(25, 'GMT'), false);
                assert.strictEqual(dateRange('DEC', 'GMT'), true);
                assert.strictEqual(dateRange('NOV', 'GMT'), false);
                assert.strictEqual(dateRange(2026, 'GMT'), true);
                assert.strictEqual(dateRange(2025, 'GMT'), false);
                assert.strictEqual(dateRange(20, 31, 'GMT'), true);
                assert.strictEqual(dateRange(28, 5, 'GMT'), false);
                assert.strictEqual(dateRange(25, 5, 'GMT'), true);             // day wrap-around
                assert.strictEqual(dateRange(26, 'DEC', 'GMT'), true);
                assert.strictEqual(dateRange('NOV', 'FEB', 'GMT'), true);      // month wrap-around
                assert.strictEqual(dateRange('JAN', 'OCT', 'GMT'), false);
                assert.strictEqual(dateRange('DEC', 2026, 'GMT'), true);
                assert.strictEqual(dateRange(2025, 2027, 'GMT'), true);
                assert.strictEqual(dateRange(26, 'DEC', 2026, 'GMT'), true);
                assert.strictEqual(dateRange(15, 'DEC', 15, 'JAN', 'GMT'), true); // year-end wrap-around
                assert.strictEqual(dateRange('NOV', 2026, 'JAN', 2027, 'GMT'), true);
                assert.strictEqual(dateRange(1, 'DEC', 2026, 31, 'DEC', 2026, 'GMT'), true);
                assert.strictEqual(dateRange(1, 'JAN', 2026, 25, 'DEC', 2026, 'GMT'), false);

                // timeRange in GMT (23:30:15)
                assert.strictEqual(timeRange(23, 'GMT'), true);
                assert.strictEqual(timeRange(22, 'GMT'), false);
                assert.strictEqual(timeRange(9, 17, 'GMT'), false);
                assert.strictEqual(timeRange(22, 6, 'GMT'), true);             // overnight wrap-around
                assert.strictEqual(timeRange(23, 0, 'GMT'), true);
                assert.strictEqual(timeRange(23, 0, 23, 45, 'GMT'), true);
                assert.strictEqual(timeRange(23, 31, 23, 59, 'GMT'), false);
                assert.strictEqual(timeRange(23, 30, 15, 23, 30, 20, 'GMT'), true);
                assert.strictEqual(timeRange(23, 30, 16, 23, 30, 20, 'GMT'), false);
                assert.strictEqual(timeRange(25, 'GMT'), false);

                // Verify local-time mode uses Date local getters (getDay / getFullYear / getHours)
                _pacNowProvider = function() {
                    return new Date(2026, 5, 15, 14, 10, 0); // Monday 15 JUN 2026 14:10:00 local
                };
                assert.strictEqual(weekdayRange('MON', 'FRI'), true);
                assert.strictEqual(dateRange(15, 'JUN', 2026), true);
                assert.strictEqual(timeRange(9, 17), true);
                assert.strictEqual(timeRange(18, 8), false);
            """.trimIndent(),
        )
    }

    @Test
    fun `buildEvalJs rejects missing FindProxyForURL or non-string return while treating null or undefined as DIRECT`() {
        val evalExpr = AndroidXJsEngine.buildEvalJs("https://example.com/", "example.com")
        assertV8AssertionsPass(
            assertionsJs = """
                // Missing FindProxyForURL throws (prevents HTML 200 captive portal from passing silently)
                assert.throws(function() {
                    $evalExpr
                }, /FindProxyForURL/);

                // Undefined / null fallthrough returns DIRECT
                global.FindProxyForURL = function(url, host) {};
                assert.strictEqual($evalExpr, 'DIRECT');
                global.FindProxyForURL = function(url, host) { return null; };
                assert.strictEqual($evalExpr, 'DIRECT');

                // Non-string return throws TypeError
                global.FindProxyForURL = function(url, host) { return 42; };
                assert.throws(function() {
                    $evalExpr
                }, TypeError);
            """.trimIndent(),
        )
    }
}
