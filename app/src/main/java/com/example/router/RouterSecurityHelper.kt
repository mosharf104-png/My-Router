package com.example.router

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject

/**
 * Security helper for validating local LAN router addresses, inputs, and storing encrypted credentials.
 * Never falls back to plaintext SharedPreferences.
 */
object RouterSecurityHelper {

    private const val PREFS_NAME = "secure_router_prefs"
    private const val KEY_HOST = "router_host"
    private const val KEY_USER = "router_user"
    private const val KEY_PASS = "router_pass"
    private const val KEY_REMEMBER = "router_remember"

    private val IPV4_REGEX = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    private val PING_HOST_REGEX = Regex("^[a-zA-Z0-9.-]+$")
    private val MAC_REGEX = Regex("^([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})$")

    /**
     * Strictly accepts only RFC 1918 private LAN IPv4 addresses (192.168.x.x, 10.x.x.x, 172.16-31.x.x).
     * Blocks loopback, public IPs, hostnames with schemes/paths, and injection payloads.
     */
    fun isValidPrivateLanIp(input: String): Boolean {
        val trimmed = input.trim()
        val match = IPV4_REGEX.matchEntire(trimmed) ?: return false
        val octets = match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return false
        val (a, b, _, d) = octets
        if (d == 0 || d == 255) return false
        return when {
            a == 192 && b == 168 -> true
            a == 10 -> true
            a == 172 && b in 16..31 -> true
            else -> false
        }
    }

    /**
     * Validates a real public/CGNAT IPv4 address for WAN IP display.
     * Rejects header labels (e.g. "MAC Address"), 0.0.0.0, and local 192.168.x.x addresses.
     */
    fun isValidWanIpv4(input: String?): Boolean {
        val trimmed = input?.trim() ?: return false
        val match = IPV4_REGEX.matchEntire(trimmed) ?: return false
        val octets = match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return false
        if (trimmed == "0.0.0.0" || octets[0] == 127) return false
        if (octets[0] == 192 && octets[1] == 168) return false
        return true
    }

    /**
     * Strictly validates any IPv4 address (e.g. DNS servers like 1.1.1.1 / 8.8.8.8 or DHCP pool IPs).
     */
    fun isValidIpv4(input: String?): Boolean {
        val trimmed = input?.trim() ?: return false
        val match = IPV4_REGEX.matchEntire(trimmed) ?: return false
        val octets = match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
        return octets.size == 4 && octets.all { it in 0..255 }
    }

    /**
     * Checks if a parsed URL host matches the configured gateway or a valid private LAN address.
     */
    fun isTrustedLocalHost(host: String?, expectedGateway: String): Boolean {
        if (host.isNullOrBlank()) return false
        val cleanHost = host.trim()
        return cleanHost == expectedGateway.trim() || isValidPrivateLanIp(cleanHost)
    }

    fun isValidPingTarget(input: String): Boolean {
        val trimmed = input.trim()
        if (trimmed.isEmpty() || trimmed.length > 253) return false
        if (trimmed.startsWith("-") || trimmed.startsWith(".") || trimmed.endsWith(".")) return false
        return PING_HOST_REGEX.matches(trimmed)
    }

    fun isValidMacAddress(input: String): Boolean = MAC_REGEX.matches(input.trim())

    /**
     * Normalizes a valid MAC address to uppercase colon-separated form (AA:BB:CC:DD:EE:FF).
     */
    fun normalizeMac(input: String): String =
        input.trim().uppercase().replace("-", ":")

    private val SECRET_KV_REGEX = Regex(
        pattern = "(?i)(password|passwd|pwd|pass|psk|wpapsk|token|onttoken|x\\.x_hw_token|cookie|set-cookie|authorization|secret|sessionid)=([^&\\s\"'\\}\\],]*)"
    )
    private val SECRET_JSON_REGEX = Regex(
        pattern = "(?i)\"(password|passwd|pwd|pass|psk|wpapsk|token|onttoken|cookie|authorization|secret)\"\\s*:\\s*\"[^\"]*\""
    )

    /**
     * Redacts passwords, tokens, cookies, and auth headers before writing text to logs or state.
     */
    fun sanitizeForLog(raw: String): String {
        if (raw.isBlank()) return raw
        val step1 = SECRET_KV_REGEX.replace(raw) { m -> "${m.groupValues[1]}=[REDACTED]" }
        return SECRET_JSON_REGEX.replace(step1) { m -> "\"${m.groupValues[1]}\":\"[REDACTED]\"" }
    }

    /**
     * Safely quotes strings for evaluation inside JavaScript to eliminate XSS/JS injection.
     */
    fun quoteForJs(value: String): String = JSONObject.quote(value)

    private fun openEncryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    data class SavedCredentials(
        val host: String,
        val username: String,
        val password: String,
        val rememberEnabled: Boolean
    )

    fun saveCredentials(context: Context, host: String, username: String, password: String): Result<Unit> {
        return runCatching {
            require(isValidPrivateLanIp(host)) { "عنوان الراوتر يجب أن يكون عنوان شبكة محلية صحيح" }
            val prefs = openEncryptedPrefs(context)
            prefs.edit()
                .putString(KEY_HOST, host.trim())
                .putString(KEY_USER, username.trim())
                .putString(KEY_PASS, password)
                .putBoolean(KEY_REMEMBER, true)
                .apply()
        }
    }

    fun loadCredentials(context: Context, defaultGateway: String): SavedCredentials {
        return try {
            val prefs = openEncryptedPrefs(context)
            val remember = prefs.getBoolean(KEY_REMEMBER, false)
            val savedHost = prefs.getString(KEY_HOST, defaultGateway)
            val validHost = if (!savedHost.isNullOrBlank() && isValidPrivateLanIp(savedHost)) savedHost else defaultGateway
            if (remember) {
                SavedCredentials(
                    host = validHost,
                    username = prefs.getString(KEY_USER, "admin") ?: "admin",
                    password = prefs.getString(KEY_PASS, "") ?: "",
                    rememberEnabled = true
                )
            } else {
                SavedCredentials(host = defaultGateway, username = "admin", password = "", rememberEnabled = false)
            }
        } catch (_: Exception) {
            SavedCredentials(host = defaultGateway, username = "admin", password = "", rememberEnabled = false)
        }
    }

    fun clearCredentials(context: Context): Result<Unit> {
        return runCatching {
            val prefs = openEncryptedPrefs(context)
            prefs.edit().clear().apply()
        }
    }

    /**
     * Normalizes a DSL dB metric string (SNR Margin or Attenuation).
     * Strips redundant "dB" units and converts Huawei TR-069 integer tenths-of-dB
     * (e.g. "145" -> "14.5", since copper VDSL2 SNR/attenuation never uses 145 dB raw).
     */
    fun normalizeDbMetric(raw: String?): String? {
        val clean = raw?.trim()?.replace(",", ".") ?: return null
        if (clean.isEmpty() || clean == "null" || clean == "-" || clean == "--") return null
        val match = Regex("-?\\d+(?:\\.\\d+)?").find(clean) ?: return null
        val token = match.value
        val hasDecimal = token.contains('.')
        val num = token.toDoubleOrNull() ?: return null
        val normalized = if (!hasDecimal && num in 51.0..600.0 && !clean.contains("db", ignoreCase = true)) {
            num / 10.0
        } else {
            num
        }
        return if (normalized % 1.0 == 0.0) {
            normalized.toInt().toString()
        } else {
            String.format(java.util.Locale.US, "%.1f", normalized)
        }
    }

    /**
     * Rejects non-status table header noise (e.g. "STA Index") mistakenly captured as DSL/WAN status.
     */
    fun isValidStatusLabel(raw: String?): Boolean {
        val clean = raw?.trim() ?: return false
        if (clean.isEmpty() || clean.length > 48) return false
        val low = clean.lowercase()
        val forbidden = listOf("index", "sta ", "sta\t", "bssid", "rssi", "mac", "ssid", "channel", "action", "delete")
        if (forbidden.any { low.contains(it) }) return false
        if (low == "sta" || low == "null" || low == "-" || low == "--") return false
        if (clean.all { it.isDigit() }) return false
        return true
    }

    /**
     * Evaluates DSL SNR Margin (Downstream) in dB into a clear Arabic health label.
     * Matches the standard VDSL2 reference scale shown in DashboardTab:
     * >= 15 dB: ممتاز | 10..15 dB: جيد ومستقر | 6..10 dB: طبيعي / مقبول | < 6 dB: سيئ (قد يقطع)
     */
    fun evaluateSnrHealth(snrDownRaw: String?): String {
        val number = normalizeDbMetric(snrDownRaw)?.toDoubleOrNull()
            ?: return "بانتظار القراءة"
        return when {
            number >= 15.0 -> "ممتاز"
            number >= 10.0 -> "جيد ومستقر"
            number >= 6.0 -> "طبيعي / مقبول"
            else -> "سيئ (قد يقطع)"
        }
    }
}
