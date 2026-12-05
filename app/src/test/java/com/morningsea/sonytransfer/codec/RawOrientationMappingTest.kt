package com.morningsea.sonytransfer.codec

import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Test

class RawOrientationMappingTest {

    @Test
    fun `libRawFlipToExifOrientation maps all 8 LibRaw flip codes accurately`() {
        assertEquals(ExifInterface.ORIENTATION_NORMAL, RawDecoderEngine.libRawFlipToExifOrientation(0))
        assertEquals(ExifInterface.ORIENTATION_FLIP_HORIZONTAL, RawDecoderEngine.libRawFlipToExifOrientation(1))
        assertEquals(ExifInterface.ORIENTATION_FLIP_VERTICAL, RawDecoderEngine.libRawFlipToExifOrientation(2))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_180, RawDecoderEngine.libRawFlipToExifOrientation(3))
        assertEquals(ExifInterface.ORIENTATION_TRANSPOSE, RawDecoderEngine.libRawFlipToExifOrientation(4))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_270, RawDecoderEngine.libRawFlipToExifOrientation(5))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, RawDecoderEngine.libRawFlipToExifOrientation(6))
        assertEquals(ExifInterface.ORIENTATION_TRANSVERSE, RawDecoderEngine.libRawFlipToExifOrientation(7))
        assertEquals(ExifInterface.ORIENTATION_NORMAL, RawDecoderEngine.libRawFlipToExifOrientation(-1))
    }

    @Test
    fun `resolveRawExifOrientation prefers non-zero LibRaw flip and falls back when zero`() {
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_270,
            RawDecoderEngine.resolveRawExifOrientation(
                libRawFlip = 5,
                fallbackExifOrientation = ExifInterface.ORIENTATION_ROTATE_90
            )
        )
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_270,
            RawDecoderEngine.resolveRawExifOrientation(
                libRawFlip = 0,
                fallbackExifOrientation = ExifInterface.ORIENTATION_ROTATE_270
            )
        )
        assertEquals(
            ExifInterface.ORIENTATION_NORMAL,
            RawDecoderEngine.resolveRawExifOrientation(
                libRawFlip = 0,
                fallbackExifOrientation = ExifInterface.ORIENTATION_UNDEFINED
            )
        )
        assertEquals(
            ExifInterface.ORIENTATION_NORMAL,
            RawDecoderEngine.resolveRawExifOrientation(
                libRawFlip = 0,
                fallbackExifOrientation = ExifInterface.ORIENTATION_NORMAL
            )
        )
    }
}
