package com.example.router

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure Kotlin parser for raw same-origin HTML/ASP responses fetched concurrently from a
 * WE Huawei DN8245V-56 session. Enables parallel read sync and deterministic unit testing.
 * Contains ZERO mock/placeholder values.
 */
object HuaweiResponseParser {

    private val MAC_ANY_REGEX = Regex("([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})")
    private val IPV4_PRIVATE_REGEX = Regex("\\b(?:192\\.168|10\\.|172\\.(?:1[6-9]|2\\d|3[01]))\\.\\d{1,3}\\.\\d{1,3}\\b")
    private val HEX_ESCAPE_REGEX = Regex("\\\\x([0-9A-Fa-f]{2})")
    private val USER_DEV_CTOR_REGEX = Regex("new\\s+(?:USERDevice|UserDevinfo|UserDevInfo|LanHost)\\s*\\(([\\s\\S]*?)\\)", RegexOption.IGNORE_CASE)
    private val QUOTED_ARG_REGEX = Regex("\"([^\"]*)\"|'([^']*)'")
    private val TABLE_ROW_REGEX = Regex("<tr[^>]*>([\\s\\S]*?)</tr>", RegexOption.IGNORE_CASE)
    private val TAG_STRIP_REGEX = Regex("<[^>]+>")

    fun unescapeHuaweiJs(input: String?): String? {
        if (input.isNullOrBlank()) return null
        return HEX_ESCAPE_REGEX.replace(input) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }.replace("&nbsp;", " ").replace("&amp;", "&").trim().takeIf { it.isNotEmpty() }
    }

    fun isLoginHtml(html: String): Boolean {
        val low = html.lowercase()
        val hasPass = low.contains("type=\"password\"") || low.contains("type='password'")
        val hasWeLogin = (low.contains("forget password") && low.contains("log in")) ||
            (low.contains("default login password") && low.contains("user name"))
        return hasPass && (hasWeLogin || low.contains("txt_password") || low.contains("loginbutton"))
    }

    fun parseDevicesFromResponse(path: String, html: String): Triple<Boolean, List<ConnectedDevice>, String?> {
        if (html.isBlank()) return Triple(false, emptyList(), "empty_response")
        if (isLoginHtml(html)) return Triple(false, emptyList(), "login_redirect")

        val low = html.lowercase()
        val hasMarkers = path.lowercase().contains("userdev") ||
            path.lowercase().contains("lanuser") ||
            low.contains("userdevice") ||
            low.contains("userdevinfo") ||
            low.contains("mac address")
        if (!hasMarkers) return Triple(false, emptyList(), "device_page_markers_missing")

        val seen = mutableSetOf<String>()
        val result = mutableListOf<ConnectedDevice>()

        for (match in USER_DEV_CTOR_REGEX.findAll(html)) {
            val args = QUOTED_ARG_REGEX.findAll(match.groupValues[1])
                .map { (it.groupValues[1].ifEmpty { it.groupValues[2] }).trim() }
                .toList()
            var ip = ""
            var mac = ""
            var port = ""
            var name = ""
            for (v in args) {
                if (ip.isEmpty() && IPV4_PRIVATE_REGEX.matches(v)) ip = v
                else if (mac.isEmpty() && RouterSecurityHelper.isValidMacAddress(v)) {
                    val norm = RouterSecurityHelper.normalizeMac(v)
                    if (norm != "00:00:00:00:00:00" && norm != "FF:FF:FF:FF:FF:FF") mac = norm
                } else if (port.isEmpty() && Regex("ssid|wlan|lan|eth|wifi|5g|2\\.4", RegexOption.IGNORE_CASE).containsMatchIn(v)) {
                    port = v
                } else if (
                    name.isEmpty() && v.length in 2..42 &&
                    !Regex("^(online|offline|active|inactive|dhcp|static|\\d+|br\\d+|InternetGateway)", RegexOption.IGNORE_CASE).containsMatchIn(v) &&
                    !v.contains('.') && !v.contains(':')
                ) {
                    name = v
                }
            }
            if (mac.isNotEmpty() && ip.isNotEmpty() && seen.add(mac)) {
                val pLow = port.lowercase()
                val connType = when {
                    pLow.contains("5") || pLow.contains("wlan5") || pLow.contains("ssid5") -> "5GHz"
                    pLow.contains("2.4") || pLow.contains("wlan1") || pLow.contains("ssid1") -> "2.4GHz"
                    pLow.contains("wlan") || pLow.contains("ssid") || pLow.contains("wifi") -> "Wi-Fi"
                    pLow.contains("lan") || pLow.contains("eth") -> "LAN"
                    else -> "غير محدد"
                }
                result.add(
                    ConnectedDevice(
                        id = mac,
                        name = unescapeHuaweiJs(name) ?: "جهاز $ip",
                        ipAddress = ip,
                        macAddress = mac,
                        connectionType = connType
                    )
                )
            }
        }

        // Fallback: parse HTML table rows if no JS constructors were found
        if (result.isEmpty()) {
            for (rowMatch in TABLE_ROW_REGEX.findAll(html)) {
                val rowText = rowMatch.groupValues[1]
                    .replace(TAG_STRIP_REGEX, " | ")
                    .replace(Regex("\\s+"), " ")
                val macHit = MAC_ANY_REGEX.find(rowText)?.value ?: continue
                val normMac = RouterSecurityHelper.normalizeMac(macHit)
                if (normMac == "00:00:00:00:00:00" || normMac == "FF:FF:FF:FF:FF:FF") continue
                val ipHit = IPV4_PRIVATE_REGEX.find(rowText)?.value ?: continue
                if (seen.add(normMac)) {
                    val cells = rowText.split("|").map { it.trim() }.filter { it.isNotEmpty() }
                    val nameCell = cells.firstOrNull {
                        it != macHit && it != ipHit && it.length in 2..42 && !it.all(Char::isDigit)
                    }
                    val rLow = rowText.lowercase()
                    val connType = when {
                        rLow.contains("5g") || rLow.contains("wlan5") -> "5GHz"
                        rLow.contains("2.4") || rLow.contains("wlan1") || rLow.contains("ssid1") -> "2.4GHz"
                        rLow.contains("wlan") || rLow.contains("ssid") -> "Wi-Fi"
                        rLow.contains("lan") || rLow.contains("eth") -> "LAN"
                        else -> "غير محدد"
                    }
                    result.add(
                        ConnectedDevice(
                            id = normMac,
                            name = unescapeHuaweiJs(nameCell) ?: "جهاز $ipHit",
                            ipAddress = ipHit,
                            macAddress = normMac,
                            connectionType = connType
                        )
                    )
                }
            }
        }

        return Triple(true, result, null)
    }

    /**
     * Converts a raw Huawei Device/DSL/WAN/Wi-Fi HTML response into the JSON schema expected
     * by RouterManager.applyExtractedRouterJson(...).
     */
    fun parseGenericMetricsToJson(path: String, html: String): JSONObject? {
        if (html.isBlank() || isLoginHtml(html)) return null

        fun matchGroup(pattern: String): String? =
            Regex(pattern, RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)
                ?.let { unescapeHuaweiJs(it) }

        val model = matchGroup("(?:ProductClass|ModelName|devModel)\\s*[:=]\\s*[\"']([^\"']{3,40})[\"']")
        val hwVer = matchGroup("(?:HardwareVersion|hwVer)\\s*[:=]\\s*[\"']([^\"']{2,40})[\"']")
        val swVer = matchGroup("(?:SoftwareVersion|swVer)\\s*[:=]\\s*[\"']([^\"']{3,60})[\"']")
        val serial = matchGroup("(?:SerialNumber|devSN|ontSN)\\s*[:=]\\s*[\"']([A-Za-z0-9\\-]{6,40})[\"']")
        val uptime = matchGroup("UpTime\\s*[:=]\\s*[\"']?(\\d{1,12})")?.let { "${it}s" }
        val downRate = matchGroup("DownstreamCurrRate\\s*[:=]\\s*[\"']?(\\d{2,7})")
        val upRate = matchGroup("UpstreamCurrRate\\s*[:=]\\s*[\"']?(\\d{2,7})")
        val maxDown = matchGroup("DownstreamMaxRate\\s*[:=]\\s*[\"']?(\\d{2,7})")
        val maxUp = matchGroup("UpstreamMaxRate\\s*[:=]\\s*[\"']?(\\d{2,7})")
        val snrDown = matchGroup("DownstreamNoiseMargin\\s*[:=]\\s*[\"']?([\\d.]{1,6})")
        val snrUp = matchGroup("UpstreamNoiseMargin\\s*[:=]\\s*[\"']?([\\d.]{1,6})")
        val attDown = matchGroup("DownstreamAttenuation\\s*[:=]\\s*[\"']?([\\d.]{1,6})")
        val attUp = matchGroup("UpstreamAttenuation\\s*[:=]\\s*[\"']?([\\d.]{1,6})")
        val wanIpCand = matchGroup("ExternalIPAddress\\s*[:=]\\s*[\"'](\\d{1,3}(?:\\.\\d{1,3}){3})[\"']")
        val wanIp = wanIpCand?.takeIf { it != "0.0.0.0" && !it.startsWith("192.168.") }

        val pathLow = path.lowercase()
        val is5g = pathLow.contains("?5g") || pathLow.contains("wlan5")
        val is24g = pathLow.contains("?2g") || pathLow.contains("wlan2")
        val ssid = matchGroup("[\"']?ssid[\"']?\\s*[:=]\\s*[\"']([^\"']{1,48})[\"']")
            ?.takeIf { !it.startsWith("InternetGateway") }

        val hasAnything = listOf(
            model, hwVer, swVer, serial, uptime, downRate, upRate, maxDown, maxUp,
            snrDown, snrUp, attDown, attUp, wanIp, ssid
        ).any { !it.isNullOrBlank() }
        if (!hasAnything) return null

        return JSONObject().apply {
            model?.let { put("model", it) }
            hwVer?.let { put("hwVer", it) }
            swVer?.let { put("swVer", it) }
            serial?.let { put("serial", it) }
            uptime?.let { put("uptime", it) }
            downRate?.let { put("downRate", "$it kbps") }
            upRate?.let { put("upRate", "$it kbps") }
            maxDown?.let { put("maxDown", "$it kbps") }
            maxUp?.let { put("maxUp", "$it kbps") }
            snrDown?.let { put("snrDown", it) }
            snrUp?.let { put("snrUp", it) }
            attDown?.let { put("attDown", it) }
            attUp?.let { put("attUp", it) }
            wanIp?.let { put("wanIp", it) }
            if (ssid != null) {
                if (is5g) {
                    put("wifi5Ssid", ssid)
                    put("wifiPageBand", "5GHz")
                } else {
                    put("wifi24Ssid", ssid)
                    if (is24g) put("wifiPageBand", "2.4GHz")
                }
            }
            put("docsScanned", 1)
            put("rowsScanned", 1)
            put("pageUrl", path)
            put("pageFound", true)
        }
    }

    /**
     * Parses raw MAC Filter HTML/ASP into the strict JSON schema used by RouterManager.applyMacFilterExtraction.
     */
    fun parseMacFilterToJson(path: String, html: String): String {
        if (html.isBlank()) {
            return JSONObject().put("pageFound", false).put("parseError", "empty_response").toString()
        }
        if (isLoginHtml(html)) {
            return JSONObject().put("pageFound", false).put("parseError", "login_redirect").toString()
        }
        val low = html.lowercase()
        val hasMarkers = path.lowercase().contains("macfilter") ||
            low.contains("enablefilter") ||
            low.contains("filtermode") ||
            low.contains("sourcemacaddress") ||
            low.contains("mac filter")
        if (!hasMarkers) {
            return JSONObject().put("pageFound", false).put("parseError", "mac_filter_page_markers_missing").toString()
        }

        val enabled: Boolean? = Regex("(?:enableFilter|MacFilterEnable|EnableMacFilter)\\s*=\\s*[\"']?([01]|true|false)", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.let { v ->
                v == "1" || v.equals("true", ignoreCase = true)
            }

        val supported = mutableListOf<String>()
        if (Regex("blacklist|deny|forbid|discard", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
            supported.add("blacklist")
        }
        if (Regex("whitelist|allow|permit|accept", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
            supported.add("whitelist")
        }

        val modeVal = Regex("(?:FilterMode|Mode)\\s*=\\s*[\"']?(\\d|black|white|blacklist|whitelist)", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.lowercase()
        val currentMode = when (modeVal) {
            "0", "black", "blacklist" -> "blacklist"
            "1", "white", "whitelist" -> "whitelist"
            else -> "unknown"
        }

        val rulesArr = JSONArray()
        val seen = mutableSetOf<String>()
        val macCtor = Regex("new\\s+(?:MacFilter|WlanMacFilter|stMacFilter|Macfilter)\\s*\\(([\\s\\S]*?)\\)", RegexOption.IGNORE_CASE)
        for (m in macCtor.findAll(html)) {
            val args = QUOTED_ARG_REGEX.findAll(m.groupValues[1])
                .map { (it.groupValues[1].ifEmpty { it.groupValues[2] }).trim() }
                .toList()
            val mac = args.firstOrNull { RouterSecurityHelper.isValidMacAddress(it) } ?: continue
            val norm = RouterSecurityHelper.normalizeMac(mac)
            if (norm == "00:00:00:00:00:00" || norm == "FF:FF:FF:FF:FF:FF") continue
            if (seen.add(norm)) {
                val label = args.firstOrNull { it != mac && it.length in 2..32 && !it.startsWith("InternetGateway") } ?: ""
                rulesArr.put(JSONObject().put("mac", norm).put("label", label))
            }
        }

        return JSONObject()
            .put("pageFound", true)
            .put("parseError", JSONObject.NULL)
            .put("enabled", enabled ?: JSONObject.NULL)
            .put("currentMode", currentMode)
            .put("rawModeLabel", modeVal ?: JSONObject.NULL)
            .put("supportedModes", JSONArray(supported))
            .put("rules", rulesArr)
            .toString()
    }
}
