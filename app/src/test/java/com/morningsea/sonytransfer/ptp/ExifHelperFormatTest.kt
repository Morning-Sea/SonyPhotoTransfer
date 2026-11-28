package com.morningsea.sonytransfer.ptp

import org.junit.Assert.assertEquals
import org.junit.Test

class ExifHelperFormatTest {

    @Test
    fun formatsCameraExposureParametersCleanly() {
        assertEquals("f/2.8", ExifHelper.formatAperture(2.8))
        assertEquals("f/4", ExifHelper.formatAperture(4.0))
        assertEquals("1/500s", ExifHelper.formatShutterSpeed(0.002))
        assertEquals("1/4s", ExifHelper.formatShutterSpeed(0.25))
        assertEquals("2s", ExifHelper.formatShutterSpeed(2.0))
        assertEquals("35mm", ExifHelper.formatFocalLength(35.0))
        assertEquals("+0.3 EV", ExifHelper.formatExposureBias(0.33))
        assertEquals("-0.7 EV", ExifHelper.formatExposureBias(-0.67))
        assertEquals("0 EV", ExifHelper.formatExposureBias(0.0))
    }

    @Test
    fun classifiesSonyFormatsAndExtensions() {
        assertEquals(PhotoType.RAW, classifyFormat(0xB101, "DSC0001.ARW"))
        assertEquals(PhotoType.VIDEO, classifyFormat(0x0000, "C0001.MP4"))
        assertEquals(PhotoType.VIDEO, classifyFormat(0x0000, "clip.XAVC"))
        assertEquals(PhotoType.JPEG, classifyFormat(0x3801, "DSC0001.JPG"))
    }
}
