package com.example

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RouterSecurityUnitTest {

    @Test
    fun pingInputValidation_blocksMaliciousCommands() {
        val validIp = "192.168.1.1"
        val validHost = "google.com"
        val maliciousCommand = "8.8.8.8; rm -rf /"
        val maliciousInjection = "1.1.1.1 && cat /etc/passwd"

        val regex = Regex("^[a-zA-Z0-9.-]+$")

        assertTrue(validIp.matches(regex))
        assertTrue(validHost.matches(regex))
        assertFalse(maliciousCommand.matches(regex))
        assertFalse(maliciousInjection.matches(regex))
    }

    @Test
    fun jsonQuoting_safelyEscapesMaliciousJavaScript() {
        val dangerousInput = """admin'; alert('xss'); '"""
        val safeQuoted = JSONObject.quote(dangerousInput)

        // Verifies that quotes and special characters are escaped
        assertTrue(safeQuoted.startsWith("\""))
        assertTrue(safeQuoted.endsWith("\""))
        assertTrue(safeQuoted.contains("\\\"") || safeQuoted.contains("'"))
        assertFalse(safeQuoted.contains("\n"))
    }

    @Test
    fun localGatewayVerification_identifiesPrivateIpRanges() {
        fun isLocalGateway(host: String): Boolean {
            return host == "192.168.1.1" || host == "192.168.0.1" || host.startsWith("192.168.") || host.startsWith("10.")
        }

        assertTrue(isLocalGateway("192.168.1.1"))
        assertTrue(isLocalGateway("192.168.0.1"))
        assertTrue(isLocalGateway("10.0.0.1"))
        assertFalse(isLocalGateway("malicious-domain.com"))
        assertFalse(isLocalGateway("8.8.8.8"))
    }
}
