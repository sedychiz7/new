package com.soundcircle.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WifiQrTest {
    @Test
    fun encodesStandardWifiQr() {
        assertEquals("WIFI:T:WPA;S:AndroidShare_1234;P:abcd1234;;", HotspotCredentials("AndroidShare_1234", "abcd1234").toQr())
        assertEquals("WIFI:T:nopass;S:Open;;", HotspotCredentials("Open", null).toQr())
    }

    @Test
    fun escapesSpecialCharacters() {
        val c = HotspotCredentials("Ana's;Net", "p:a,s\\s\"")
        assertEquals("""WIFI:T:WPA;S:Ana's\;Net;P:p\:a\,s\\s\";;""", c.toQr())
        assertEquals(c, HotspotCredentials.parse(c.toQr()))
    }

    @Test
    fun roundTripsAllSecurityTypes() {
        for (c in listOf(
            HotspotCredentials("A", "secret123"),
            HotspotCredentials("B", "secret123", HotspotCredentials.Security.SAE),
            HotspotCredentials("C", null),
        )) assertEquals(c, HotspotCredentials.parse(c.toQr()))
    }

    @Test
    fun parsesFieldsInAnyOrderAndCase() {
        assertEquals(HotspotCredentials("Home", "pw123456"), HotspotCredentials.parse("wifi:S:Home;P:pw123456;T:WPA;H:false;;"))
    }

    @Test
    fun rejectsNonWifiCodes() {
        assertNull(HotspotCredentials.parse("https://example.com"))
        assertNull(HotspotCredentials.parse("WIFI:T:WPA;P:nossid;;"))
    }
}
