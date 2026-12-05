package com.morningsea.sonytransfer.codec

import android.content.Context
import android.os.Build
import android.util.Log
import com.homesoft.photo.libraw.LibRaw
import dev.jdtech.mpv.MPVLib
import java.io.File
import java.util.Locale

private const val TAG = "NativePackLoader"

/**
 * Verifies, stores, and dynamically loads verified `.so` codec extension packs
 * under `noBackupFilesDir/codecs/<packId>/v<version>/<abi>/`.
 *
 * Enforces read-only permissions (`setWritable(false, false); setReadable(true, true)`)
 * before invoking `System.load()` for Android 14/15 DCL compliance.
 */
object NativePackLoader {

    private const val CODECS_DIR = "codecs"
    private const val TEMP_DOWNLOADS_DIR = "codec_downloads"
    const val INSTALLED_MARKER = ".installed"

    private val loadLock = Any()

    fun codecsRootDir(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, CODECS_DIR)

    fun packRootDir(context: Context, spec: CodecPackSpec): File =
        File(codecsRootDir(context), spec.id.id)

    fun packDir(context: Context, spec: CodecPackSpec, abi: String): File =
        File(packRootDir(context, spec), "v${spec.version}/$abi")

    fun tempDownloadsDir(context: Context): File =
        File(context.applicationContext.cacheDir, TEMP_DOWNLOADS_DIR)

    fun deviceSupportedAbis(): List<String> = Build.SUPPORTED_ABIS.toList()

    fun resolveArtifactForDevice(spec: CodecPackSpec): CodecArtifact? =
        CodecCatalog.selectBestAbi(deviceSupportedAbis(), spec)

    fun isPackInstalled(context: Context, spec: CodecPackSpec): Boolean {
        val artifact = resolveArtifactForDevice(spec) ?: return false
        val dir = packDir(context, spec, artifact.abi)
        if (!dir.isDirectory) return false

        val marker = File(dir, INSTALLED_MARKER)
        if (!marker.isFile) return false
        val recordedSha = runCatching { marker.readText(Charsets.UTF_8).trim() }.getOrNull().orEmpty()
        if (!CodecSourceResolver.verifySha256Hex(recordedSha, artifact.zipSha256)) return false

        return spec.orderedLibraries.all { lib ->
            val f = File(dir, lib)
            f.isFile && f.length() > 0L
        }
    }

    fun installedBytes(context: Context, spec: CodecPackSpec): Long {
        if (!isPackInstalled(context, spec)) return 0L
        val artifact = resolveArtifactForDevice(spec) ?: return 0L
        val dir = packDir(context, spec, artifact.abi)
        return spec.orderedLibraries.sumOf { lib ->
            val f = File(dir, lib)
            if (f.isFile) f.length() else 0L
        }
    }

    fun totalInstalledBytes(context: Context): Long =
        CodecCatalog.ALL_PACKS.sumOf { installedBytes(context, it) }

    fun ensureLoaded(context: Context, spec: CodecPackSpec): Result<Unit> = synchronized(loadLock) {
        val artifact = resolveArtifactForDevice(spec)
            ?: return Result.failure(UnsupportedOperationException("Unsupported device ABI"))

        if (!isPackInstalled(context, spec)) {
            return Result.failure(IllegalStateException("Extension pack ${spec.id.id} is not installed"))
        }

        val alreadyLoaded = when (spec.id) {
            CodecPackId.VIDEO_MPV -> MPVLib.isNativeLoaded()
            CodecPackId.RAW_LIBRAW -> LibRaw.isNativeLoaded()
        }
        if (alreadyLoaded) return Result.success(Unit)

        val dir = packDir(context, spec, artifact.abi)
        return try {
            for (libName in spec.orderedLibraries) {
                val file = File(dir, libName)
                enforceReadOnly(file)
            }
            when (spec.id) {
                CodecPackId.VIDEO_MPV -> MPVLib.loadFromDirectory(dir, spec.orderedLibraries)
                CodecPackId.RAW_LIBRAW -> LibRaw.loadFromDirectory(dir, spec.orderedLibraries)
            }
            Log.i(TAG, "Dynamically loaded ${spec.id.id} v${spec.version} (${artifact.abi})")
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to load ${spec.id.id} (${artifact.abi}): ${t.message}", t)
            Result.failure(t)
        }
    }

    fun enforceReadOnly(file: File) {
        file.setWritable(false, false)
        file.setReadable(true, true)
    }

    fun deletePack(context: Context, spec: CodecPackSpec): Boolean {
        val root = packRootDir(context, spec)
        val ok = if (root.exists()) root.deleteRecursively() else true
        File(tempDownloadsDir(context), "${spec.id.id}.zip.part").delete()
        return ok
    }

    fun purgeTempDownloads(context: Context) {
        tempDownloadsDir(context).listFiles()?.forEach { it.deleteRecursively() }
    }

    fun expectedMarkerValue(sha256: String): String = sha256.trim().lowercase(Locale.US)
}
