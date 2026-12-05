package com.morningsea.sonytransfer.codec

/**
 * Pinned metadata, download URLs, and cryptographic SHA-256 digests for optional codec packs.
 *
 * Security invariant: expected SHA-256 hashes are compiled into the signed main APK so
 * switching mirrors or self-hosted servers can never weaken integrity verification.
 */
object CodecCatalog {

    const val OFFICIAL_BASE_URL =
        "https://github.com/Morning-Sea/SonyPhotoTransfer/releases/download/codecs-v1"
    const val MANIFEST_FILENAME = "manifest.json"

    val MIRROR_PRESETS = listOf(
        MirrorPreset(
            id = "ghproxy_org",
            label = "gh-proxy.org",
            hostHint = "gh-proxy.org",
            urlPrefix = "https://gh-proxy.org/"
        ),
        MirrorPreset(
            id = "ghfast_top",
            label = "ghfast.top",
            hostHint = "ghfast.top",
            urlPrefix = "https://ghfast.top/"
        )
    )

    val VIDEO_MPV_SPEC = CodecPackSpec(
        id = CodecPackId.VIDEO_MPV,
        version = "1.1.0",
        orderedLibraries = listOf(
            "libc++_shared.so",
            "libavutil.so",
            "libswresample.so",
            "libswscale.so",
            "libavcodec.so",
            "libavformat.so",
            "libavfilter.so",
            "libavdevice.so",
            "libmpv.so",
            "libplayer.so"
        ),
        artifactsByAbi = mapOf(
            "arm64-v8a" to CodecArtifact(
                abi = "arm64-v8a",
                filename = "sonytransfer-video-mpv-1.1.0-arm64-v8a.zip",
                zipSizeBytes = 12545406L,
                extractedSizeBytes = 27376288L,
                zipSha256 = "4d73ba262518b1beb6d4119b0774dcf0949e6c81f456aa8853408a1dbfede696"
            ),
            "armeabi-v7a" to CodecArtifact(
                abi = "armeabi-v7a",
                filename = "sonytransfer-video-mpv-1.1.0-armeabi-v7a.zip",
                zipSizeBytes = 12082305L,
                extractedSizeBytes = 24798120L,
                zipSha256 = "3676260abf305e4ab7dfab6883e71d8181dc073008d87d42535b2aeec6b88fbf"
            ),
            "x86_64" to CodecArtifact(
                abi = "x86_64",
                filename = "sonytransfer-video-mpv-1.1.0-x86_64.zip",
                zipSizeBytes = 13618894L,
                extractedSizeBytes = 32340640L,
                zipSha256 = "a7dd93f7b7eba59a6e42c321b9163e25a715a32204a466f22fffebcd77494240"
            ),
            "x86" to CodecArtifact(
                abi = "x86",
                filename = "sonytransfer-video-mpv-1.1.0-x86.zip",
                zipSizeBytes = 13287751L,
                extractedSizeBytes = 30191308L,
                zipSha256 = "40cf892797cf513f2e977bd4c6430abf9b1c9014f144d64ef4441157e7f66705"
            )
        )
    )

    val RAW_LIBRAW_SPEC = CodecPackSpec(
        id = CodecPackId.RAW_LIBRAW,
        version = "2.0.7",
        orderedLibraries = listOf(
            "libraw.so",
            "libandroidraw.so"
        ),
        artifactsByAbi = mapOf(
            "arm64-v8a" to CodecArtifact(
                abi = "arm64-v8a",
                filename = "sonytransfer-raw-libraw-2.0.7-arm64-v8a.zip",
                zipSizeBytes = 518496L,
                extractedSizeBytes = 1472296L,
                zipSha256 = "794cccca22f5f9e0368cae98f0a9e8e64d20f4c7b2f3bb5c6e00f4fc226105ac"
            ),
            "armeabi-v7a" to CodecArtifact(
                abi = "armeabi-v7a",
                filename = "sonytransfer-raw-libraw-2.0.7-armeabi-v7a.zip",
                zipSizeBytes = 454837L,
                extractedSizeBytes = 1122464L,
                zipSha256 = "70efc27fe3428d3c7882f86b9dc7d567d2c4ce1d6a6040cdc9688c9d906fc65b"
            ),
            "x86_64" to CodecArtifact(
                abi = "x86_64",
                filename = "sonytransfer-raw-libraw-2.0.7-x86_64.zip",
                zipSizeBytes = 524553L,
                extractedSizeBytes = 1534800L,
                zipSha256 = "a75d0dbf72ee5512caaeba7f1e9714449d3f2076d9d1960dbde00b5f1fc2069b"
            ),
            "x86" to CodecArtifact(
                abi = "x86",
                filename = "sonytransfer-raw-libraw-2.0.7-x86.zip",
                zipSizeBytes = 563079L,
                extractedSizeBytes = 1593212L,
                zipSha256 = "1235e4da40dda9bc6a0857cad18b64e9daa471cff851d742ab95589d77b5f2d1"
            )
        )
    )

    val ALL_PACKS = listOf(VIDEO_MPV_SPEC, RAW_LIBRAW_SPEC)

    fun specFor(id: CodecPackId): CodecPackSpec = when (id) {
        CodecPackId.VIDEO_MPV -> VIDEO_MPV_SPEC
        CodecPackId.RAW_LIBRAW -> RAW_LIBRAW_SPEC
    }

    /**
     * Picks the highest-priority supported ABI from [supportedAbis] (usually `Build.SUPPORTED_ABIS`).
     */
    fun selectBestAbi(supportedAbis: List<String>, spec: CodecPackSpec): CodecArtifact? {
        for (abi in supportedAbis) {
            spec.artifactsByAbi[abi]?.let { return it }
        }
        return null
    }
}
