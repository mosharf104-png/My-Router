package com.example.router

import android.webkit.SslErrorHandler

/**
 * Authentication lifecycle state for the real router session.
 */
sealed class RouterAuthState {
    data object LoggedOut : RouterAuthState()
    data class CheckingNetwork(val gatewayIp: String) : RouterAuthState()
    data class LoadingLoginPage(val url: String) : RouterAuthState()
    data class AwaitingSslConsent(val host: String, val errorCode: Int, val url: String) : RouterAuthState()
    data class SubmittingCredentials(val gatewayIp: String) : RouterAuthState()
    data class Authenticated(
        val gatewayIp: String,
        val baseUrl: String,
        val username: String
    ) : RouterAuthState()
    data class Error(val message: String, val canRetryWithHttp: Boolean = false) : RouterAuthState()
}

/**
 * Live status of an in-app background command or sync operation executed against the real router.
 */
data class RouterActionStatus(
    val isBusy: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
    val lastSuccessAt: String? = null
)

/**
 * Real device-side Wi-Fi and LAN network telemetry read from Android ConnectivityManager & LinkProperties.
 */
data class LocalNetworkSnapshot(
    val isWifiConnected: Boolean = false,
    val isCellularOnly: Boolean = false,
    val isVpnActive: Boolean = false,
    val hasLocalNetworkPermission: Boolean = true,
    val hasActiveNetwork: Boolean = false,
    val gatewayIp: String = "192.168.1.1",
    val localIp: String? = null,
    val subnetMask: String? = null,
    val dnsServers: List<String> = emptyList(),
    val wifiLinkSpeedMbps: Int? = null,
    val wifiFrequencyMhz: Int? = null,
    val lastCheckedTime: String = ""
)

/**
 * Real reachability probe results for the router gateway.
 */
data class GatewayProbeResult(
    val gatewayIp: String,
    val httpsReachable: Boolean = false,
    val httpReachable: Boolean = false,
    val altHttpsReachable: Boolean = false,
    val altHttpReachable: Boolean = false,
    val preferredUrl: String? = null,
    val httpsLatencyMs: Long? = null,
    val httpLatencyMs: Long? = null,
    val diagnosticDetail: String? = null,
    val errorMessage: String? = null
)

/**
 * Real router status extracted strictly from the authenticated Huawei DN8245V-56 session.
 * Null/blank fields mean the router firmware did not expose that metric in the scanned pages.
 */
data class LiveRouterInfo(
    val isDataLoaded: Boolean = false,
    val routerModel: String? = null,
    val hardwareVersion: String? = null,
    val softwareVersion: String? = null,
    val serialNumber: String? = null,
    val uptime: String? = null,
    val wanIp: String? = null,
    val wanStatus: String? = null,
    val dslStatus: String? = null,
    val downstreamRateKbps: String? = null,
    val upstreamRateKbps: String? = null,
    val maxDownstreamKbps: String? = null,
    val maxUpstreamKbps: String? = null,
    val snrDownDb: String? = null,
    val snrUpDb: String? = null,
    val attenuationDownDb: String? = null,
    val attenuationUpDb: String? = null,
    val lineHealthLabel: String = "بانتظار القراءة",
    val lastUpdatedAt: String? = null,
    val extractionNote: String? = null
)

/**
 * A real connected device extracted from the router's LAN/DHCP/WLAN host table.
 */
data class ConnectedDevice(
    val id: String,
    val name: String,
    val ipAddress: String,
    val macAddress: String,
    val connectionType: String, // "2.4GHz", "5GHz", "LAN", "Wi-Fi", or "غير محدد"
    val isActive: Boolean = true
)

/**
 * Real Wi-Fi band snapshot read from the authenticated Huawei DN8245V-56 interface.
 */
data class LiveWifiBand(
    val bandLabel: String, // "2.4GHz" or "5GHz"
    val ssid: String? = null,
    val enabled: Boolean? = null,
    val hidden: Boolean? = null,
    val channel: String? = null,
    val securityMode: String? = null
)

/**
 * Real LAN/DHCP/DNS configuration read directly from the router's dhcp2.asp / lanaddress.asp pages.
 */
data class DnsDhcpConfig(
    val pageFound: Boolean = false,
    val isStale: Boolean = false,
    val sourcePath: String? = null,
    val errorMessage: String? = null,
    val lanIp: String? = null,
    val subnetMask: String? = null,
    val dhcpEnabled: Boolean? = null,
    val startIp: String? = null,
    val endIp: String? = null,
    val leaseTime: String? = null,
    val primaryDns: String? = null,
    val secondaryDns: String? = null,
    val dnsSupported: Boolean = false,
    val dhcpSupported: Boolean = false,
    val lastUpdatedAt: String? = null
)

/**
 * Structured result of a real Ping test (ICMP or Wi-Fi-bound TCP handshake fallback).
 */
data class PingResult(
    val target: String,
    val resolvedIp: String? = null,
    val reachable: Boolean,
    val methodLabel: String,
    val sent: Int,
    val received: Int,
    val lossPercent: Int,
    val minMs: Double? = null,
    val avgMs: Double? = null,
    val maxMs: Double? = null,
    val summaryText: String,
    val rawOutput: String
)

/**
 * Real MAC filter entry read from the router's MAC filter page.
 */
data class MacFilterRule(
    val macAddress: String,
    val label: String = "",
    val rowIndex: Int? = null
)

/**
 * Filter policy mode reported by the actual Huawei DN8245V-56 firmware page.
 */
enum class MacFilterMode(val labelAr: String) {
    UNKNOWN("غير معروف"),
    BLACKLIST("قائمة سوداء (حظر)"),
    WHITELIST("قائمة بيضاء (سماح)"),
    UNSUPPORTED("غير مدعوم")
}

/**
 * Full real state of the router's MAC Filter page, distinguishing empty-valid vs stale/failed.
 */
data class MacFilterState(
    val pageFound: Boolean = false,
    val isStale: Boolean = false,
    val errorMessage: String? = null,
    val enabled: Boolean? = null,
    val currentMode: MacFilterMode = MacFilterMode.UNKNOWN,
    val rawModeLabel: String? = null,
    val supportedModes: List<MacFilterMode> = emptyList(),
    val rules: List<MacFilterRule> = emptyList(),
    val lastUpdatedAt: String? = null
) {
    fun isMacBlocked(mac: String): Boolean {
        val norm = RouterSecurityHelper.normalizeMac(mac)
        return rules.any { RouterSecurityHelper.normalizeMac(it.macAddress) == norm }
    }
}

/**
 * Sanitized HTTP request/response captured by the in-page XHR/fetch recorder bridge.
 * Never contains plaintext passwords, tokens, or cookies.
 */
data class CapturedNetworkEvent(
    val kind: String, // "xhr" or "fetch"
    val method: String,
    val url: String,
    val sanitizedBody: String,
    val status: Int,
    val sanitizedResponsePreview: String,
    val timestampMs: Long
)

/**
 * Real lifecycle stage for hardware reboot verification.
 */
enum class RebootStage {
    IDLE,
    SUBMITTING,
    ACCEPTED_WAITING_DOWN,
    CONFIRMED_DOWN_WAITING_UP,
    COMPLETED_BACK_ONLINE,
    UNVERIFIED_TIMEOUT,
    FAILED
}

data class RebootProgress(
    val stage: RebootStage = RebootStage.IDLE,
    val message: String? = null
)

/**
 * Result of executing a real in-app command inside the persistent authenticated Huawei session.
 */
sealed class RouterCommandResult {
    data class Success(val message: String) : RouterCommandResult()
    data class SessionExpired(val message: String = "انتهت جلسة الدخول للراوتر. سجل الدخول مجددًا.") : RouterCommandResult()
    data class Failed(val message: String, val fallbackTarget: RouterPageTarget? = null) : RouterCommandResult()
}

/**
 * Target sections inside the real Huawei DN8245V-56 web interface (for background sync & optional fallback).
 */
enum class RouterPageTarget(val titleAr: String, val keywords: List<String>, val candidatePaths: List<String>) {
    HOME("لوحة الراوتر الرئيسية", listOf("status", "overview", "home", "index"), listOf("/index.asp", "/html/amp/wlaninfo/wlaninfo.asp", "/")),
    DEVICE_INFO("معلومات الجهاز", listOf("device info", "devinfo"), listOf("/html/ssmp/deviceinfo/deviceinfo.asp", "/html/bbsp/waninfo/waninfo_tedata.asp")),
    DSL_LINE("بيانات خط VDSL2 والسرعة", listOf("dslinfo", "dsl", "vdsl", "line"), listOf("/html/ssmp/deviceinfo/dslinfo.asp", "/html/bbsp/waninfo/waninfo_tedata.asp")),
    CONNECTED_DEVICES("الأجهزة المتصلة", listOf("user device", "dhcp", "lan device", "userdev", "lanuser"), listOf("/html/bbsp/userdevinfo/userdevinfo1.asp", "/html/bbsp/common/GetLanUserDevInfo.asp")),
    WIFI_24("إعدادات واي فاي 2.4GHz", listOf("2.4g", "wlan basic", "wlaninfo"), listOf("/html/amp/wlanbasic/WlanBasic.asp?2G", "/html/amp/wlanbasic/WlanBasic.asp", "/html/amp/wlaninfo/wlaninfo.asp")),
    WIFI_5("إعدادات واي فاي 5GHz", listOf("5g", "wlan5", "wlan basic", "wlaninfo"), listOf("/html/amp/wlanbasic/WlanBasic.asp?5G", "/html/amp/wlanbasic/WlanBasic.asp", "/html/amp/wlaninfo/wlaninfo.asp")),
    GUEST_WIFI("شبكة الضيوف", listOf("guest", "ssid2"), listOf("/html/amp/wlanbasic/WlanGuest.asp", "/html/amp/wlanbasic/WlanBasic.asp")),
    WPS("إعدادات WPS", listOf("wps"), listOf("/html/amp/wlanbasic/WlanBasic.asp", "/html/amp/wlanadv/WlanAdvance.asp")),
    MAC_FILTER("فلترة عناوين MAC", listOf("wlanmacfilter", "macfilter", "mac filter"), listOf("/html/bbsp/wlanmacfilter/wlanmacfilter.asp", "/html/bbsp/macfilter/macfilter.asp")),
    PARENTAL_CONTROL(
        "الرقابة الأبوية",
        listOf("parental", "time"),
        listOf(
            "/html/bbsp/parentalctrl/parentalctrlstatus.asp",
            "/html/bbsp/parentalctrl/parentalctrlstatus_tedata.asp",
            "/html/bbsp/parentalctrl/parentalctrltemplate.asp",
            "/html/bbsp/parentalctrl/parentalctrlall.asp",
            "/html/bbsp/parentalctrl/parentalctrltime.asp",
            "/html/bbsp/parentalctrl/parentalctrlmac.asp"
        )
    ),
    ADMIN_PASSWORD("كلمة مرور المشرف", listOf("account", "modify password", "password", "admin"), listOf("/html/ssmp/accoutcfg/accountadmin.asp", "/html/ssmp/accoutcfg/account.asp")),
    DNS_LAN_DHCP("إعدادات LAN و DHCP و DNS", listOf("dhcp", "lan address", "dns"), listOf("/html/bbsp/dhcpservercfg/dhcp2.asp", "/html/bbsp/lanaddress/lanaddress.asp")),
    PORT_FORWARDING("تحويل المنافذ و DMZ", listOf("port mapping", "port forward", "dmz", "upnp"), listOf("/html/bbsp/portmapping/portmapping.asp", "/html/bbsp/dmz/dmz.asp")),
    REBOOT(
        "إعادة تشغيل الراوتر",
        listOf("devicemanagement", "reset/reset.asp", "reset_tedata.asp", "reboot.asp", "restart.asp"),
        listOf(
            "/html/ssmp/devicemanagement/devicemanagement.asp",
            "/html/ssmp/reset/reset_tedata.asp",
            "/html/ssmp/reset/reset.asp",
            "/html/ssmp/reboot/reboot.asp",
            "/html/ssmp/reboot/reboot_tedata.asp",
            "/html/ssmp/maintain/reboot.asp",
            "/html/ssmp/devicereset/reset.asp"
        )
    ),
    BACKUP_RESTORE("النسخ الاحتياطي والاستعادة", listOf("cfgfile", "backup", "restore"), listOf("/html/ssmp/cfgfile/cfgfile.asp"))
}

data class SslErrorPrompt(
    val primaryError: Int,
    val url: String,
    val host: String,
    val handler: SslErrorHandler
)
