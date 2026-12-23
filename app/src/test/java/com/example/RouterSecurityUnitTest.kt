package com.example

import com.example.router.RouterSecurityHelper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RouterSecurityUnitTest {

    @Test
    fun privateLanIpValidation_acceptsOnlyRfc1918Hosts() {
        assertTrue(RouterSecurityHelper.isValidPrivateLanIp("192.168.1.1"))
        assertTrue(RouterSecurityHelper.isValidPrivateLanIp("192.168.100.1"))
        assertTrue(RouterSecurityHelper.isValidPrivateLanIp("10.0.0.1"))
        assertTrue(RouterSecurityHelper.isValidPrivateLanIp("172.16.0.1"))

        assertFalse(RouterSecurityHelper.isValidPrivateLanIp("8.8.8.8"))
        assertFalse(RouterSecurityHelper.isValidPrivateLanIp("127.0.0.1"))
        assertFalse(RouterSecurityHelper.isValidPrivateLanIp("192.168.1.0"))
        assertFalse(RouterSecurityHelper.isValidPrivateLanIp("192.168.1.255"))
        assertFalse(RouterSecurityHelper.isValidPrivateLanIp("http://192.168.1.1"))
        assertFalse(RouterSecurityHelper.isValidPrivateLanIp("evil.com"))
    }

    @Test
    fun trustedLocalHost_blocksExternalDomains() {
        assertTrue(RouterSecurityHelper.isTrustedLocalHost("192.168.1.1", "192.168.1.1"))
        assertTrue(RouterSecurityHelper.isTrustedLocalHost("192.168.0.1", "192.168.1.1"))
        assertFalse(RouterSecurityHelper.isTrustedLocalHost("malicious-domain.com", "192.168.1.1"))
        assertFalse(RouterSecurityHelper.isTrustedLocalHost(null, "192.168.1.1"))
        assertFalse(RouterSecurityHelper.isTrustedLocalHost("", "192.168.1.1"))
    }

    @Test
    fun pingInputValidation_blocksMaliciousCommands() {
        assertTrue(RouterSecurityHelper.isValidPingTarget("192.168.1.1"))
        assertTrue(RouterSecurityHelper.isValidPingTarget("google.com"))
        assertFalse(RouterSecurityHelper.isValidPingTarget("8.8.8.8; rm -rf /"))
        assertFalse(RouterSecurityHelper.isValidPingTarget("1.1.1.1 && cat /etc/passwd"))
        assertFalse(RouterSecurityHelper.isValidPingTarget("-c 10 8.8.8.8"))
        assertFalse(RouterSecurityHelper.isValidPingTarget(""))
    }

    @Test
    fun macAddressValidation_acceptsStandardFormats() {
        assertTrue(RouterSecurityHelper.isValidMacAddress("AA:BB:CC:DD:EE:FF"))
        assertTrue(RouterSecurityHelper.isValidMacAddress("00-11-22-33-44-55"))
        assertFalse(RouterSecurityHelper.isValidMacAddress("ZZ:BB:CC:DD:EE:FF"))
        assertFalse(RouterSecurityHelper.isValidMacAddress("invalid-mac"))
    }

    @Test
    fun jsonQuoting_safelyEscapesMaliciousJavaScript() {
        val dangerousInput = "admin\"; alert('xss');\n//"
        val safeQuoted = RouterSecurityHelper.quoteForJs(dangerousInput)

        assertTrue(safeQuoted.startsWith("\""))
        assertTrue(safeQuoted.endsWith("\""))
        assertTrue(safeQuoted.contains("\\\""))
        assertFalse(safeQuoted.contains("\n"))
    }

    @Test
    fun snrHealthEvaluation_classifiesExpectedRanges() {
        assertEquals("ممتاز", RouterSecurityHelper.evaluateSnrHealth("16.1 dB"))
        assertEquals("جيد ومستقر", RouterSecurityHelper.evaluateSnrHealth("11.0 dB"))
        assertEquals("طبيعي / مقبول", RouterSecurityHelper.evaluateSnrHealth("6.0"))
        assertEquals("سيئ (قد يقطع)", RouterSecurityHelper.evaluateSnrHealth("3.5 dB"))
        assertEquals("بانتظار القراءة", RouterSecurityHelper.evaluateSnrHealth(null))
    }
}
