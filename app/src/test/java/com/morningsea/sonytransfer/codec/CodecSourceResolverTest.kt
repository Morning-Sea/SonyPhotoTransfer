package com.morningsea.sonytransfer.codec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodecSourceResolverTest {

    @Test
    fun `resolveArtifactUrl supports official, mirror presets, and normalized custom URLs`() {
        val file = "sonytransfer-video-mpv-1.1.0-arm64-v8a.zip"

        val official = CodecSourceResolver.resolveArtifactUrl(
            CodecSettings(sourceMode = CodecSourceMode.OFFICIAL),
            file
        )
        assertEquals(
            "https://github.com/Morning-Sea/SonyPhotoTransfer/releases/download/codecs-v1/$file",
            official
        )

        val mirror = CodecSourceResolver.resolveArtifactUrl(
            CodecSettings(sourceMode = CodecSourceMode.MIRROR, mirrorPresetId = "ghproxy_org"),
            file
        )
        assertEquals(
            "https://gh-proxy.org/https://github.com/Morning-Sea/SonyPhotoTransfer/releases/download/codecs-v1/$file",
            mirror
        )

        val customHttp = CodecSourceResolver.resolveArtifactUrl(
            CodecSettings(
                sourceMode = CodecSourceMode.CUSTOM,
                customBaseUrl = "  http://192.168.1.50:18080/codecs/// "
            ),
            file
        )
        assertEquals("http://192.168.1.50:18080/codecs/$file", customHttp)
    }

    @Test
    fun `normalizeBaseUrl rejects empty and non-http schemes`() {
        assertNull(CodecSourceResolver.normalizeBaseUrl(""))
        assertNull(CodecSourceResolver.normalizeBaseUrl("   "))
        assertNull(CodecSourceResolver.normalizeBaseUrl("ftp://example.com/codecs"))
        assertNull(CodecSourceResolver.normalizeBaseUrl("file:///sdcard/codecs"))
        assertNull(CodecSourceResolver.normalizeBaseUrl("https://"))
        assertEquals(
            "https://cdn.example.com/sony",
            CodecSourceResolver.normalizeBaseUrl("https://cdn.example.com/sony/")
        )
    }

    @Test
    fun `selectBestAbi prioritizes device ABI order and returns null when unsupported`() {
        val arm64 = CodecCatalog.selectBestAbi(
            listOf("arm64-v8a", "armeabi-v7a"),
            CodecCatalog.VIDEO_MPV_SPEC
        )
        assertNotNull(arm64)
        assertEquals("arm64-v8a", arm64?.abi)

        val arm32 = CodecCatalog.selectBestAbi(
            listOf("armeabi-v7a", "armeabi"),
            CodecCatalog.RAW_LIBRAW_SPEC
        )
        assertNotNull(arm32)
        assertEquals("armeabi-v7a", arm32?.abi)

        val none = CodecCatalog.selectBestAbi(
            listOf("mips64", "riscv64"),
            CodecCatalog.VIDEO_MPV_SPEC
        )
        assertNull(none)
    }

    @Test
    fun `verifySha256Hex validates exact match case-insensitively and rejects tampering`() {
        val expected = CodecCatalog.RAW_LIBRAW_SPEC.artifactsByAbi.getValue("arm64-v8a").zipSha256
        assertTrue(CodecSourceResolver.verifySha256Hex(expected, expected))
        assertTrue(CodecSourceResolver.verifySha256Hex(expected.uppercase(), expected))

        val tampered = "f" + expected.drop(1)
        assertFalse(CodecSourceResolver.verifySha256Hex(tampered, expected))
        assertFalse(CodecSourceResolver.verifySha256Hex("short", expected))
    }

    @Test
    fun `parseManifest reads schemaVersion tag and per-abi artifact filenames`() {
        val json = """
            {
              "schemaVersion": 1,
              "generatedTag": "codecs-v1",
              "packs": {
                "raw_libraw": {
                  "packId": "raw_libraw",
                  "version": "2.0.7",
                  "artifacts": {
                    "arm64-v8a": {
                      "filename": "sonytransfer-raw-libraw-2.0.7-arm64-v8a.zip"
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val parsed = CodecSourceResolver.parseManifest(json)
        assertNotNull(parsed)
        assertEquals(1, parsed?.schemaVersion)
        assertEquals("codecs-v1", parsed?.generatedTag)
        assertEquals(
            "sonytransfer-raw-libraw-2.0.7-arm64-v8a.zip",
            parsed?.packs?.get("raw_libraw")?.filenamesByAbi?.get("arm64-v8a")
        )
        assertNull(CodecSourceResolver.parseManifest("not json"))
    }
}
