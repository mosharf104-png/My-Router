package com.example

import com.example.router.RouterCatalog
import com.example.router.RouterFamily
import com.example.router.RouterPageTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterCatalogTest {

    @Test
    fun catalog_containsAllMajorEgyptianFamilies() {
        val families = RouterCatalog.ALL_PROFILES.map { it.family }.toSet()
        assertTrue(RouterFamily.HUAWEI in families)
        assertTrue(RouterFamily.ZTE in families)
        assertTrue(RouterFamily.TPLINK in families)
        assertTrue(RouterFamily.NOKIA in families)
        assertTrue(RouterFamily.DLINK in families)
        assertTrue(RouterFamily.TENDA_ZYXEL in families)
        assertTrue(RouterFamily.GENERIC in families)
    }

    @Test
    fun matchSignature_detectsHuaweiDn8245v56AndWe() {
        val (profile, isp) = RouterCatalog.matchSignature(
            title = "DN8245V-56",
            bodySnippet = "var x_hw_token = 'abc'; waninfo_tedata.asp"
        )
        assertEquals("huawei_dn8245v_56", profile.id)
        assertEquals("WE", isp)
    }

    @Test
    fun matchSignature_detectsHuaweiLegacyModelsAndVodafone() {
        val (hg532, isp) = RouterCatalog.matchSignature(
            title = "HG532n",
            bodySnippet = "Vodafone ADSL Home Gateway"
        )
        assertEquals("huawei_hg532n", hg532.id)
        assertEquals("Vodafone", isp)
    }

    @Test
    fun matchSignature_detectsZteH168nAndOrange() {
        val (zte, isp) = RouterCatalog.matchSignature(
            title = "ZXHN H168N V3.5",
            bodySnippet = "Orange DSL Frm_Username"
        )
        assertEquals("zte_h168n", zte.id)
        assertEquals("Orange", isp)
        assertNotNull(zte.targetPaths[RouterPageTarget.DSL_LINE])
    }

    @Test
    fun matchSignature_detectsTpLinkNokiaDlinkZyxelTenda() {
        assertEquals("tplink_vr300_vr400", RouterCatalog.matchSignature("Archer VR300", "TP-Link").first.id)
        assertEquals("nokia_g2425ga", RouterCatalog.matchSignature("G-2425G-A", "Nokia GPON").first.id)
        assertEquals("dlink_dsl_2750u", RouterCatalog.matchSignature("DSL-2750U", "D-Link").first.id)
        assertEquals("zyxel_vmg3625", RouterCatalog.matchSignature("VMG3625-T50B", "Zyxel").first.id)
        assertEquals("tenda_v12_v300", RouterCatalog.matchSignature("Tenda V12", "Tenda").first.id)
    }

    @Test
    fun matchSignature_detectsFiberByGateway1921681001() {
        val (fiber, _) = RouterCatalog.matchSignature(
            title = "Login",
            bodySnippet = "",
            gatewayIp = "192.168.100.1"
        )
        assertEquals("huawei_eg8145v5", fiber.id)
    }
}
