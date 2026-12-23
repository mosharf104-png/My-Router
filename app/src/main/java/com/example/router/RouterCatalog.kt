package com.example.router

/**
 * Supported Egyptian router families.
 * Values match firestore.rules enum allowlist 1:1.
 */
enum class RouterFamily(val labelAr: String, val badgeAr: String) {
    HUAWEI("Huawei", "هواوي"),
    ZTE("ZTE", "زد تي إي"),
    TPLINK("TP-Link", "تي بي لينك"),
    NOKIA("Nokia / Alcatel", "نوكيا فايبر"),
    DLINK("D-Link", "دي لينك"),
    TENDA_ZYXEL("Zyxel / Tenda", "زايكسل / تيندا"),
    GENERIC("راوتر عام", "وضع متوافق")
}

/**
 * Honest support capability tier for each router model.
 */
enum class RouterSupportLevel(val labelAr: String, val descriptionAr: String) {
    FULL_NATIVE(
        "تحكم كامل ومختبر",
        "تحكم مباشر كامل من داخل التطبيق (حالة الخط، الأجهزة، الواي فاي، حظر MAC، DNS، مواعيد الحظر، إعادة التشغيل)."
    ),
    SMART_ADAPTER(
        "محول ذكي",
        "اكتشاف تلقائي ومسارات مخصصة لعائلة الراوتر مع قراءة وتحكم داخل التطبيق وفتح احتياطي فوري عند اختلاف السوفتوير."
    ),
    UNIVERSAL_WEB(
        "وضع متوافق ذكي",
        "اكتشاف تلقائي وتلميح بيانات الدخول وفحص الشبكة وPing وفتح لوحة الإدارة المدمجة داخل التطبيق."
    )
}

/**
 * Single router profile entry in the Egyptian routers catalog.
 */
data class RouterProfile(
    val id: String,
    val family: RouterFamily,
    val brand: String,
    val model: String,
    val ispHint: String,
    val category: String, // VDSL2 / ADSL2+ / Fiber FTTH / عام
    val defaultGatewayIp: String = "192.168.1.1",
    val defaultUsername: String = "admin",
    val loginHintAr: String,
    val supportLevel: RouterSupportLevel,
    val capabilities: List<String>,
    val targetPaths: Map<RouterPageTarget, List<String>> = emptyMap(),
    val keywords: List<String> = emptyList()
)

/**
 * Result of automatic local Wi-Fi router detection.
 */
data class DetectedRouterState(
    val isScanning: Boolean = false,
    val isDetected: Boolean = false,
    val isManualOverride: Boolean = false,
    val profile: RouterProfile = RouterCatalog.DEFAULT_PROFILE,
    val detectedIsp: String? = null,
    val detectedProtocol: String? = null, // "HTTP" or "HTTPS"
    val detectedTitle: String? = null,
    val confidenceLabelAr: String = "تلقائي",
    val lastCheckedAt: String? = null
)

/**
 * Comprehensive catalog of the most common home routers in Egypt across WE, Vodafone, Orange, and Etisalat.
 */
object RouterCatalog {

    val DEFAULT_PROFILE = RouterProfile(
        id = "huawei_dn8245v_56",
        family = RouterFamily.HUAWEI,
        brand = "Huawei",
        model = "DN8245V-56",
        ispHint = "WE",
        category = "VDSL2",
        defaultGatewayIp = "192.168.1.1",
        defaultUsername = "admin",
        loginHintAr = "اسم المستخدم admin وكلمة المرور مطبوعة خلف الراوتر (Web Password).",
        supportLevel = RouterSupportLevel.FULL_NATIVE,
        capabilities = listOf("حالة الخط SNR", "الأجهزة المتصلة", "الواي فاي 2.4/5G", "حظر MAC", "DNS/DHCP", "الرقابة الأبوية", "إعادة التشغيل", "Ping"),
        targetPaths = mapOf(
            RouterPageTarget.DSL_LINE to listOf("/html/ssmp/deviceinfo/dslinfo.asp", "/html/bbsp/waninfo/waninfo_tedata.asp"),
            RouterPageTarget.CONNECTED_DEVICES to listOf("/html/bbsp/userdevinfo/userdevinfo1.asp", "/html/bbsp/common/GetLanUserDevInfo.asp"),
            RouterPageTarget.WIFI_24 to listOf("/html/amp/wlanbasic/WlanBasic.asp?2G", "/html/amp/wlanbasic/WlanBasic.asp"),
            RouterPageTarget.WIFI_5 to listOf("/html/amp/wlanbasic/WlanBasic.asp?5G", "/html/amp/wlanbasic/WlanBasic.asp"),
            RouterPageTarget.MAC_FILTER to listOf("/html/bbsp/wlanmacfilter/wlanmacfilter.asp", "/html/bbsp/macfilter/macfilter.asp"),
            RouterPageTarget.DNS_LAN_DHCP to listOf("/html/bbsp/dhcpservercfg/dhcp2.asp", "/html/bbsp/lanaddress/lanaddress.asp"),
            RouterPageTarget.REBOOT to listOf("/html/ssmp/devicemanagement/devicemanagement.asp", "/html/ssmp/reset/reset_tedata.asp", "/html/ssmp/reset/reset.asp")
        ),
        keywords = listOf("dn8245v", "dn8245v-56", "dn8245")
    )

    private val HUAWEI_LEGACY_PATHS: Map<RouterPageTarget, List<String>> = mapOf(
        RouterPageTarget.HOME to listOf("/html/index.html", "/index.asp", "/"),
        RouterPageTarget.DEVICE_INFO to listOf("/html/status/deviceinfo.asp", "/html/ssmp/deviceinfo/deviceinfo.asp"),
        RouterPageTarget.DSL_LINE to listOf("/html/status/dslinfo.asp", "/html/ssmp/deviceinfo/dslinfo.asp", "/html/status/waninfo.asp"),
        RouterPageTarget.CONNECTED_DEVICES to listOf("/html/status/userdevinfo.asp", "/html/bbsp/userdevinfo/userdevinfo.asp", "/html/bbsp/userdevinfo/userdevinfo1.asp"),
        RouterPageTarget.WIFI_24 to listOf("/html/network/wlan.asp", "/html/amp/wlanbasic/WlanBasic.asp?2G", "/html/amp/wlanbasic/WlanBasic.asp"),
        RouterPageTarget.WIFI_5 to listOf("/html/network/wlan5.asp", "/html/amp/wlanbasic/WlanBasic.asp?5G"),
        RouterPageTarget.MAC_FILTER to listOf("/html/security/macfilter.asp", "/html/bbsp/wlanmacfilter/wlanmacfilter.asp", "/html/bbsp/macfilter/macfilter.asp"),
        RouterPageTarget.DNS_LAN_DHCP to listOf("/html/network/dhcp.asp", "/html/bbsp/dhcpservercfg/dhcp2.asp", "/html/bbsp/lanaddress/lanaddress.asp"),
        RouterPageTarget.REBOOT to listOf("/html/management/reset.asp", "/html/ssmp/reset/reset.asp", "/html/ssmp/devicemanagement/devicemanagement.asp")
    )

    private val HUAWEI_FIBER_PATHS: Map<RouterPageTarget, List<String>> = mapOf(
        RouterPageTarget.HOME to listOf("/index.asp", "/"),
        RouterPageTarget.DEVICE_INFO to listOf("/html/ssmp/deviceinfo/deviceinfo.asp"),
        RouterPageTarget.DSL_LINE to listOf("/html/amp/opticinfo/opticinfo.asp", "/html/bbsp/waninfo/waninfo.asp"),
        RouterPageTarget.CONNECTED_DEVICES to listOf("/html/bbsp/userdevinfo/userdevinfo.asp", "/html/bbsp/common/GetLanUserDevInfo.asp"),
        RouterPageTarget.WIFI_24 to listOf("/html/amp/wlanbasic/WlanBasic.asp?2G", "/html/amp/wlanbasic/WlanBasic.asp"),
        RouterPageTarget.WIFI_5 to listOf("/html/amp/wlanbasic/WlanBasic.asp?5G", "/html/amp/wlanbasic/WlanBasic.asp"),
        RouterPageTarget.MAC_FILTER to listOf("/html/bbsp/wlanmacfilter/wlanmacfilter.asp", "/html/bbsp/macfilter/macfilter.asp"),
        RouterPageTarget.DNS_LAN_DHCP to listOf("/html/bbsp/dhcpservercfg/dhcp2.asp", "/html/bbsp/lanaddress/lanaddress.asp"),
        RouterPageTarget.REBOOT to listOf("/html/ssmp/reset/reset.asp", "/html/ssmp/devicemanagement/devicemanagement.asp")
    )

    private val ZTE_PATHS: Map<RouterPageTarget, List<String>> = mapOf(
        RouterPageTarget.HOME to listOf("/", "/index.gch", "/start.ghtml"),
        RouterPageTarget.DEVICE_INFO to listOf("/getpage.gch?pid=1002&nextpage=status_dev_info_t.gch", "/template.gch"),
        RouterPageTarget.DSL_LINE to listOf("/getpage.gch?pid=1002&nextpage=net_dsl_info_t.gch", "/getpage.gch?pid=1002&nextpage=status_dsl_info_t.gch"),
        RouterPageTarget.CONNECTED_DEVICES to listOf("/getpage.gch?pid=1002&nextpage=net_dhcp_user_list_t.gch", "/getpage.gch?pid=1002&nextpage=status_lan_info_t.gch"),
        RouterPageTarget.WIFI_24 to listOf("/getpage.gch?pid=1002&nextpage=net_wlan_basic_t.gch", "/getpage.gch?pid=1002&nextpage=net_wlan_ssid_t.gch"),
        RouterPageTarget.WIFI_5 to listOf("/getpage.gch?pid=1002&nextpage=net_wlan5g_basic_t.gch"),
        RouterPageTarget.MAC_FILTER to listOf("/getpage.gch?pid=1002&nextpage=sec_macfilter_t.gch", "/getpage.gch?pid=1002&nextpage=net_wlan_macfilter_t.gch"),
        RouterPageTarget.DNS_LAN_DHCP to listOf("/getpage.gch?pid=1002&nextpage=net_dhcp_dynamic_t.gch"),
        RouterPageTarget.REBOOT to listOf("/getpage.gch?pid=1002&nextpage=manager_dev_restart_t.gch")
    )

    private val TPLINK_PATHS: Map<RouterPageTarget, List<String>> = mapOf(
        RouterPageTarget.HOME to listOf("/", "/mainFrame.htm", "/index.htm"),
        RouterPageTarget.DSL_LINE to listOf("/main/status.htm", "/status.htm"),
        RouterPageTarget.CONNECTED_DEVICES to listOf("/main/dhcpClient.htm", "/main/lanStatus.htm"),
        RouterPageTarget.WIFI_24 to listOf("/main/wlBasic.htm", "/main/wireless.htm"),
        RouterPageTarget.WIFI_5 to listOf("/main/wlBasic5G.htm", "/main/wireless5G.htm"),
        RouterPageTarget.MAC_FILTER to listOf("/main/wlMacFilter.htm", "/main/macFilter.htm"),
        RouterPageTarget.DNS_LAN_DHCP to listOf("/main/dhcp.htm", "/main/lan.htm"),
        RouterPageTarget.REBOOT to listOf("/main/restart.htm", "/main/sysReboot.htm")
    )

    val GENERIC_PROFILE = RouterProfile(
        id = "generic_router",
        family = RouterFamily.GENERIC,
        brand = "راوتر عام",
        model = "وضع متوافق ذكي",
        ispHint = "جميع الشركات",
        category = "عام",
        defaultGatewayIp = "192.168.1.1",
        defaultUsername = "admin",
        loginHintAr = "تحقق من الملصق الخلفي للراوتر لمعرفة اسم المستخدم وكلمة مرور صفحة الإعدادات.",
        supportLevel = RouterSupportLevel.UNIVERSAL_WEB,
        capabilities = listOf("اكتشاف IP البوابة", "فحص المنافذ", "Ping حقيقي", "لوحة الإدارة المدمجة", "مواعيد محلية"),
        keywords = emptyList()
    )

    val ALL_PROFILES: List<RouterProfile> = listOf(
        // === HUAWEI FAMILY ===
        DEFAULT_PROFILE,
        RouterProfile(
            id = "huawei_dg8045",
            family = RouterFamily.HUAWEI,
            brand = "Huawei",
            model = "DG8045",
            ispHint = "WE / TE Data",
            category = "VDSL2",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم admin وكلمة المرور مطبوعة خلف راوتر DG8045 (أول 8 أحرف غالبًا في النسخ القديمة أو Web Password).",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الخط SNR", "الأجهزة المتصلة", "الواي فاي 2.4G", "حظر MAC", "DNS/DHCP", "إعادة التشغيل"),
            targetPaths = HUAWEI_LEGACY_PATHS,
            keywords = listOf("dg8045")
        ),
        RouterProfile(
            id = "huawei_hg630_v2",
            family = RouterFamily.HUAWEI,
            brand = "Huawei",
            model = "HG630 V2",
            ispHint = "WE / TE Data",
            category = "VDSL2",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم admin وكلمة المرور مطبوعة خلف الجهاز أو على استيكر WE.",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الخط SNR", "الأجهزة المتصلة", "الواي فاي 2.4G", "حظر MAC", "DNS/DHCP", "إعادة التشغيل"),
            targetPaths = HUAWEI_LEGACY_PATHS,
            keywords = listOf("hg630", "hg630 v2", "hg630v2")
        ),
        RouterProfile(
            id = "huawei_hg633",
            family = RouterFamily.HUAWEI,
            brand = "Huawei",
            model = "HG633",
            ispHint = "WE / TE Data",
            category = "VDSL2",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم admin وكلمة المرور مطبوعة خلف راوتر HG633.",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الخط SNR", "الأجهزة المتصلة", "الواي فاي 2.4/5G", "حظر MAC", "DNS/DHCP", "إعادة التشغيل"),
            targetPaths = HUAWEI_LEGACY_PATHS,
            keywords = listOf("hg633")
        ),
        RouterProfile(
            id = "huawei_hg531_v1",
            family = RouterFamily.HUAWEI,
            brand = "Huawei",
            model = "HG531 V1",
            ispHint = "WE / Vodafone",
            category = "ADSL2+",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم admin وكلمة المرور خلف الراوتر (أو vodafone في نسخ فودافون القديمة).",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الخط", "الأجهزة المتصلة", "الواي فاي 2.4G", "حظر MAC", "إعادة التشغيل"),
            targetPaths = HUAWEI_LEGACY_PATHS,
            keywords = listOf("hg531", "hg531v1", "hg531s")
        ),
        RouterProfile(
            id = "huawei_hg532n",
            family = RouterFamily.HUAWEI,
            brand = "Huawei",
            model = "HG532n",
            ispHint = "Vodafone / Orange",
            category = "ADSL2+",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "vodafone",
            loginHintAr = "جرب vodafone أو admin حسب شركة الخط، وكلمة المرور المطبوعة خلف الجهاز.",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الخط", "الأجهزة المتصلة", "الواي فاي 2.4G", "إعادة التشغيل"),
            targetPaths = HUAWEI_LEGACY_PATHS,
            keywords = listOf("hg532", "hg532n", "hg532e")
        ),
        RouterProfile(
            id = "huawei_eg8145v5",
            family = RouterFamily.HUAWEI,
            brand = "Huawei",
            model = "EG8145V5",
            ispHint = "WE Fiber / Orange",
            category = "Fiber FTTH",
            defaultGatewayIp = "192.168.100.1",
            defaultUsername = "root",
            loginHintAr = "رواترات الفايبر غالبًا على عنوان 192.168.100.1 أو 192.168.1.1 باسم مستخدم root أو admin.",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الفايبر", "الأجهزة المتصلة", "الواي فاي 2.4/5G", "حظر MAC", "DNS/DHCP", "إعادة التشغيل"),
            targetPaths = HUAWEI_FIBER_PATHS,
            keywords = listOf("eg8145v5", "eg8145", "hg8145")
        ),
        RouterProfile(
            id = "huawei_hg8245q",
            family = RouterFamily.HUAWEI,
            brand = "Huawei",
            model = "HG8245Q",
            ispHint = "WE / Etisalat Fiber",
            category = "Fiber FTTH",
            defaultGatewayIp = "192.168.100.1",
            defaultUsername = "root",
            loginHintAr = "غالبًا 192.168.100.1 باسم مستخدم root أو admin وكلمة المرور المطبوعة خلف الجهاز.",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الفايبر", "الأجهزة المتصلة", "الواي فاي 2.4/5G", "حظر MAC", "DNS/DHCP", "إعادة التشغيل"),
            targetPaths = HUAWEI_FIBER_PATHS,
            keywords = listOf("hg8245", "hg8245q", "hg8245h")
        ),

        // === ZTE FAMILY ===
        RouterProfile(
            id = "zte_h168n",
            family = RouterFamily.ZTE,
            brand = "ZTE",
            model = "ZXHN H168N (V3.1 / V3.5)",
            ispHint = "WE / Orange",
            category = "VDSL2",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم admin وكلمة المرور المطبوعة خلف راوتر ZTE H168N.",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الخط SNR", "الأجهزة المتصلة", "الواي فاي 2.4G", "حظر MAC", "DNS/DHCP", "إعادة التشغيل"),
            targetPaths = ZTE_PATHS,
            keywords = listOf("h168n", "zxhn h168n")
        ),
        RouterProfile(
            id = "zte_h188a",
            family = RouterFamily.ZTE,
            brand = "ZTE",
            model = "ZXHN H188A",
            ispHint = "WE / Orange",
            category = "VDSL2",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم admin وكلمة المرور المطبوعة خلف الجهاز (أو Password في بعض نسخ WE).",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الخط SNR", "الأجهزة المتصلة", "الواي فاي 2.4/5G", "حظر MAC", "DNS/DHCP", "إعادة التشغيل"),
            targetPaths = ZTE_PATHS,
            keywords = listOf("h188a", "zxhn h188a")
        ),
        RouterProfile(
            id = "zte_h108n",
            family = RouterFamily.ZTE,
            brand = "ZTE",
            model = "ZXHN H108N",
            ispHint = "TE Data / Etisalat",
            category = "ADSL2+",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم admin وكلمة المرور المطبوعة خلف الراوتر.",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الخط", "الأجهزة المتصلة", "الواي فاي 2.4G", "إعادة التشغيل"),
            targetPaths = ZTE_PATHS,
            keywords = listOf("h108n", "zxhn h108n")
        ),
        RouterProfile(
            id = "zte_f670l",
            family = RouterFamily.ZTE,
            brand = "ZTE",
            model = "ZXHN F670L",
            ispHint = "WE / Orange Fiber",
            category = "Fiber FTTH",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم admin أو user وكلمة المرور خلف الجهاز.",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الفايبر", "الأجهزة المتصلة", "الواي فاي 2.4/5G", "حظر MAC", "إعادة التشغيل"),
            targetPaths = ZTE_PATHS,
            keywords = listOf("f670l", "f670", "zxhn f670")
        ),
        RouterProfile(
            id = "zte_f660",
            family = RouterFamily.ZTE,
            brand = "ZTE",
            model = "ZXHN F660",
            ispHint = "Etisalat / Orange Fiber",
            category = "Fiber FTTH",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم admin وكلمة المرور خلف الجهاز.",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الفايبر", "الأجهزة المتصلة", "الواي فاي 2.4G", "إعادة التشغيل"),
            targetPaths = ZTE_PATHS,
            keywords = listOf("f660", "zxhn f660")
        ),

        // === TP-LINK FAMILY ===
        RouterProfile(
            id = "tplink_vr300_vr400",
            family = RouterFamily.TPLINK,
            brand = "TP-Link",
            model = "Archer VR300 / VR400",
            ispHint = "جميع الشركات",
            category = "VDSL2",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "أدخل كلمة مرور الإدارة التي أنشأتها عند إعداد TP-Link (أو admin).",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الخط", "الأجهزة المتصلة", "الواي فاي 2.4/5G", "DNS/DHCP", "إعادة التشغيل"),
            targetPaths = TPLINK_PATHS,
            keywords = listOf("vr300", "vr400", "vr600", "archer")
        ),
        RouterProfile(
            id = "tplink_td_w9970",
            family = RouterFamily.TPLINK,
            brand = "TP-Link",
            model = "TD-W9970",
            ispHint = "جميع الشركات",
            category = "VDSL2",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم الافتراضي admin وكلمة المرور admin (أو التي قمت بتغييرها).",
            supportLevel = RouterSupportLevel.SMART_ADAPTER,
            capabilities = listOf("حالة الخط", "الأجهزة المتصلة", "الواي فاي 2.4G", "إعادة التشغيل"),
            targetPaths = TPLINK_PATHS,
            keywords = listOf("w9970", "td-w9970")
        ),
        RouterProfile(
            id = "tplink_td_w8961n",
            family = RouterFamily.TPLINK,
            brand = "TP-Link",
            model = "TD-W8961N",
            ispHint = "جميع الشركات",
            category = "ADSL2+",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم وكلمة المرور الافتراضية غالبًا admin / admin.",
            supportLevel = RouterSupportLevel.UNIVERSAL_WEB,
            capabilities = listOf("فحص الشبكة", "Ping حقيقي", "لوحة الإدارة المدمجة"),
            targetPaths = TPLINK_PATHS,
            keywords = listOf("w8961", "td-w8961")
        ),

        // === NOKIA / ALCATEL ===
        RouterProfile(
            id = "nokia_g2425ga",
            family = RouterFamily.NOKIA,
            brand = "Nokia / Alcatel",
            model = "G-2425G-A",
            ispHint = "WE / Orange Fiber",
            category = "Fiber FTTH",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "AdminGPON",
            loginHintAr = "في رواترات نوكيا فايبر جرب اسم المستخدم AdminGPON أو admin مع كلمة المرور المطبوعة خلف الجهاز.",
            supportLevel = RouterSupportLevel.UNIVERSAL_WEB,
            capabilities = listOf("فحص الشبكة", "Ping حقيقي", "لوحة الإدارة المدمجة"),
            keywords = listOf("g-2425", "g2425", "nokia", "alcatel", "admingpon")
        ),

        // === D-LINK ===
        RouterProfile(
            id = "dlink_dsl_2750u",
            family = RouterFamily.DLINK,
            brand = "D-Link",
            model = "DSL-2750U",
            ispHint = "جميع الشركات",
            category = "ADSL2+",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم الافتراضي admin وكلمة المرور admin أو فارغة.",
            supportLevel = RouterSupportLevel.UNIVERSAL_WEB,
            capabilities = listOf("فحص الشبكة", "Ping حقيقي", "لوحة الإدارة المدمجة"),
            keywords = listOf("d-link", "dlink", "2750u", "dsl-2750")
        ),

        // === ZYXEL / TENDA ===
        RouterProfile(
            id = "zyxel_vmg3625",
            family = RouterFamily.TENDA_ZYXEL,
            brand = "Zyxel",
            model = "VMG3625-T50B",
            ispHint = "WE / Orange",
            category = "VDSL2",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "اسم المستخدم admin وكلمة المرور مطبوعة خلف راوتر Zyxel.",
            supportLevel = RouterSupportLevel.UNIVERSAL_WEB,
            capabilities = listOf("فحص الشبكة", "Ping حقيقي", "لوحة الإدارة المدمجة"),
            keywords = listOf("zyxel", "vmg3625", "vmg1312", "vmg")
        ),
        RouterProfile(
            id = "tenda_v12_v300",
            family = RouterFamily.TENDA_ZYXEL,
            brand = "Tenda",
            model = "V12 / V300",
            ispHint = "جميع الشركات",
            category = "VDSL2",
            defaultGatewayIp = "192.168.1.1",
            defaultUsername = "admin",
            loginHintAr = "أدخل كلمة المرور الخاصة بإعدادات Tenda (أو admin).",
            supportLevel = RouterSupportLevel.UNIVERSAL_WEB,
            capabilities = listOf("فحص الشبكة", "Ping حقيقي", "لوحة الإدارة المدمجة"),
            keywords = listOf("tenda", "v300", "v12")
        ),

        GENERIC_PROFILE
    )

    fun findById(id: String?): RouterProfile =
        ALL_PROFILES.firstOrNull { it.id == id } ?: GENERIC_PROFILE

    fun profilesByFamily(family: RouterFamily?): List<RouterProfile> =
        if (family == null) ALL_PROFILES else ALL_PROFILES.filter { it.family == family }

    /**
     * Pure, deterministic fingerprint matcher from HTTP headers, HTML title, body, and redirect URL.
     * Returns pair of (matched profile, detected ISP name or null).
     */
    fun matchSignature(
        title: String,
        bodySnippet: String,
        serverHeader: String = "",
        wwwAuthHeader: String = "",
        locationHeader: String = "",
        gatewayIp: String = "192.168.1.1"
    ): Pair<RouterProfile, String?> {
        val combined = listOf(title, serverHeader, wwwAuthHeader, locationHeader, bodySnippet)
            .joinToString("\n")
            .lowercase()

        val isp = when {
            combined.contains("te data") || combined.contains("tedata") || combined.contains("telecom egypt") ||
                combined.contains("we ") || combined.contains("mywe") || combined.contains("_tedata") -> "WE"
            combined.contains("vodafone") -> "Vodafone"
            combined.contains("orange") -> "Orange"
            combined.contains("etisalat") || combined.contains("e&") -> "Etisalat"
            else -> null
        }

        // 1. Exact model keyword match (highest precision)
        val modelMatch = ALL_PROFILES
            .filter { it.keywords.isNotEmpty() }
            .sortedByDescending { p -> p.keywords.maxOf { it.length } }
            .firstOrNull { profile -> profile.keywords.any { kw -> combined.contains(kw) } }

        if (modelMatch != null) {
            return modelMatch to (isp ?: modelMatch.ispHint.substringBefore(" /"))
        }

        // 2. Family-level fallback signatures
        val familyProfile = when {
            combined.contains("x_hw_") || combined.contains("hw_token") || combined.contains("onttoken") ||
                combined.contains("huawei") || combined.contains("echoLife") || combined.contains("echolife") -> {
                if (gatewayIp == "192.168.100.1") findById("huawei_eg8145v5") else DEFAULT_PROFILE
            }
            combined.contains("zxhn") || combined.contains("zte") || combined.contains("gch") ||
                combined.contains("web_auth") || combined.contains("frm_username") -> findById("zte_h168n")
            combined.contains("tp-link") || combined.contains("tplink") || combined.contains("tp_link") ||
                combined.contains("rompager") -> findById("tplink_vr300_vr400")
            combined.contains("nokia") || combined.contains("alcatel") || combined.contains("lucent") ->
                findById("nokia_g2425ga")
            combined.contains("d-link") || combined.contains("dlink") -> findById("dlink_dsl_2750u")
            combined.contains("zyxel") -> findById("zyxel_vmg3625")
            combined.contains("tenda") -> findById("tenda_v12_v300")
            gatewayIp == "192.168.100.1" -> findById("huawei_eg8145v5")
            else -> GENERIC_PROFILE
        }
        return familyProfile to isp
    }
}
