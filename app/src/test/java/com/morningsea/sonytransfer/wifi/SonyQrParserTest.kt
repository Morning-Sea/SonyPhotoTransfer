package com.morningsea.sonytransfer.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SonyQrParserTest {

    @Test
    fun parsesCompactSonyZvE10W01Format() {
        // Real Sony ZV-E10 QR encodes only the 4-char suffix in S: and model in C:
        val raw = "W01:S:10E1;P:e2hDfgho;C:ZV-E10;M:7AF5057DABDB;"
        val parsed = SonyQrParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("DIRECT-10E1:ZV-E10", parsed!!.ssid)
        assertEquals("e2hDfgho", parsed.password)
        assertEquals("ZV-E10", parsed.modelName)
        assertEquals("7A:F5:05:7D:AB:DB", parsed.macAddress)
    }

    @Test
    fun preservesAlreadyPrefixedSonyW01Format() {
        val raw = "W01:S:DIRECT-ab12:DSC-RX100M7;P:e2hDfgho;C:DSC-RX100M7;M:D44DA4A65459;"
        val parsed = SonyQrParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("DIRECT-ab12:DSC-RX100M7", parsed!!.ssid)
        assertEquals("e2hDfgho", parsed.password)
        assertEquals("DSC-RX100M7", parsed.modelName)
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
