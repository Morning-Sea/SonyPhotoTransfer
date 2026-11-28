package com.morningsea.sonytransfer.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SonyQrParserTest {

    @Test
    fun parsesSonyW01Format() {
        val raw = "W01:S:DIRECT-ab12:ZV-E10;P:e2hDfgho;C:ZV-E10;M:D44DA4A65459;"
        val parsed = SonyQrParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("DIRECT-ab12:ZV-E10", parsed!!.ssid)
        assertEquals("e2hDfgho", parsed.password)
        assertEquals("ZV-E10", parsed.modelName)
        assertEquals("D4:4D:A4:A6:54:59", parsed.macAddress)
    }

    @Test
    fun parsesStandardWifiQrWithEscapes() {
        val raw = """WIFI:T:WPA;S:DIRECT-xy99:ILCE-7M4;P:ab\;cd\\ef;H:false;;"""
        val parsed = SonyQrParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("DIRECT-xy99:ILCE-7M4", parsed!!.ssid)
        assertEquals("ab;cd\\ef", parsed.password)
        assertEquals("ILCE-7M4", parsed.modelName)
        assertNull(parsed.macAddress)
    }

    @Test
    fun rejectsUnrelatedQrStrings() {
        assertNull(SonyQrParser.parse("https://example.com"))
        assertNull(SonyQrParser.parse(""))
        assertNull(SonyQrParser.parse(null))
        assertNull(SonyQrParser.parse("WIFI:T:WPA;P:12345678;;"))
    }
}
