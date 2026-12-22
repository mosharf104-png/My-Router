package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.router.ConnectedDevice
import com.example.router.HuaweiResponseParser
import com.example.router.HuaweiSessionEngine
import com.example.router.MacFilterMode
import com.example.router.MacFilterRule
import com.example.router.MacFilterState
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.router.RouterSecurityHelper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Pinned to API 36 for Robolectric 4.16.1 compatibility
class RouterCommandLogicTest {

    @Test
    fun `normalizeMac and isMacBlocked handle case and dash separators`() {
        val state = MacFilterState(
            pageFound = true,
            enabled = true,
            currentMode = MacFilterMode.BLACKLIST,
            rules = listOf(MacFilterRule(macAddress = "aa-bb-cc-11-22-33", label = "Phone"))
        )
        assertEquals("AA:BB:CC:11:22:33", RouterSecurityHelper.normalizeMac("aa-bb-cc-11-22-33"))
        assertTrue(state.isMacBlocked("AA:BB:CC:11:22:33"))
        assertTrue(state.isMacBlocked("aa:bb:cc:11:22:33"))
        assertTrue(state.isMacBlocked("aa-bb-cc-11-22-33"))
        assertFalse(state.isMacBlocked("AA:BB:CC:11:22:34"))
    }

    @Test
    fun `sanitizeForLog redacts passwords tokens cookies and json secrets`() {
        val formBody = "user=admin&password=SuperSecret123&x.X_HW_Token=abc999xyz&onttoken=tok123&Cookie=sid=secret"
        val cleanForm = RouterSecurityHelper.sanitizeForLog(formBody)
        assertFalse(cleanForm.contains("SuperSecret123"))
        assertFalse(cleanForm.contains("abc999xyz"))
        assertFalse(cleanForm.contains("tok123"))
        assertTrue(cleanForm.contains("password=[REDACTED]"))
        assertTrue(cleanForm.contains("x.X_HW_Token=[REDACTED]"))
        assertTrue(cleanForm.contains("onttoken=[REDACTED]"))
        assertTrue(cleanForm.contains("Cookie=[REDACTED]"))

        val jsonBody = """{"ssid":"WE_Home","psk":"MyWifiPass99","token":"hdr_tok_77","password":"pw1"}"""
        val cleanJson = RouterSecurityHelper.sanitizeForLog(jsonBody)
        assertFalse(cleanJson.contains("MyWifiPass99"))
        assertFalse(cleanJson.contains("hdr_tok_77"))
        assertFalse(cleanJson.contains("pw1"))
        assertTrue(cleanJson.contains("\"ssid\":\"WE_Home\""))
        assertTrue(cleanJson.contains("\"psk\":\"[REDACTED]\""))
        assertTrue(cleanJson.contains("\"token\":\"[REDACTED]\""))
        assertTrue(cleanJson.contains("\"password\":\"[REDACTED]\""))
    }

    @Test
    fun `parseMacFilterToJson distinguishes empty valid from missing markers and login redirect`() {
        val emptyValidHtml = """
            <html><head><title>MAC Filter</title></head>
            <script>
              var enableFilter = 1;
              var FilterMode = 0;
              var options = "Blacklist";
            </script>
            <body><div id="EnableMacFilter"></div></body></html>
        """.trimIndent()

        val emptyObj = JSONObject(HuaweiResponseParser.parseMacFilterToJson("/html/bbsp/wlanmacfilter/wlanmacfilter.asp", emptyValidHtml))
        assertTrue(emptyObj.getBoolean("pageFound"))
        assertTrue(emptyObj.isNull("parseError"))
        assertTrue(emptyObj.getBoolean("enabled"))
        assertEquals("blacklist", emptyObj.getString("currentMode"))
        assertEquals(0, emptyObj.getJSONArray("rules").length())
        assertEquals(1, emptyObj.getJSONArray("supportedModes").length())
        assertEquals("blacklist", emptyObj.getJSONArray("supportedModes").getString(0))

        val missingMarkers = "<html><body><h1>Welcome</h1></body></html>"
        val missObj = JSONObject(HuaweiResponseParser.parseMacFilterToJson("/index.asp", missingMarkers))
        assertFalse(missObj.getBoolean("pageFound"))
        assertEquals("mac_filter_page_markers_missing", missObj.getString("parseError"))

        val loginHtml = """
            <html><body>
              <input type="text" id="txt_Username" />
              <input type="password" id="txt_Password" />
              <button id="loginbutton">Log In</button>
              <a href="#">Forget password</a>
            </body></html>
        """.trimIndent()
        val loginObj = JSONObject(HuaweiResponseParser.parseMacFilterToJson("/html/bbsp/wlanmacfilter/wlanmacfilter.asp", loginHtml))
        assertFalse(loginObj.getBoolean("pageFound"))
        assertEquals("login_redirect", loginObj.getString("parseError"))
    }

    @Test
    fun `parseMacFilterToJson detects dual mode blacklist and whitelist with rules`() {
        val dualHtml = """
            <html><script>
              var enableFilter = 0;
              var FilterMode = 1;
              var modes = "Blacklist / Whitelist";
              var macs = new Array(
                new MacFilter("InternetGatewayDevice.X.1", "aa:bb:cc:dd:ee:01", "Laptop"),
                new MacFilter("InternetGatewayDevice.X.2", "11-22-33-44-55-66", "TV"),
                null
              );
            </script></html>
        """.trimIndent()

        val obj = JSONObject(HuaweiResponseParser.parseMacFilterToJson("/html/bbsp/wlanmacfilter/wlanmacfilter.asp", dualHtml))
        assertTrue(obj.getBoolean("pageFound"))
        assertFalse(obj.getBoolean("enabled"))
        assertEquals("whitelist", obj.getString("currentMode"))
        val supported = obj.getJSONArray("supportedModes")
        assertEquals(2, supported.length())
        assertEquals("blacklist", supported.getString(0))
        assertEquals("whitelist", supported.getString(1))
        val rules = obj.getJSONArray("rules")
        assertEquals(2, rules.length())
        assertEquals("AA:BB:CC:DD:EE:01", rules.getJSONObject(0).getString("mac"))
        assertEquals("11:22:33:44:55:66", rules.getJSONObject(1).getString("mac"))
    }

    @Test
    fun `parseDevicesFromResponse handles USERDevice table fallback empty valid and login`() {
        val jsDevicesHtml = """
            <script>
              var UserDevinfo = new Array(
                new USERDevice("InternetGatewayDevice.1","192.168.1.25","aa:11:22:33:44:55","LAN1","ONLINE","MyLaptop"),
                new USERDevice("InternetGatewayDevice.2","192.168.1.30","bb:11:22:33:44:66","SSID5","ONLINE","Phone5G"),
                null
              );
            </script>
        """.trimIndent()
        val (foundJs, devsJs, errJs) = HuaweiResponseParser.parseDevicesFromResponse("/html/bbsp/userdevinfo/userdevinfo.asp", jsDevicesHtml)
        assertTrue(foundJs)
        assertNull(errJs)
        assertEquals(2, devsJs.size)
        assertEquals("AA:11:22:33:44:55", devsJs[0].macAddress)
        assertEquals("LAN", devsJs[0].connectionType)
        assertEquals("5GHz", devsJs[1].connectionType)

        val tableHtml = """
            <table>
              <tr><th>Name</th><th>IP</th><th>MAC Address</th><th>Port</th></tr>
              <tr><td>LivingTV</td><td>192.168.1.44</td><td>cc-dd-ee-11-22-33</td><td>SSID1</td></tr>
            </table>
        """.trimIndent()
        val (foundTbl, devsTbl, errTbl) = HuaweiResponseParser.parseDevicesFromResponse("/html/bbsp/userdevinfo/userdevinfo.asp", tableHtml)
        assertTrue(foundTbl)
        assertNull(errTbl)
        assertEquals(1, devsTbl.size)
        assertEquals("CC:DD:EE:11:22:33", devsTbl[0].macAddress)
        assertEquals("2.4GHz", devsTbl[0].connectionType)

        val emptyDevicesHtml = "<html><body><table><tr><th>MAC Address</th></tr></table></body></html>"
        val (foundEmpty, devsEmpty, errEmpty) = HuaweiResponseParser.parseDevicesFromResponse("/html/bbsp/userdevinfo/userdevinfo.asp", emptyDevicesHtml)
        assertTrue(foundEmpty)
        assertNull(errEmpty)
        assertTrue(devsEmpty.isEmpty())

        val loginHtml = """<input type="password" id="txt_Password" /><button id="loginbutton">Log In</button>"""
        val (foundLogin, _, errLogin) = HuaweiResponseParser.parseDevicesFromResponse("/html/bbsp/userdevinfo/userdevinfo.asp", loginHtml)
        assertFalse(foundLogin)
        assertEquals("login_redirect", errLogin)
    }

    @Test
    fun `applyMacFilterExtraction clears on valid empty and preserves stale on failure`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = RouterManager(context)
        try {
            val initialJson = JSONObject()
                .put("pageFound", true)
                .put("parseError", JSONObject.NULL)
                .put("enabled", true)
                .put("currentMode", "blacklist")
                .put("supportedModes", org.json.JSONArray(listOf("blacklist")))
                .put(
                    "rules",
                    org.json.JSONArray().put(JSONObject().put("mac", "AA:BB:CC:11:22:33").put("label", "Blocked"))
                )
                .toString()
            val s1 = manager.applyMacFilterExtraction(initialJson)
            assertFalse(s1.isStale)
            assertEquals(1, s1.rules.size)

            // Failure preserves cached rule and marks isStale = true
            val failJson = JSONObject()
                .put("pageFound", false)
                .put("parseError", "network_timeout")
                .toString()
            val s2 = manager.applyMacFilterExtraction(failJson)
            assertTrue(s2.isStale)
            assertEquals("network_timeout", s2.errorMessage)
            assertEquals(1, s2.rules.size)
            assertEquals("AA:BB:CC:11:22:33", s2.rules.first().macAddress)

            // Valid empty page clears cached rules and clears stale flag
            val emptyValidJson = JSONObject()
                .put("pageFound", true)
                .put("parseError", JSONObject.NULL)
                .put("enabled", true)
                .put("currentMode", "blacklist")
                .put("supportedModes", org.json.JSONArray(listOf("blacklist")))
                .put("rules", org.json.JSONArray())
                .toString()
            val s3 = manager.applyMacFilterExtraction(emptyValidJson)
            assertFalse(s3.isStale)
            assertNull(s3.errorMessage)
            assertTrue(s3.rules.isEmpty())
            assertTrue(manager.macFilterRules.value.isEmpty())
        } finally {
            manager.dispose()
        }
    }

    @Test
    fun `applyConnectedDevicesExtraction clears on valid empty and preserves stale on failure`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = RouterManager(context)
        try {
            val sample = listOf(
                ConnectedDevice("AA:00:00:00:00:01", "Phone", "192.168.1.5", "AA:00:00:00:00:01", "5GHz")
            )
            manager.applyConnectedDevicesExtraction(sample, pageFound = true, parseError = null)
            assertEquals(1, manager.connectedDevices.value.size)
            assertFalse(manager.devicesIsStale.value)

            // Failure preserves cached devices and marks stale
            manager.applyConnectedDevicesExtraction(emptyList(), pageFound = false, parseError = "parse_failed")
            assertEquals(1, manager.connectedDevices.value.size)
            assertTrue(manager.devicesIsStale.value)
            assertEquals("parse_failed", manager.devicesErrorMessage.value)

            // Valid empty clears cached devices and clears stale flag
            manager.applyConnectedDevicesExtraction(emptyList(), pageFound = true, parseError = null)
            assertTrue(manager.connectedDevices.value.isEmpty())
            assertFalse(manager.devicesIsStale.value)
            assertNull(manager.devicesErrorMessage.value)
        } finally {
            manager.dispose()
        }
    }

    @Test
    fun `resolveCandidatePaths for reboot only allows official reset paths`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = RouterManager(context)
        val engine = HuaweiSessionEngine(context, manager)
        try {
            val rebootPaths = engine.resolveCandidatePaths(RouterPageTarget.REBOOT)
            assertEquals(
                listOf(
                    "/html/ssmp/devicemanagement/devicemanagement.asp",
                    "/html/ssmp/reset/reset_tedata.asp",
                    "/html/ssmp/reset/reset.asp",
                    "/html/ssmp/reboot/reboot.asp",
                    "/html/ssmp/reboot/reboot_tedata.asp",
                    "/html/ssmp/maintain/reboot.asp",
                    "/html/ssmp/devicereset/reset.asp"
                ),
                rebootPaths
            )
            val forbidden = listOf("factory", "restore", "default", "cfgfile")
            assertTrue(rebootPaths.none { path -> forbidden.any { path.contains(it, ignoreCase = true) } })
        } finally {
            engine.dispose()
            manager.dispose()
        }
    }

    @Test
    fun `parseDevicesFromResponse supports json arrays and rejects empty wrapper pages`() {
        val jsonPayload = """
            [{"IpAddr":"192.168.1.20","MacAddr":"aa:bb:cc:11:22:99","HostName":"Galaxy-S24","Port":"SSID5"}]
        """.trimIndent()
        val (foundJson, devsJson, errJson) = HuaweiResponseParser.parseDevicesFromResponse(
            "/html/bbsp/common/GetLanUserDevInfo.asp",
            jsonPayload
        )
        assertTrue(foundJson)
        assertNull(errJson)
        assertEquals(1, devsJson.size)
        assertEquals("Galaxy-S24", devsJson[0].name)
        assertEquals("5GHz", devsJson[0].connectionType)
        assertEquals("AA:BB:CC:11:22:99", devsJson[0].macAddress)

        // A wrapper page like userdevinfo1.asp without a real table/constructor must NOT wipe cached devices
        val wrapperHtml = "<html><body><table><tr><td>Loading...</td></tr></table></body></html>"
        val (foundWrap, devsWrap, errWrap) = HuaweiResponseParser.parseDevicesFromResponse(
            "/html/bbsp/userdevinfo/userdevinfo1.asp",
            wrapperHtml
        )
        assertFalse(foundWrap)
        assertTrue(devsWrap.isEmpty())
        assertEquals("device_wrapper_without_list", errWrap)
    }

    @Test
    fun `parseGenericMetricsToJson extracts VDSL2 download upload max SNR and attenuation`() {
        val dslHtml = """
            <script>
              var DownstreamCurrRate = 30720;
              var UpstreamCurrRate = 3072;
              var DownstreamMaxRate = 65000;
              var UpstreamMaxRate = 12000;
              var DownstreamNoiseMargin = 14.5;
              var UpstreamNoiseMargin = 11.2;
              var DownstreamAttenuation = 8.4;
              var UpstreamAttenuation = 5.1;
              var LinkStatus = "Up";
            </script>
        """.trimIndent()
        val json = HuaweiResponseParser.parseGenericMetricsToJson("/html/amp/dslinfo/dslinfo.asp", dslHtml)
        assertEquals("30720 kbps", json?.getString("downRate"))
        assertEquals("3072 kbps", json?.getString("upRate"))
        assertEquals("65000 kbps", json?.getString("maxDown"))
        assertEquals("12000 kbps", json?.getString("maxUp"))
        assertEquals("14.5", json?.getString("snrDown"))
        assertEquals("11.2", json?.getString("snrUp"))
        assertEquals("8.4", json?.getString("attDown"))
        assertEquals("5.1", json?.getString("attUp"))
        assertEquals("Up", json?.getString("dslStatus"))
    }

    @Test
    fun `isValidWanIpv4 rejects MAC Address header label LAN and zero IPs`() {
        assertFalse(RouterSecurityHelper.isValidWanIpv4("MAC Address"))
        assertFalse(RouterSecurityHelper.isValidWanIpv4("0.0.0.0"))
        assertFalse(RouterSecurityHelper.isValidWanIpv4("192.168.1.15"))
        assertFalse(RouterSecurityHelper.isValidWanIpv4("127.0.0.1"))
        assertFalse(RouterSecurityHelper.isValidWanIpv4(null))
        assertTrue(RouterSecurityHelper.isValidWanIpv4("197.45.12.8"))
        assertTrue(RouterSecurityHelper.isValidWanIpv4("100.64.10.2"))
    }

    @Test
    fun `devices deduplicate preferring active and parse online vs offline status`() {
        val jsHtml = """
            <script>
              var UserDevinfo = new Array(
                new USERDevice("IGD.1","192.168.1.10","aa:bb:cc:00:00:01","SSID5","OFFLINE","PhoneOld"),
                new USERDevice("IGD.2","192.168.1.10","AA-BB-CC-00-00-01","SSID5","ONLINE","PhoneNow"),
                new USERDevice("IGD.3","192.168.1.11","aa:bb:cc:00:00:02","LAN1","OFFLINE","PC"),
                null
              );
            </script>
        """.trimIndent()
        val (found, devs, err) = HuaweiResponseParser.parseDevicesFromResponse(
            "/html/bbsp/userdevinfo/userdevinfo1.asp",
            jsHtml
        )
        assertTrue(found)
        assertNull(err)
        assertEquals(2, devs.size)
        val phone = devs.first { it.macAddress == "AA:BB:CC:00:00:01" }
        val pc = devs.first { it.macAddress == "AA:BB:CC:00:00:02" }
        assertTrue(phone.isActive)
        assertFalse(pc.isActive)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = RouterManager(context)
        try {
            manager.applyConnectedDevicesExtraction(
                listOf(
                    ConnectedDevice("1", "Old", "192.168.1.5", "aa-11-22-33-44-55", "Wi-Fi", isActive = false),
                    ConnectedDevice("2", "Now", "192.168.1.5", "AA:11:22:33:44:55", "5GHz", isActive = true),
                    ConnectedDevice("3", "Away", "192.168.1.9", "BB:11:22:33:44:55", "2.4GHz", isActive = false)
                ),
                pageFound = true,
                parseError = null
            )
            val saved = manager.connectedDevices.value
            assertEquals(2, saved.size)
            assertTrue(saved[0].isActive)
            assertEquals("AA:11:22:33:44:55", saved[0].macAddress)
            assertFalse(saved[1].isActive)
        } finally {
            manager.dispose()
        }
    }

    @Test
    fun `parseGenericMetricsToJson parses 3-column dslinfo html table for download upload and SNR`() {
        val dsl3ColHtml = """
            <table>
              <tr><th>Item</th><th>Downstream</th><th>Upstream</th></tr>
              <tr><td>Actual Rate(kbps)</td><td>30719</td><td>3071</td></tr>
              <tr><td>Attainable Rate(kbps)</td><td>58420</td><td>14200</td></tr>
              <tr><td>SNR margin(dB)</td><td>13.6</td><td>18.4</td></tr>
              <tr><td>Line attenuation(dB)</td><td>12.2</td><td>7.8</td></tr>
            </table>
        """.trimIndent()
        val json = HuaweiResponseParser.parseGenericMetricsToJson("/html/ssmp/deviceinfo/dslinfo.asp", dsl3ColHtml)
        assertEquals("30719 kbps", json?.getString("downRate"))
        assertEquals("3071 kbps", json?.getString("upRate"))
        assertEquals("58420 kbps", json?.getString("maxDown"))
        assertEquals("14200 kbps", json?.getString("maxUp"))
        assertEquals("13.6", json?.getString("snrDown"))
        assertEquals("18.4", json?.getString("snrUp"))
        assertEquals("12.2", json?.getString("attDown"))
        assertEquals("7.8", json?.getString("attUp"))
    }

    @Test
    fun `normalizeDbMetric converts Huawei tenth-dB integers and strips redundant units`() {
        assertEquals("14.5", RouterSecurityHelper.normalizeDbMetric("145"))
        assertEquals("11.6", RouterSecurityHelper.normalizeDbMetric("11.6 dB"))
        assertEquals("8.4", RouterSecurityHelper.normalizeDbMetric("8,4"))
        assertEquals("12", RouterSecurityHelper.normalizeDbMetric("12.0 dB"))
        assertEquals("9", RouterSecurityHelper.normalizeDbMetric("9"))
        assertNull(RouterSecurityHelper.normalizeDbMetric("--"))
        assertEquals("ممتاز", RouterSecurityHelper.evaluateSnrHealth("161"))
        assertEquals("جيد ومستقر", RouterSecurityHelper.evaluateSnrHealth("11.0 dB"))
        assertEquals("طبيعي / مقبول", RouterSecurityHelper.evaluateSnrHealth("8.5 dB"))
        assertEquals("سيئ (قد يقطع)", RouterSecurityHelper.evaluateSnrHealth("4.9 dB"))
    }

    @Test
    fun `resolveCandidatePaths preserves MAC_FILTER paths and reboot script stays factory-reset safe`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = RouterManager(context)
        val engine = HuaweiSessionEngine(context, manager)
        try {
            val macPaths = engine.resolveCandidatePaths(RouterPageTarget.MAC_FILTER)
            assertTrue(macPaths.contains("/html/bbsp/wlanmacfilter/wlanmacfilter.asp"))
            assertTrue(macPaths.contains("/html/bbsp/macfilter/macfilter.asp"))

            val rebootJs = com.example.router.HuaweiJsScripts.TRIGGER_REBOOT_JS
            assertTrue(rebootJs.contains("devicemanagement"))
            assertTrue(rebootJs.contains("ResetONT"))
            assertTrue(rebootJs.contains("resetboard"))
            assertTrue(rebootJs.contains("loaddef"))
            assertTrue(rebootJs.contains("isDangerousFactoryReset"))

            val extractJs = com.example.router.HuaweiJsScripts.EXTRACT_LIVE_DATA_JS
            assertTrue(extractJs.contains("function findPairValue(keys, excludes)"))
            assertTrue(extractJs.contains("['upstream', 'uplink']"))
        } finally {
            engine.dispose()
            manager.dispose()
        }
    }

    @Test
    fun `parseGenericMetricsToJson parses real WE Egypt dslinfo rows including noise safety coefficient`() {
        val realWeDslHtml = """
            <table>
              <tr><td>DSL synchronization status:</td><td>Up</td></tr>
              <tr><td>Connection status:</td><td>Showtime</td></tr>
              <tr><td>Upstream line rate (kbit/s):</td><td>5120</td></tr>
              <tr><td>Downstream line rate (kbit/s):</td><td>40960</td></tr>
              <tr><td>Maximum upstream rate (kbit/s):</td><td>10619</td></tr>
              <tr><td>Maximum downstream rate (kbit/s):</td><td>52892</td></tr>
              <tr><td>Upstream noise safety coefficient (dB):</td><td>15.8</td></tr>
              <tr><td>Downstream noise safety coefficient (dB):</td><td>10.8</td></tr>
              <tr><td>Line standard:</td><td>G.993.2_Annex_B</td></tr>
              <tr><td>Upstream line attenuation (dB):</td><td>5.9</td></tr>
              <tr><td>Downstream line attenuation (dB):</td><td>15.6</td></tr>
              <tr><td>Upstream output power (dBm):</td><td>5.0</td></tr>
              <tr><td>Downstream output power (dBm):</td><td>14.5</td></tr>
              <tr><td>DSL up time:</td><td>5 days 3 hours 17 minutes 32 seconds</td></tr>
            </table>
        """.trimIndent()
        val json = HuaweiResponseParser.parseGenericMetricsToJson("/html/ssmp/deviceinfo/dslinfo.asp", realWeDslHtml)
        assertEquals("40960 kbps", json?.getString("downRate"))
        assertEquals("5120 kbps", json?.getString("upRate"))
        assertEquals("52892 kbps", json?.getString("maxDown"))
        assertEquals("10619 kbps", json?.getString("maxUp"))
        assertEquals("10.8", json?.getString("snrDown"))
        assertEquals("15.8", json?.getString("snrUp"))
        assertEquals("15.6", json?.getString("attDown"))
        assertEquals("5.9", json?.getString("attUp"))
        assertEquals("Up", json?.getString("dslStatus"))
    }

    @Test
    fun `parseGenericMetricsToJson detects hidden Wi-Fi without inverting HideBroadcast`() {
        val hideCbHtml = """
            <html><body>
              <input type="checkbox" id="wlHideBroadcast" name="wlHideBroadcast" checked="checked" />
              <script>var ssid = "MyHiddenWE";</script>
            </body></html>
        """.trimIndent()
        val cbJson = HuaweiResponseParser.parseGenericMetricsToJson("/html/amp/wlanbasic/WlanBasic.asp?2G", hideCbHtml)
        assertTrue(cbJson?.getBoolean("wifiHidden") == true)
        assertTrue(cbJson?.getBoolean("wifi24Hidden") == true)

        val advDisabledHtml = """
            <html>
              <script>var SSIDAdvertisementEnabled = 0; var ssid = "Hidden5G";</script>
            </html>
        """.trimIndent()
        val advJson = HuaweiResponseParser.parseGenericMetricsToJson("/html/amp/wlanbasic/WlanBasic.asp?5G", advDisabledHtml)
        assertTrue(advJson?.getBoolean("wifiHidden") == true)
        assertTrue(advJson?.getBoolean("wifi5Hidden") == true)

        val tableHtml = """
            <table>
              <tr><td>SSID Broadcast</td><td>Disabled</td></tr>
            </table>
        """.trimIndent()
        val tblJson = HuaweiResponseParser.parseGenericMetricsToJson("/html/amp/wlaninfo/wlaninfo.asp", tableHtml)
        assertTrue(tblJson?.getBoolean("wifiHidden") == true)
    }

    @Test
    fun `parseIcmpPingOutput extracts final stats for reachable and unreachable targets`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = RouterManager(context)
        try {
            val okRaw = """
                PING 8.8.8.8 (8.8.8.8) 56(84) bytes of data.
                64 bytes from 8.8.8.8: icmp_seq=1 ttl=115 time=31.2 ms
                64 bytes from 8.8.8.8: icmp_seq=2 ttl=115 time=34.8 ms
                64 bytes from 8.8.8.8: icmp_seq=3 ttl=115 time=33.0 ms
                64 bytes from 8.8.8.8: icmp_seq=4 ttl=115 time=35.4 ms
                --- 8.8.8.8 ping statistics ---
                4 packets transmitted, 4 received, 0% packet loss, time 3004ms
                rtt min/avg/max/mdev = 31.2/33.6/35.4/1.6 ms
            """.trimIndent()
            val okRes = manager.parseIcmpPingOutput("8.8.8.8", "8.8.8.8", okRaw)
            assertTrue(okRes.reachable)
            assertEquals(4, okRes.sent)
            assertEquals(4, okRes.received)
            assertEquals(0, okRes.lossPercent)
            assertEquals(33.6, okRes.avgMs ?: 0.0, 0.01)

            val failRaw = """
                PING 10.255.255.1 (10.255.255.1) 56(84) bytes of data.
                --- 10.255.255.1 ping statistics ---
                4 packets transmitted, 0 received, 100% packet loss, time 3050ms
            """.trimIndent()
            val failRes = manager.parseIcmpPingOutput("10.255.255.1", "10.255.255.1", failRaw)
            assertFalse(failRes.reachable)
            assertEquals(0, failRes.received)
            assertEquals(100, failRes.lossPercent)
        } finally {
            manager.dispose()
        }
    }

    @Test
    fun `applyDnsDhcpExtraction and isValidIpv4 parse router DHCP DNS config cleanly`() {
        assertTrue(RouterSecurityHelper.isValidIpv4("1.1.1.1"))
        assertTrue(RouterSecurityHelper.isValidIpv4("8.8.8.8"))
        assertFalse(RouterSecurityHelper.isValidIpv4("999.1.1.1"))
        assertFalse(RouterSecurityHelper.isValidIpv4("invalid-ip"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = RouterManager(context)
        try {
            val payload = JSONObject()
                .put("pageFound", true)
                .put("dhcpEnabled", true)
                .put("startIp", "192.168.1.2")
                .put("endIp", "192.168.1.254")
                .put("leaseTime", "86400")
                .put("primaryDns", "1.1.1.1")
                .put("secondaryDns", "1.0.0.1")
                .put("dnsSupported", true)
                .put("dhcpSupported", true)
                .toString()
            val cfg = manager.applyDnsDhcpExtraction(payload, "/html/bbsp/dhcpservercfg/dhcp2.asp")
            assertTrue(cfg.pageFound)
            assertFalse(cfg.isStale)
            assertEquals(true, cfg.dhcpEnabled)
            assertEquals("192.168.1.2", cfg.startIp)
            assertEquals("192.168.1.254", cfg.endIp)
            assertEquals("1.1.1.1", cfg.primaryDns)
            assertEquals("1.0.0.1", cfg.secondaryDns)
            assertEquals("255.255.255.0", manager.prefixLengthToSubnetMask(24))
            assertEquals("255.255.0.0", manager.prefixLengthToSubnetMask(16))

            val dnsJs = com.example.router.HuaweiJsScripts.buildApplyDnsDhcpScript(
                dhcpEnabled = true,
                startIp = null,
                endIp = null,
                leaseTime = null,
                primaryDns = "163.121.128.134",
                secondaryDns = "163.121.128.135"
            )
            assertTrue(dnsJs.contains("163.121.128.134"))
            assertTrue(dnsJs.contains("163.121.128.135"))
            assertTrue(dnsJs.contains("X_HW_DNSList"))
            assertTrue(dnsJs.contains("autoDns"))
        } finally {
            manager.dispose()
        }
    }
    @Test
    fun `isValidStatusLabel rejects STA Index noise and accepts real DSL status`() {
        assertFalse(RouterSecurityHelper.isValidStatusLabel("STA Index"))
        assertFalse(RouterSecurityHelper.isValidStatusLabel("bssid"))
        assertFalse(RouterSecurityHelper.isValidStatusLabel("123"))
        assertFalse(RouterSecurityHelper.isValidStatusLabel("--"))
        assertTrue(RouterSecurityHelper.isValidStatusLabel("Up"))
        assertTrue(RouterSecurityHelper.isValidStatusLabel("Showtime"))
        assertTrue(RouterSecurityHelper.isValidStatusLabel("G.993.2_Annex_B"))
    }

    @Test
    fun `per-band Wi-Fi merging prevents 24GHz channel and hidden flags from bleeding onto 5GHz`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = RouterManager(context)
        try {
            val mixedWlanInfo = JSONObject()
                .put("wifi24Ssid", "Mo")
                .put("wifi5Ssid", "S")
                .put("wifiPageBand", "")
                .put("wifiChannel", "7")
                .put("wifiSecurity", "WPAand11i")
                .put("wifiHidden", false)
                .put("wifi24Channel", "7")
                .put("wifi24Hidden", true)
                .put("wifi24Security", "WPAand11i")
                .toString()
            manager.applyExtractedRouterJson(mixedWlanInfo)
            val b24 = manager.liveWifiBands.value.first { it.bandLabel == "2.4GHz" }
            val b5 = manager.liveWifiBands.value.first { it.bandLabel == "5GHz" }
            assertEquals("7", b24.channel)
            assertEquals(true, b24.hidden)
            assertNull("5GHz must NOT inherit 2.4GHz channel 7", b5.channel)
            assertNull("5GHz must NOT inherit 2.4GHz scalar hidden=false", b5.hidden)

            // Reject invalid 2.4GHz channel even if passed directly as wifi5Channel
            val bad5gCh = JSONObject()
                .put("wifi5Ssid", "S")
                .put("wifiPageBand", "5GHz")
                .put("wifi5Channel", "7")
                .put("wifi5Hidden", true)
                .toString()
            manager.applyExtractedRouterJson(bad5gCh)
            val b5After = manager.liveWifiBands.value.first { it.bandLabel == "5GHz" }
            assertNull(b5After.channel)
            assertEquals(true, b5After.hidden)
        } finally {
            manager.dispose()
        }
    }

    @Test
    fun `parseGenericMetricsToJson interprets wlHide using row label text accurately`() {
        val broadcastUncheckedHtml = """
            <table>
              <tr><td>Enable SSID Broadcast:</td><td><input type="checkbox" id="wlHide" name="wlHide" /></td></tr>
            </table>
        """.trimIndent()
        val res1 = HuaweiResponseParser.parseGenericMetricsToJson("/html/amp/wlanbasic/WlanBasic.asp?2G", broadcastUncheckedHtml)
        assertEquals(true, res1?.getBoolean("wifi24Hidden"))

        val broadcastCheckedHtml = """
            <table>
              <tr><td>Broadcast SSID:</td><td><input type="checkbox" id="wlHide" name="wlHide" checked="checked" /></td></tr>
            </table>
        """.trimIndent()
        val res2 = HuaweiResponseParser.parseGenericMetricsToJson("/html/amp/wlanbasic/WlanBasic.asp?5G", broadcastCheckedHtml)
        assertEquals(false, res2?.getBoolean("wifi5Hidden"))
    }

    @Test
    fun `DeviceScheduleEvaluator handles daytime overnight windows and store persists schedules`() {
        val overnight = com.example.router.DeviceSchedule(
            id = "sched-1",
            deviceName = "Kids Tablet",
            macAddress = "aa-bb-cc-dd-ee-01",
            blockHour = 23,
            blockMinute = 0,
            unblockHour = 7,
            unblockMinute = 0,
            daysOfWeek = com.example.router.DeviceSchedule.ALL_DAYS,
            enabled = true
        )
        val cal2330 = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 23)
            set(java.util.Calendar.MINUTE, 30)
        }
        val cal0615 = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 6)
            set(java.util.Calendar.MINUTE, 15)
        }
        val cal1200 = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 12)
            set(java.util.Calendar.MINUTE, 0)
        }
        assertTrue(com.example.router.DeviceScheduleEvaluator.shouldBeBlockedNow(overnight, cal2330))
        assertTrue(com.example.router.DeviceScheduleEvaluator.shouldBeBlockedNow(overnight, cal0615))
        assertFalse(com.example.router.DeviceScheduleEvaluator.shouldBeBlockedNow(overnight, cal1200))

        val daytime = overnight.copy(blockHour = 14, unblockHour = 17)
        val cal1500 = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 15)
            set(java.util.Calendar.MINUTE, 0)
        }
        assertTrue(com.example.router.DeviceScheduleEvaluator.shouldBeBlockedNow(daytime, cal1500))
        assertFalse(com.example.router.DeviceScheduleEvaluator.shouldBeBlockedNow(daytime, cal2330))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = com.example.router.DeviceScheduleStore(context)
        store.saveAll(listOf(overnight))
        val loaded = store.loadAll()
        assertEquals(1, loaded.size)
        assertEquals("AA:BB:CC:DD:EE:01", loaded.first().macAddress)
        assertEquals(23, loaded.first().blockHour)
        assertEquals(7, loaded.first().unblockHour)
    }
}
