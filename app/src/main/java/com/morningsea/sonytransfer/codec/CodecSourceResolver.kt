package com.morningsea.sonytransfer.codec

import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure Kotlin helpers for resolving download URLs across Official, Mirror, and Custom sources,
 * parsing static `manifest.json`, and performing constant-time SHA-256 verification.
 */
object CodecSourceResolver {

    /**
     * Validates and normalizes an HTTP or HTTPS static directory base URL (strips whitespace and trailing `/`).
     */
    fun normalizeBaseUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
            if (host.any { it.isWhitespace() }) return null
            trimmed
        } catch (_: Exception) {
            null
        }
    }

    fun resolveArtifactUrl(settings: CodecSettings, filename: String): String? {
        val cleanFile = filename.trim().trimStart('/')
        if (cleanFile.isBlank()) return null

        val officialUrl = "${CodecCatalog.OFFICIAL_BASE_URL}/$cleanFile"
        return when (settings.sourceMode) {
            CodecSourceMode.OFFICIAL -> officialUrl
            CodecSourceMode.MIRROR -> {
                val preset = CodecCatalog.MIRROR_PRESETS.firstOrNull { it.id == settings.mirrorPresetId }
                    ?: CodecCatalog.MIRROR_PRESETS.first()
                val prefix = preset.urlPrefix.trimEnd('/')
                "$prefix/$officialUrl"
            }
            CodecSourceMode.CUSTOM -> {
                val base = normalizeBaseUrl(settings.customBaseUrl) ?: return null
                "$base/$cleanFile"
            }
        }
    }

    fun resolveManifestUrl(settings: CodecSettings): String? =
        resolveArtifactUrl(settings, CodecCatalog.MANIFEST_FILENAME)

    /**
     * Constant-time lowercase hex SHA-256 comparison.
     */
    fun verifySha256Hex(actualHex: String, expectedHex: String): Boolean {
        val a = actualHex.trim().lowercase(Locale.US)
        val b = expectedHex.trim().lowercase(Locale.US)
        if (a.length != 64 || b.length != 64) return false
        return MessageDigest.isEqual(
            a.toByteArray(Charsets.US_ASCII),
            b.toByteArray(Charsets.US_ASCII)
        )
    }

    /**
     * Parses static `manifest.json` metadata. Note: callers must NEVER override pinned
     * security SHA-256 digests in [CodecCatalog] with values read from remote manifests.
     */
    fun parseManifest(jsonText: String): ParsedManifest? {
        if (jsonText.isBlank()) return null
        return try {
            val root = JSONObject(jsonText)
            val schemaVersion = root.optInt("schemaVersion", 0)
            if (schemaVersion <= 0) return null
            val tag = root.optString("generatedTag", "")
            val packsObj = root.optJSONObject("packs") ?: return null
            val packs = LinkedHashMap<String, ParsedManifestPack>()

            val packKeys = packsObj.keys()
            while (packKeys.hasNext()) {
                val key = packKeys.next()
                val pObj = packsObj.optJSONObject(key) ?: continue
                val version = pObj.optString("version", "")
                val artsObj = pObj.optJSONObject("artifacts") ?: continue
                val filesByAbi = LinkedHashMap<String, String>()
                val abiKeys = artsObj.keys()
                while (abiKeys.hasNext()) {
                    val abi = abiKeys.next()
                    val aObj = artsObj.optJSONObject(abi) ?: continue
                    val filename = aObj.optString("filename", "").takeIf { it.isNotBlank() } ?: continue
                    filesByAbi[abi] = filename
                }
                packs[key] = ParsedManifestPack(
                    packId = pObj.optString("packId", key),
                    version = version,
                    filenamesByAbi = filesByAbi
                )
            }

            ParsedManifest(
                schemaVersion = schemaVersion,
                generatedTag = tag,
                packs = packs
            )
        } catch (_: Exception) {
            null
        }
    }
}
