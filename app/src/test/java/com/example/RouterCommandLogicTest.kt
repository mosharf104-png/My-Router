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
            assertEquals(listOf("/html/ssmp/reset/reset.asp"), rebootPaths)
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
}
