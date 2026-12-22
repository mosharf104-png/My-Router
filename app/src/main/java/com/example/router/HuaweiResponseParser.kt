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
        val pathLow = path.lowercase()
        val hasMarkers = pathLow.contains("getlanuserdevinfo") ||
            pathLow.contains("userdev") ||
            pathLow.contains("lanuser") ||
            low.contains("userdevice") ||
            low.contains("userdevinfo") ||
            low.contains("mac address") ||
            (low.contains("macaddr") && low.contains("ipaddr"))
        if (!hasMarkers) return Triple(false, emptyList(), "device_page_markers_missing")

        val seen = mutableSetOf<String>()
        val result = mutableListOf<ConnectedDevice>()

        // Branch 1: JSON array or object returned by some DN8245V-56 GetLanUserDevInfo.asp builds
        val trimmed = html.trim()
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            try {
                val arr: JSONArray? = when {
                    trimmed.startsWith("[") -> JSONArray(trimmed)
                    else -> {
                        val obj = JSONObject(trimmed)
                        obj.optJSONArray("devices")
                            ?: obj.optJSONArray("UserDevinfo")
                            ?: obj.optJSONArray("data")
                            ?: obj.optJSONArray("list")
                    }
                }
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val rawMac = item.optString("MacAddr")
                            .ifBlank { item.optString("MACAddress") }
                            .ifBlank { item.optString("mac") }
                            .trim()
                        val rawIp = item.optString("IpAddr")
                            .ifBlank { item.optString("IPAddress") }
                            .ifBlank { item.optString("ip") }
                            .trim()
                        if (!RouterSecurityHelper.isValidMacAddress(rawMac) || rawIp.isEmpty()) continue
                        val normMac = RouterSecurityHelper.normalizeMac(rawMac)
                        if (normMac == "00:00:00:00:00:00" || normMac == "FF:FF:FF:FF:FF:FF") continue
                        val statusRaw = item.optString("DevStatus")
                            .ifBlank { item.optString("Status") }
                            .ifBlank { item.optString("State") }
                            .lowercase()
                        val isActive = !(statusRaw.contains("offline") || statusRaw.contains("inactive") || statusRaw.contains("disconnected") || statusRaw == "down" || statusRaw == "0")
                        if (seen.add(normMac)) {
                            val rawName = item.optString("HostName")
                                .ifBlank { item.optString("Name") }
                                .ifBlank { item.optString("DeviceName") }
                                .ifBlank { item.optString("name") }
                            val rawPort = item.optString("Port")
                                .ifBlank { item.optString("PortID") }
                                .ifBlank { item.optString("DevType") }
                                .ifBlank { item.optString("port") }
                                .lowercase()
                            val connType = when {
                                rawPort.contains("5") || rawPort.contains("wlan5") || rawPort.contains("ssid5") -> "5GHz"
                                rawPort.contains("2.4") || rawPort.contains("wlan1") || rawPort.contains("ssid1") -> "2.4GHz"
                                rawPort.contains("wlan") || rawPort.contains("ssid") || rawPort.contains("wifi") -> "Wi-Fi"
                                rawPort.contains("lan") || rawPort.contains("eth") -> "LAN"
                                else -> "غير محدد"
                            }
                            result.add(
                                ConnectedDevice(
                                    id = normMac,
                                    name = unescapeHuaweiJs(rawName) ?: "جهاز $rawIp",
                                    ipAddress = rawIp,
                                    macAddress = normMac,
                                    connectionType = connType,
                                    isActive = isActive
                                )
                            )
                        } else if (isActive) {
                            val idx = result.indexOfFirst { it.macAddress == normMac }
                            if (idx >= 0) result[idx] = result[idx].copy(isActive = true)
                        }
                    }
                    if (result.isNotEmpty() || arr.length() == 0) {
                        return Triple(true, result, null)
                    }
                }
            } catch (_: Exception) {
                // Fall through to Huawei JS constructor / HTML table parsers
            }
        }

        // Branch 2: Huawei JS constructors ("new USERDevice(...)")
        for (match in USER_DEV_CTOR_REGEX.findAll(html)) {
            val args = QUOTED_ARG_REGEX.findAll(match.groupValues[1])
                .map { (it.groupValues[1].ifEmpty { it.groupValues[2] }).trim() }
                .toList()
            var ip = ""
            var mac = ""
            var port = ""
            var name = ""
            var devStatus = ""
            for (v in args) {
                if (ip.isEmpty() && IPV4_PRIVATE_REGEX.matches(v)) ip = v
                else if (mac.isEmpty() && RouterSecurityHelper.isValidMacAddress(v)) {
                    val norm = RouterSecurityHelper.normalizeMac(v)
                    if (norm != "00:00:00:00:00:00" && norm != "FF:FF:FF:FF:FF:FF") mac = norm
                } else if (devStatus.isEmpty() && Regex("^(online|offline|active|inactive|connected|disconnected)$", RegexOption.IGNORE_CASE).matches(v)) {
                    devStatus = v.lowercase()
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
            if (mac.isNotEmpty() && ip.isNotEmpty()) {
                val isActive = !(devStatus == "offline" || devStatus == "inactive" || devStatus == "disconnected")
                if (seen.add(mac)) {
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
                            connectionType = connType,
                            isActive = isActive
                        )
                    )
                } else if (isActive) {
                    val idx = result.indexOfFirst { it.macAddress == mac }
                    if (idx >= 0) result[idx] = result[idx].copy(isActive = true)
                }
            }
        }

        // Branch 3: Fallback HTML table rows if no JSON/JS constructors were found
        if (result.isEmpty()) {
            for (rowMatch in TABLE_ROW_REGEX.findAll(html)) {
                val rowText = rowMatch.groupValues[1]
                    .replace(TAG_STRIP_REGEX, " | ")
                    .replace(Regex("\\s+"), " ")
                val macHit = MAC_ANY_REGEX.find(rowText)?.value ?: continue
                val normMac = RouterSecurityHelper.normalizeMac(macHit)
                if (normMac == "00:00:00:00:00:00" || normMac == "FF:FF:FF:FF:FF:FF") continue
                val ipHit = IPV4_PRIVATE_REGEX.find(rowText)?.value ?: continue
                val rLow = rowText.lowercase()
                val isActive = !(rLow.contains("offline") || rLow.contains("inactive") || rLow.contains("disconnected"))
                if (seen.add(normMac)) {
                    val cells = rowText.split("|").map { it.trim() }.filter { it.isNotEmpty() }
                    val nameCell = cells.firstOrNull {
                        it != macHit && it != ipHit && it.length in 2..42 && !it.all(Char::isDigit)
                    }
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
                            connectionType = connType,
                            isActive = isActive
                        )
                    )
                } else if (isActive) {
                    val idx = result.indexOfFirst { it.macAddress == normMac }
                    if (idx >= 0) result[idx] = result[idx].copy(isActive = true)
                }
            }
        }

        // Strict guard: a wrapper ASP page (e.g. userdevinfo1.asp) containing NO device table/constructor
        // markers must NEVER be treated as a valid empty list that wipes real cached devices.
        val hasRealListStructure = low.contains("mac address") ||
            low.contains("userdevice") ||
            low.contains("userdevinfo") ||
            low.contains("macaddr") ||
            pathLow.contains("getlanuserdevinfo")
        if (result.isEmpty() && !hasRealListStructure) {
            return Triple(false, emptyList(), "device_wrapper_without_list")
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
        var downRate = matchGroup("(?:DownstreamCurrRate|DownstreamLineRate|DownstreamActualDataRate|ActualDataRateDown|X_HW_DownstreamCurrRate|ds_rate|DownRate)\\s*[:=]\\s*[\"']?(\\d{2,7})")
        var upRate = matchGroup("(?:UpstreamCurrRate|UpstreamLineRate|UpstreamActualDataRate|ActualDataRateUp|X_HW_UpstreamCurrRate|us_rate|UpRate)\\s*[:=]\\s*[\"']?(\\d{2,7})")
        var maxDown = matchGroup("(?:DownstreamMaxRate|AttainableDataRateDown|MaxDownRate|DownstreamAttainableRate)\\s*[:=]\\s*[\"']?(\\d{2,7})")
        var maxUp = matchGroup("(?:UpstreamMaxRate|AttainableDataRateUp|MaxUpRate|UpstreamAttainableRate)\\s*[:=]\\s*[\"']?(\\d{2,7})")
        var snrDown = RouterSecurityHelper.normalizeDbMetric(
            matchGroup("(?:DownstreamNoiseMargin|NoiseMarginDown|SNRDown|DownSNR)\\s*[:=]\\s*[\"']?(-?[\\d.]{1,6})")
        )
        var snrUp = RouterSecurityHelper.normalizeDbMetric(
            matchGroup("(?:UpstreamNoiseMargin|NoiseMarginUp|SNRUp|UpSNR)\\s*[:=]\\s*[\"']?(-?[\\d.]{1,6})")
        )
        var attDown = RouterSecurityHelper.normalizeDbMetric(
            matchGroup("(?:DownstreamAttenuation|LineAttenuationDown|AttenuationDown|DownAttenuation)\\s*[:=]\\s*[\"']?(-?[\\d.]{1,6})")
        )
        var attUp = RouterSecurityHelper.normalizeDbMetric(
            matchGroup("(?:UpstreamAttenuation|LineAttenuationUp|AttenuationUp|UpAttenuation)\\s*[:=]\\s*[\"']?(-?[\\d.]{1,6})")
        )
        var dslStatus = matchGroup("(?:LinkStatus|DslStatus|X_HW_DslStatus|ConnectionStatus)\\s*[:=]\\s*[\"']([^\"']{2,32})[\"']")
            ?.takeIf { RouterSecurityHelper.isValidStatusLabel(it) }
        var wanIp = matchGroup("(?:ExternalIPAddress|IPv4IPAddress|WanIP|IPAddress)\\s*[:=]\\s*[\"'](\\d{1,3}(?:\\.\\d{1,3}){3})[\"']")
            ?.takeIf { RouterSecurityHelper.isValidWanIpv4(it) }

        // HTML table fallback for Huawei DN8245V-56 dslinfo.asp & waninfo_tedata.asp (supports 3-col and 2-col rows)
        val cellRegex = Regex("<(?:td|th)[^>]*>([\\s\\S]*?)</(?:td|th)>", RegexOption.IGNORE_CASE)
        val numRegex = Regex("-?\\d+(?:\\.\\d+)?")
        for (rowMatch in TABLE_ROW_REGEX.findAll(html)) {
            val cells = cellRegex.findAll(rowMatch.groupValues[1])
                .map { it.groupValues[1].replace(TAG_STRIP_REGEX, " ").replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .toList()
            if (cells.size < 2) continue
            val lbl = cells[0].lowercase()
            if (cells.size >= 3) {
                val n1 = numRegex.find(cells[1])?.value
                val n2 = numRegex.find(cells[2])?.value
                when {
                    lbl.contains("actual rate") || lbl.contains("current rate") || lbl.contains("line rate") || lbl.contains("actual data rate") || lbl.contains("curr rate") -> {
                        if (downRate == null && n1 != null) downRate = n1
                        if (upRate == null && n2 != null) upRate = n2
                    }
                    lbl.contains("attainable") || lbl.contains("max rate") || lbl.contains("max data rate") -> {
                        if (maxDown == null && n1 != null) maxDown = n1
                        if (maxUp == null && n2 != null) maxUp = n2
                    }
                    lbl.contains("noise margin") || lbl.contains("snr") -> {
                        if (snrDown == null && n1 != null) snrDown = RouterSecurityHelper.normalizeDbMetric(cells[1])
                        if (snrUp == null && n2 != null) snrUp = RouterSecurityHelper.normalizeDbMetric(cells[2])
                    }
                    lbl.contains("attenuation") -> {
                        if (attDown == null && n1 != null) attDown = RouterSecurityHelper.normalizeDbMetric(cells[1])
                        if (attUp == null && n2 != null) attUp = RouterSecurityHelper.normalizeDbMetric(cells[2])
                    }
                }
            } else {
                val v = cells[1]
                val n = numRegex.find(v)?.value
                when {
                    downRate == null && n != null && lbl.contains("downstream") && lbl.contains("rate") && !lbl.contains("max") && !lbl.contains("attain") -> downRate = n
                    upRate == null && n != null && lbl.contains("upstream") && lbl.contains("rate") && !lbl.contains("max") && !lbl.contains("attain") -> upRate = n
                    maxDown == null && n != null && lbl.contains("downstream") && (lbl.contains("max") || lbl.contains("attain")) -> maxDown = n
                    maxUp == null && n != null && lbl.contains("upstream") && (lbl.contains("max") || lbl.contains("attain")) -> maxUp = n
                    snrDown == null && n != null && lbl.contains("downstream") && (lbl.contains("snr") || lbl.contains("noise") || lbl.contains("safety coefficient")) -> snrDown = RouterSecurityHelper.normalizeDbMetric(v)
                    snrUp == null && n != null && lbl.contains("upstream") && (lbl.contains("snr") || lbl.contains("noise") || lbl.contains("safety coefficient")) -> snrUp = RouterSecurityHelper.normalizeDbMetric(v)
                    attDown == null && n != null && lbl.contains("downstream") && lbl.contains("attenuation") -> attDown = RouterSecurityHelper.normalizeDbMetric(v)
                    attUp == null && n != null && lbl.contains("upstream") && lbl.contains("attenuation") -> attUp = RouterSecurityHelper.normalizeDbMetric(v)
                    dslStatus == null &&
                        (lbl.contains("synchronization status") || lbl.contains("line status") || lbl.contains("dsl status") || lbl.contains("line standard") || lbl.contains("modulation")) &&
                        RouterSecurityHelper.isValidStatusLabel(v) -> dslStatus = v
                    wanIp == null && (lbl.contains("wan ip") || lbl.contains("external ip")) && RouterSecurityHelper.isValidWanIpv4(v) -> wanIp = v
                }
            }
        }

        val pathLow = path.lowercase()
        val is5g = pathLow.contains("?5g") || pathLow.contains("wlan5")
        val is24g = pathLow.contains("?2g") || pathLow.contains("wlan2")
        val ssid = matchGroup("[\"']?ssid[\"']?\\s*[:=]\\s*[\"']([^\"']{1,48})[\"']")
            ?.takeIf { !it.startsWith("InternetGateway") }

        var wifiHidden: Boolean? = null
        var wifi24Hidden: Boolean? = null
        var wifi5Hidden: Boolean? = null
        var wifiEnabled: Boolean? = null
        var wifi24Enabled: Boolean? = null
        var wifi5Enabled: Boolean? = null
        var wifiChannel: String? = null
        var wifi24Channel: String? = null
        var wifi5Channel: String? = null
        var wifiSecurity: String? = null
        var wifi24Security: String? = null
        var wifi5Security: String? = null

        // Check Huawei JS SSIDAdvertisementEnabled (0/false = HIDDEN!)
        val ssidAdvMatch = Regex("SSIDAdvertisementEnabled\\s*[\"']?\\s*[:=]\\s*[\"']?(0|1|true|false)", RegexOption.IGNORE_CASE).find(html)
        if (ssidAdvMatch != null) {
            val v = ssidAdvMatch.groupValues[1].lowercase()
            val h = (v == "0" || v == "false")
            if (is5g) wifi5Hidden = h else if (is24g) wifi24Hidden = h else wifiHidden = h
        }
        val explicitHideMatch = Regex("(?:HideBroadcast|HideSSID)\\s*[\"']?\\s*[:=]\\s*[\"']?(0|1|true|false)", RegexOption.IGNORE_CASE).find(html)
        if (explicitHideMatch != null) {
            val v = explicitHideMatch.groupValues[1].lowercase()
            val h = (v == "1" || v == "true")
            if (is5g && wifi5Hidden == null) wifi5Hidden = h
            else if (is24g && wifi24Hidden == null) wifi24Hidden = h
            else if (wifiHidden == null) wifiHidden = h
        }

        // Parse per-band Huawei stWlan / WlanInfo / WlanBasic JS constructor rows if present
        val wlanObjRegex = Regex("new\\s+(?:stWlan\\w*|WlanInfo\\w*)\\s*\\(([\\s\\S]{10,450}?)\\)", RegexOption.IGNORE_CASE)
        for (wm in wlanObjRegex.findAll(html)) {
            val body = wm.groupValues[1]
            val bLow = body.lowercase()
            val objIs5 = bLow.contains("wlanconfiguration.5") || bLow.contains("wlan5") || bLow.contains("5g")
            val advM = Regex("[\"'](0|1)[\"']\\s*,\\s*[\"'](?:none|basic|wpa|11i|wpa2|wpaand11i)", RegexOption.IGNORE_CASE).find(body)
            val explicitHide = Regex("HideBroadcast\\s*[:=]\\s*[\"']?(0|1|true|false)", RegexOption.IGNORE_CASE).find(body)
            val objHidden: Boolean? = when {
                explicitHide != null -> explicitHide.groupValues[1].let { it == "1" || it.equals("true", true) }
                advM != null -> advM.groupValues[1] == "0"
                else -> null
            }
            if (objHidden != null) {
                if (objIs5 && wifi5Hidden == null) wifi5Hidden = objHidden
                else if (!objIs5 && wifi24Hidden == null) wifi24Hidden = objHidden
            }
        }

        // Check label-aware HTML table rows containing checkbox inputs FIRST (handles #wlHide on WE DN8245V-56!)
        val cbTagRegex = Regex("<input[^>]*type\\s*=\\s*[\"']?checkbox[\"']?[^>]*>", RegexOption.IGNORE_CASE)
        for (rowMatch in TABLE_ROW_REGEX.findAll(html)) {
            val rowHtml = rowMatch.groupValues[1]
            val rowTextLow = rowHtml.replace(TAG_STRIP_REGEX, " ").replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim().lowercase()
            for (cbm in cbTagRegex.findAll(rowHtml)) {
                val tag = cbm.value
                val tagLow = tag.lowercase()
                val isChecked = Regex("\\bchecked\\b", RegexOption.IGNORE_CASE).containsMatchIn(tag)
                val hasHideLabel = Regex("hide|hidden|إخفاء|مخف").containsMatchIn(rowTextLow)
                val hasBcLabel = Regex("broadcast|advertis|enable ssid|بث|إظهار|show").containsMatchIn(rowTextLow)
                val isVisCheckbox = tagLow.contains("hide") || tagLow.contains("broadcast") || tagLow.contains("advertis") || hasHideLabel || hasBcLabel
                if (isVisCheckbox) {
                    val h = when {
                        hasHideLabel && !hasBcLabel -> isChecked
                        hasBcLabel -> !isChecked
                        tagLow.contains("hidebroadcast") || tagLow.contains("hidessid") -> isChecked
                        tagLow.contains("broadcast") || tagLow.contains("advertis") -> !isChecked
                        tagLow.contains("wlhide") -> !isChecked
                        else -> isChecked
                    }
                    if (is5g && wifi5Hidden == null) wifi5Hidden = h
                    else if (is24g && wifi24Hidden == null) wifi24Hidden = h
                    else if (wifiHidden == null) wifiHidden = h
                }
                if (tagLow.contains("enablessid") || tagLow.contains("wlenbl") || tagLow.contains("wl_enable")) {
                    if (is5g && wifi5Enabled == null) wifi5Enabled = isChecked
                    else if (is24g && wifi24Enabled == null) wifi24Enabled = isChecked
                    else if (wifiEnabled == null) wifiEnabled = isChecked
                }
            }
        }

        // Fallback: bare HTML checkboxes outside <tr> rows
        for (cbm in cbTagRegex.findAll(html)) {
            val tag = cbm.value
            val tagLow = tag.lowercase()
            val isChecked = Regex("\\bchecked\\b", RegexOption.IGNORE_CASE).containsMatchIn(tag)
            if (tagLow.contains("hidebroadcast") || tagLow.contains("hidessid") || tagLow.contains("broadcast") || tagLow.contains("advertis") || tagLow.contains("wlhide")) {
                val h = when {
                    tagLow.contains("hidebroadcast") || tagLow.contains("hidessid") -> isChecked
                    else -> !isChecked
                }
                if (is5g && wifi5Hidden == null) wifi5Hidden = h
                else if (is24g && wifi24Hidden == null) wifi24Hidden = h
                else if (wifiHidden == null) wifiHidden = h
            }
            if (tagLow.contains("enablessid") || tagLow.contains("wlenbl") || tagLow.contains("wl_enable")) {
                if (is5g && wifi5Enabled == null) wifi5Enabled = isChecked
                else if (is24g && wifi24Enabled == null) wifi24Enabled = isChecked
                else if (wifiEnabled == null) wifiEnabled = isChecked
            }
        }

        // Parse HTML table rows for Wi-Fi visibility wording (supports both Hide and Broadcast/Advertisement, English & Arabic)
        for (rowMatch in TABLE_ROW_REGEX.findAll(html)) {
            val cells = cellRegex.findAll(rowMatch.groupValues[1])
                .map { it.groupValues[1].replace(TAG_STRIP_REGEX, " ").replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .toList()
            if (cells.size < 2) continue
            val lbl = cells[0].lowercase()
            val valLow = cells[1].lowercase()
            val truthy = valLow in setOf("1", "yes", "on", "true", "enabled", "enable", "hidden", "مخفية", "مخفي", "مفعل", "نعم")
            val falsy = valLow in setOf("0", "no", "off", "false", "disabled", "disable", "visible", "shown", "ظاهرة", "ظاهر", "معطل", "غير مفعل", "مغلق", "إيقاف", "لا")
            if (lbl.contains("hide ssid") || lbl.contains("hide broadcast") || lbl.contains("hidden ssid") || lbl.contains("إخفاء الشبكة")) {
                if (truthy || falsy) {
                    val h = truthy
                    if (is5g) wifi5Hidden = h else if (is24g) wifi24Hidden = h else if (wifiHidden == null) wifiHidden = h
                }
            } else if (lbl.contains("ssid advertisement") || lbl.contains("ssid broadcast") || lbl.contains("broadcast ssid") || lbl.contains("enable broadcast") || lbl.contains("بث الشبكة")) {
                if (truthy || falsy) {
                    val h = falsy
                    if (is5g) wifi5Hidden = h else if (is24g) wifi24Hidden = h else if (wifiHidden == null) wifiHidden = h
                }
            } else if (lbl.contains("visibility") && (valLow.contains("hidden") || valLow.contains("hide") || valLow.contains("visible"))) {
                val h = valLow.contains("hidden") || valLow.contains("hide")
                if (is5g) wifi5Hidden = h else if (is24g) wifi24Hidden = h else if (wifiHidden == null) wifiHidden = h
            } else if (lbl == "channel" || lbl.contains("current channel")) {
                val ch = cells[1]
                if (is5g && wifi5Channel == null) wifi5Channel = ch
                else if (is24g && wifi24Channel == null) wifi24Channel = ch
                else if (wifiChannel == null) wifiChannel = ch
            } else if (lbl.contains("authentication") || lbl.contains("encryption") || lbl.contains("security mode")) {
                val sec = cells[1]
                if (is5g && wifi5Security == null) wifi5Security = sec
                else if (is24g && wifi24Security == null) wifi24Security = sec
                else if (wifiSecurity == null) wifiSecurity = sec
            }
        }

        if (is5g) {
            if (wifi5Hidden == null && wifiHidden != null) wifi5Hidden = wifiHidden
            if (wifiHidden == null && wifi5Hidden != null) wifiHidden = wifi5Hidden
            if (wifi5Enabled == null && wifiEnabled != null) wifi5Enabled = wifiEnabled
            if (wifi5Channel == null && wifiChannel != null) wifi5Channel = wifiChannel
            if (wifi5Security == null && wifiSecurity != null) wifi5Security = wifiSecurity
        } else if (is24g) {
            if (wifi24Hidden == null && wifiHidden != null) wifi24Hidden = wifiHidden
            if (wifiHidden == null && wifi24Hidden != null) wifiHidden = wifi24Hidden
            if (wifi24Enabled == null && wifiEnabled != null) wifi24Enabled = wifiEnabled
            if (wifi24Channel == null && wifiChannel != null) wifi24Channel = wifiChannel
            if (wifi24Security == null && wifiSecurity != null) wifi24Security = wifiSecurity
        }

        val hasAnything = listOf(
            model, hwVer, swVer, serial, uptime, downRate, upRate, maxDown, maxUp,
            snrDown, snrUp, attDown, attUp, dslStatus, wanIp, ssid
        ).any { !it.isNullOrBlank() } || wifiHidden != null || wifi24Hidden != null || wifi5Hidden != null
        if (!hasAnything) return null

        return JSONObject().apply {
            model?.let { put("model", it) }
            hwVer?.let { put("hwVer", it) }
            swVer?.let { put("swVer", it) }
            serial?.let { put("serial", it) }
            uptime?.let { put("uptime", it) }
            downRate?.let { put("downRate", if (it.contains("kbps", true)) it else "$it kbps") }
            upRate?.let { put("upRate", if (it.contains("kbps", true)) it else "$it kbps") }
            maxDown?.let { put("maxDown", if (it.contains("kbps", true)) it else "$it kbps") }
            maxUp?.let { put("maxUp", if (it.contains("kbps", true)) it else "$it kbps") }
            snrDown?.let { put("snrDown", it) }
            snrUp?.let { put("snrUp", it) }
            attDown?.let { put("attDown", it) }
            attUp?.let { put("attUp", it) }
            dslStatus?.let { put("dslStatus", it) }
            wanIp?.let { put("wanIp", it) }
            if (ssid != null) {
                if (is5g) {
                    put("wifi5Ssid", ssid)
                    put("wifiPageBand", "5GHz")
                } else {
                    put("wifi24Ssid", ssid)
                    if (is24g) put("wifiPageBand", "2.4GHz")
                }
            } else if (is5g) {
                put("wifiPageBand", "5GHz")
            } else if (is24g) {
                put("wifiPageBand", "2.4GHz")
            }
            wifiEnabled?.let { put("wifiEnabled", it) }
            wifi24Enabled?.let { put("wifi24Enabled", it) }
            wifi5Enabled?.let { put("wifi5Enabled", it) }
            wifiHidden?.let { put("wifiHidden", it) }
            wifi24Hidden?.let { put("wifi24Hidden", it) }
            wifi5Hidden?.let { put("wifi5Hidden", it) }
            wifiChannel?.let { put("wifiChannel", it) }
            wifi24Channel?.let { put("wifi24Channel", it) }
            wifi5Channel?.let { put("wifi5Channel", it) }
            wifiSecurity?.let { put("wifiSecurity", it) }
            wifi24Security?.let { put("wifi24Security", it) }
            wifi5Security?.let { put("wifi5Security", it) }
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
