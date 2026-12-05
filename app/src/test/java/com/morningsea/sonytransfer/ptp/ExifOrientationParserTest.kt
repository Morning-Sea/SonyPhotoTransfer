package com.morningsea.sonytransfer.ptp

import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

class ExifOrientationParserTest {

    @Test
    fun parsesTruncatedSonyJpegWithLargeApp1() {
        // Declared APP1 length 44,641 bytes (0xAE61), buffer truncated to 8192 bytes (Sony DSC02121.JPG layout)
        val jpeg = buildJpegWithExif(
            declaredApp1Len = 44_641,
            littleEndian = true,
            orientation = ExifInterface.ORIENTATION_ROTATE_270,
            totalSize = 8_192,
            includeLeadingApp0 = false
        )
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifHelper.parseOrientationFromHeader(jpeg)
        )
    }

    @Test
    fun parsesBigEndianMotorolaTiffInTruncatedJpeg() {
        val jpeg = buildJpegWithExif(
            declaredApp1Len = 44_641,
            littleEndian = false,
            orientation = ExifInterface.ORIENTATION_ROTATE_90,
            totalSize = 8_192,
            includeLeadingApp0 = false
        )
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifHelper.parseOrientationFromHeader(jpeg)
        )
    }

    @Test
    fun skipsLeadingApp0JfifBeforeApp1() {
        val jpeg = buildJpegWithExif(
            declaredApp1Len = 32_000,
            littleEndian = true,
            orientation = ExifInterface.ORIENTATION_ROTATE_180,
            totalSize = 4_096,
            includeLeadingApp0 = true
        )
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_180,
            ExifHelper.parseOrientationFromHeader(jpeg)
        )
    }

    @Test
    fun parsesTruncatedSonyArwTiffContainer() {
        // Raw TIFF little-endian container with SubIFD pointing beyond buffer + IFD0 0x0112 = 8
        val tiff = buildTiffBlock(
            littleEndian = true,
            orientation = ExifInterface.ORIENTATION_ROTATE_270,
            firstTagId = 0x014A, // SubIFDs
            firstTagType = 4,    // LONG
            firstTagValue = 114_012
        )
        val padded = ByteArray(8_192)
        tiff.copyInto(padded)
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifHelper.parseOrientationFromHeader(padded)
        )
    }

    @Test
    fun returnsUndefinedWhenNoExifOrMalformed() {
        val plainJfif = ByteArrayOutputStream().apply {
            // SOI
            write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
            // APP0 JFIF (len = 16)
            write(byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10))
            write(ByteArray(14))
            // SOS
            write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x08))
            write(ByteArray(16))
        }.toByteArray()

        assertEquals(ExifInterface.ORIENTATION_UNDEFINED, ExifHelper.parseOrientationFromHeader(plainJfif))
        assertEquals(ExifInterface.ORIENTATION_UNDEFINED, ExifHelper.parseOrientationFromHeader(ByteArray(0)))
        assertEquals(ExifInterface.ORIENTATION_UNDEFINED, ExifHelper.parseOrientationFromHeader(ByteArray(10) { 0x42 }))
    }

    private fun buildJpegWithExif(
        declaredApp1Len: Int,
        littleEndian: Boolean,
        orientation: Int,
        totalSize: Int,
        includeLeadingApp0: Boolean
    ): ByteArray {
        val out = ByteArrayOutputStream()
        // SOI
        out.write(0xFF)
        out.write(0xD8)

        if (includeLeadingApp0) {
            out.write(0xFF)
            out.write(0xE0)
            out.write(0x00)
            out.write(0x10) // length = 16 (includes the 2 length bytes)
            out.write(byteArrayOf('J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0))
            out.write(ByteArray(9))
        }

        // APP1 marker + declared length
        out.write(0xFF)
        out.write(0xE1)
        out.write((declaredApp1Len ushr 8) and 0xFF)
        out.write(declaredApp1Len and 0xFF)
        out.write(byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0))

        // Embedded TIFF header + IFD0
        out.write(
            buildTiffBlock(
                littleEndian = littleEndian,
                orientation = orientation,
                firstTagId = 0x010F, // Make (ASCII) pointing far out of truncated buffer
                firstTagType = 2,
                firstTagValue = 25_000
            )
        )

        val prefix = out.toByteArray()
        val truncated = ByteArray(totalSize)
        prefix.copyInto(truncated, endIndex = minOf(prefix.size, truncated.size))
        return truncated
    }

    private fun buildTiffBlock(
        littleEndian: Boolean,
        orientation: Int,
        firstTagId: Int,
        firstTagType: Int,
        firstTagValue: Int
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeU16(v: Int) {
            if (littleEndian) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
            } else {
                out.write((v ushr 8) and 0xFF)
                out.write(v and 0xFF)
            }
        }
        fun writeU32(v: Int) {
            if (littleEndian) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
                out.write((v ushr 16) and 0xFF)
                out.write((v ushr 24) and 0xFF)
            } else {
                out.write((v ushr 24) and 0xFF)
                out.write((v ushr 16) and 0xFF)
                out.write((v ushr 8) and 0xFF)
                out.write(v and 0xFF)
            }
        }

        // Byte order + magic 42 + IFD0 offset (8)
        if (littleEndian) {
            out.write('I'.code)
            out.write('I'.code)
        } else {
            out.write('M'.code)
            out.write('M'.code)
        }
        writeU16(42)
        writeU32(8)

        // IFD0: 2 entries
        writeU16(2)
        // Entry 0: unrelated tag pointing outside buffer
        writeU16(firstTagId)
        writeU16(firstTagType)
        writeU32(10)
        writeU32(firstTagValue)

        // Entry 1: Orientation (0x0112), SHORT (3), count=1, value left-justified in 4 bytes
        writeU16(0x0112)
        writeU16(3)
        writeU32(1)
        writeU16(orientation)
        writeU16(0)

        // Next IFD offset = 0
        writeU32(0)
        return out.toByteArray()
    }
}
