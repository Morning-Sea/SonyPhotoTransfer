package com.morningsea.sonytransfer.codec

/**
 * Identifiers for optional downloadable native extension packs.
 */
enum class CodecPackId(val id: String) {
    VIDEO_MPV("video_mpv"),
    RAW_LIBRAW("raw_libraw");

    companion object {
        fun fromId(raw: String): CodecPackId? = entries.firstOrNull { it.id == raw }
    }
}

enum class CodecSourceMode {
    OFFICIAL,
    MIRROR,
    CUSTOM
}

enum class RawDecodeQuality {
    /** Half-resolution Bayer demosaic (~3000x2000 for 24MP) — crisp, fast (~0.5s), low RAM. */
    BALANCED_HD,
    /** Full-resolution Bayer demosaic capped safely to max GPU texture edge (4096px). */
    FULL_RESOLUTION
}

data class MirrorPreset(
    val id: String,
    val label: String,
    val hostHint: String,
    val urlPrefix: String
)

data class CodecArtifact(
    val abi: String,
    val filename: String,
    val zipSizeBytes: Long,
    val extractedSizeBytes: Long,
    val zipSha256: String
)

data class CodecPackSpec(
    val id: CodecPackId,
    val version: String,
    val orderedLibraries: List<String>,
    val artifactsByAbi: Map<String, CodecArtifact>
)

enum class PackInstallStatus {
    NOT_INSTALLED,
    DOWNLOADING,
    VERIFYING,
    EXTRACTING,
    INSTALLED,
    ERROR
}

data class CodecPackState(
    val packId: CodecPackId,
    val status: PackInstallStatus = PackInstallStatus.NOT_INSTALLED,
    val supportedAbi: String? = null,
    val artifact: CodecArtifact? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val installedBytes: Long = 0L,
    val errorMessage: String? = null
) {
    val progress: Float
        get() = when {
            status == PackInstallStatus.INSTALLED -> 1f
            totalBytes <= 0L -> 0f
            else -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        }
}

data class SourceProbeResult(
    val ok: Boolean,
    val latencyMs: Long = 0L,
    val httpCode: Int = 0,
    val resolvedUrl: String = "",
    val errorMessage: String? = null
)

data class CodecSettings(
    val sourceMode: CodecSourceMode = CodecSourceMode.OFFICIAL,
    val mirrorPresetId: String = "ghproxy_org",
    val customBaseUrl: String = "",
    val preferExtensionPlayer: Boolean = true,
    val rawDecodeQuality: RawDecodeQuality = RawDecodeQuality.BALANCED_HD
)

data class ParsedManifestPack(
    val packId: String,
    val version: String,
    val filenamesByAbi: Map<String, String>
)

data class ParsedManifest(
    val schemaVersion: Int,
    val generatedTag: String,
    val packs: Map<String, ParsedManifestPack>
)
