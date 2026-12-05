package com.morningsea.sonytransfer.ptp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MtpPayloadTest {

    @Test
    fun unwrapsValidMtpAuint8JpegPayload() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val len = jpeg.size
        val mtp = byteArrayOf(
            (len and 0xFF).toByte(),
            ((len ushr 8) and 0xFF).toByte(),
            ((len ushr 16) and 0xFF).toByte(),
            ((len ushr 24) and 0xFF).toByte()
        ) + jpeg

        assertArrayEquals(jpeg, unwrapMtpUint8Array(mtp))
    }

    @Test
    fun returnsRawJpegUnchangedWhenNotLengthPrefixed() {
        val rawJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0xFF.toByte(), 0xD9.toByte()
        )
        assertArrayEquals(rawJpeg, unwrapMtpUint8Array(rawJpeg))
    }

    @Test
    fun returnsNullForTruncatedZeroOrGarbagePayloads() {
        // Declared length 20, actual payload 4
        val truncated = byteArrayOf(20, 0, 0, 0, 0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)
        assertNull(unwrapMtpUint8Array(truncated))

        // Declared length 0
        val zeroLen = byteArrayOf(0, 0, 0, 0, 0xFF.toByte(), 0xD8.toByte())
        assertNull(unwrapMtpUint8Array(zeroLen))

        // Random small bytes
        assertNull(unwrapMtpUint8Array(byteArrayOf(0x01, 0x02)))
        assertNull(unwrapMtpUint8Array(ByteArray(0)))
    }

    @Test
    fun parsesMtpUInt64ObjectSizeIncludingTenGbAndZero() {
        val tenGb = 10L * 1024L * 1024L * 1024L
        val tenGbBytes = ByteArray(8) { idx -> ((tenGb ushr (idx * 8)) and 0xFFL).toByte() }
        assertEquals(tenGb, parseMtpUInt64(tenGbBytes))

        assertEquals(0L, parseMtpUInt64(ByteArray(8)))
    }

    @Test
    fun rejectsTruncatedOrSignedOverflowMtpUInt64() {
        assertNull(parseMtpUInt64(ByteArray(7)))

        // MSB set (unsigned > Long.MAX_VALUE) should fail safely rather than returning negative size
        val msbSet = ByteArray(8) { idx -> if (idx == 7) 0x80.toByte() else 0 }
        assertNull(parseMtpUInt64(msbSet))
    }
}
