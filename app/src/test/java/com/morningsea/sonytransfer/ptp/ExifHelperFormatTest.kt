package com.morningsea.sonytransfer.ptp

import androidx.exifinterface.media.ExifInterface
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

    @Test
    fun resolvesThumbnailOrientationAcrossExifAndFallbackCases() {
        // 1. Embedded thumbnail EXIF wins directly (matches DSC02119.JPG Orientation = 8)
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifHelper.resolveThumbnailOrientation(
                thumbExifOrientation = ExifInterface.ORIENTATION_ROTATE_270,
                knownFullOrientation = null,
                imageWidth = 6000,
                imageHeight = 4000,
                thumbWidth = 160,
                thumbHeight = 120
            )
        )

        // 2. Cached full-image EXIF applies when thumbnail lacks EXIF
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifHelper.resolveThumbnailOrientation(
                thumbExifOrientation = ExifInterface.ORIENTATION_UNDEFINED,
                knownFullOrientation = ExifInterface.ORIENTATION_ROTATE_90,
                imageWidth = 6000,
                imageHeight = 4000,
                thumbWidth = 160,
                thumbHeight = 120
            )
        )

        // 3. Portrait ObjectInfo with landscape raw thumbnail falls back cleanly
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifHelper.resolveThumbnailOrientation(
                thumbExifOrientation = ExifInterface.ORIENTATION_NORMAL,
                knownFullOrientation = null,
                imageWidth = 4000,
                imageHeight = 6000,
                thumbWidth = 160,
                thumbHeight = 120
            )
        )

        // 4. Already portrait-rotated thumbnail (e.g. Sony 0xD8B1 120x160) must never double-rotate
        assertEquals(
            ExifInterface.ORIENTATION_NORMAL,
            ExifHelper.resolveThumbnailOrientation(
                thumbExifOrientation = ExifInterface.ORIENTATION_UNDEFINED,
                knownFullOrientation = ExifInterface.ORIENTATION_ROTATE_270,
                imageWidth = 6000,
                imageHeight = 4000,
                thumbWidth = 120,
                thumbHeight = 160
            )
        )
    }
}
