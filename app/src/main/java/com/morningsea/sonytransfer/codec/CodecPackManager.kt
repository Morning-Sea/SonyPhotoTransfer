package com.morningsea.sonytransfer.codec

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.morningsea.sonytransfer.transfer.SpeedEtaTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

private const val TAG = "CodecPackManager"

/**
 * Handles multi-source probing, streaming download with live progress/speed,
 * pinned SHA-256 verification, and atomic read-only `.so` extraction.
 */
object CodecPackManager {

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val PROBE_TIMEOUT_MS = 8_000
    private const val MAX_REDIRECTS = 5
    private const val BUFFER_SIZE = 65_536

    data class DownloadProgress(
        val status: PackInstallStatus,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long
    )

    /**
     * Proves connectivity and measures round-trip latency against the currently selected source.
     * Tests `manifest.json` first and falls back to `HEAD` on the compact RAW pack zip for bare
     * static servers that host `.zip` assets directly without a manifest file.
     */
    suspend fun probeSource(context: Context, settings: CodecSettings): SourceProbeResult =
        withContext(Dispatchers.IO) {
            val manifestUrl = CodecSourceResolver.resolveManifestUrl(settings)
                ?: return@withContext SourceProbeResult(
                    ok = false,
                    errorMessage = "Invalid source URL"
                )

            val startedNs = SystemClock.elapsedRealtimeNanos()
            try {
                val (conn, finalUrl) = openWithRedirects(
                    url = manifestUrl,
                    method = "GET",
                    connectTimeoutMs = PROBE_TIMEOUT_MS,
                    readTimeoutMs = PROBE_TIMEOUT_MS
                )
                try {
                    val code = conn.responseCode
                    if (code in 200..299) {
                        val preview = conn.inputStream.bufferedReader().use { r ->
                            val buf = CharArray(8192)
                            val read = r.read(buf)
                            if (read > 0) String(buf, 0, read) else ""
                        }
                        val latency = ((SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000L)
                            .coerceAtLeast(1L)
                        val validManifest = preview.isBlank() ||
                            preview.contains("schemaVersion") ||
                            CodecSourceResolver.parseManifest(preview) != null
                        return@withContext if (validManifest) {
                            SourceProbeResult(
                                ok = true,
                                latencyMs = latency,
                                httpCode = code,
                                resolvedUrl = finalUrl
                            )
                        } else {
                            SourceProbeResult(
                                ok = false,
                                latencyMs = latency,
                                httpCode = code,
                                resolvedUrl = finalUrl,
                                errorMessage = "Unexpected response from manifest endpoint"
                            )
                        }
                    }

                    // Bare static servers may host only the `.zip` files without manifest.json
                    if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                        val fallbackArtifact = NativePackLoader.resolveArtifactForDevice(CodecCatalog.RAW_LIBRAW_SPEC)
                            ?: CodecCatalog.RAW_LIBRAW_SPEC.artifactsByAbi.values.first()
                        val fallbackUrl = CodecSourceResolver.resolveArtifactUrl(settings, fallbackArtifact.filename)
                        if (fallbackUrl != null) {
                            val (headConn, finalZipUrl) = openWithRedirects(
                                url = fallbackUrl,
                                method = "HEAD",
                                connectTimeoutMs = PROBE_TIMEOUT_MS,
                                readTimeoutMs = PROBE_TIMEOUT_MS
                            )
                            try {
                                val headCode = headConn.responseCode
                                val latency = ((SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000L)
                                    .coerceAtLeast(1L)
                                if (headCode in 200..299) {
                                    return@withContext SourceProbeResult(
                                        ok = true,
                                        latencyMs = latency,
                                        httpCode = headCode,
                                        resolvedUrl = finalZipUrl
                                    )
                                }
                            } finally {
                                headConn.disconnect()
                            }
                        }
                    }

                    val latency = ((SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000L)
                        .coerceAtLeast(1L)
                    SourceProbeResult(
                        ok = false,
                        latencyMs = latency,
                        httpCode = code,
                        resolvedUrl = finalUrl,
                        errorMessage = "HTTP $code"
                    )
                } finally {
                    conn.disconnect()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val latency = ((SystemClock.elapsedRealtimeNanos() - startedNs) / 1_000_000L)
                    .coerceAtLeast(1L)
                SourceProbeResult(
                    ok = false,
                    latencyMs = latency,
                    resolvedUrl = manifestUrl,
                    errorMessage = e.message ?: e::class.java.simpleName
                )
            }
        }

    suspend fun downloadAndInstall(
        context: Context,
        spec: CodecPackSpec,
        settings: CodecSettings,
        onProgress: (DownloadProgress) -> Unit
    ): Result<Long> = withContext(Dispatchers.IO) {
        val artifact = NativePackLoader.resolveArtifactForDevice(spec)
            ?: return@withContext Result.failure(UnsupportedOperationException("Unsupported device ABI"))

        val url = CodecSourceResolver.resolveArtifactUrl(settings, artifact.filename)
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid download source URL"))

        val tempDir = NativePackLoader.tempDownloadsDir(context).apply { mkdirs() }
        val partFile = File(tempDir, "${spec.id.id}.zip.part")
        if (partFile.exists()) partFile.delete()

        val packRoot = NativePackLoader.packRootDir(context, spec).apply { mkdirs() }
        val stagingDir = File(packRoot, ".staging_${artifact.abi}_${System.currentTimeMillis()}")

        try {
            onProgress(
                DownloadProgress(
                    status = PackInstallStatus.DOWNLOADING,
                    downloadedBytes = 0L,
                    totalBytes = artifact.zipSizeBytes,
                    speedBytesPerSec = 0L
                )
            )

            val actualSha = streamDownloadWithSha256(
                url = url,
                destFile = partFile,
                expectedSizeFallback = artifact.zipSizeBytes,
                onProgress = onProgress
            )

            currentCoroutineContext().ensureActive()
            onProgress(
                DownloadProgress(
                    status = PackInstallStatus.VERIFYING,
                    downloadedBytes = partFile.length(),
                    totalBytes = partFile.length(),
                    speedBytesPerSec = 0L
                )
            )

            if (!CodecSourceResolver.verifySha256Hex(actualSha, artifact.zipSha256)) {
                throw SecurityException(
                    "SHA-256 verification failed for ${artifact.filename}"
                )
            }

            currentCoroutineContext().ensureActive()
            onProgress(
                DownloadProgress(
                    status = PackInstallStatus.EXTRACTING,
                    downloadedBytes = partFile.length(),
                    totalBytes = partFile.length(),
                    speedBytesPerSec = 0L
                )
            )

            extractAndCommitPack(
                zipFile = partFile,
                spec = spec,
                artifact = artifact,
                packRoot = packRoot,
                stagingDir = stagingDir
            )

            val installedSize = NativePackLoader.installedBytes(context, spec)
            Log.i(TAG, "Installed ${spec.id.id} v${spec.version} (${artifact.abi}): $installedSize bytes")
            Result.success(installedSize)
        } catch (e: CancellationException) {
            stagingDir.deleteRecursively()
            partFile.delete()
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Install failed for ${spec.id.id}: ${e.message}", e)
            stagingDir.deleteRecursively()
            Result.failure(e)
        } finally {
            partFile.delete()
        }
    }

    private suspend fun streamDownloadWithSha256(
        url: String,
        destFile: File,
        expectedSizeFallback: Long,
        onProgress: (DownloadProgress) -> Unit
    ): String {
        val (conn, finalUrl) = openWithRedirects(
            url = url,
            method = "GET",
            connectTimeoutMs = CONNECT_TIMEOUT_MS,
            readTimeoutMs = READ_TIMEOUT_MS
        )
        Log.i(TAG, "Downloading codec pack from $finalUrl")
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }

            val headerLen = conn.contentLengthLong
            val totalBytes = if (headerLen > 0L) headerLen else expectedSizeFallback

            val digest = MessageDigest.getInstance("SHA-256")
            val speedTracker = SpeedEtaTracker(minSampleIntervalMs = 200L)
            speedTracker.reset()

            val buffer = ByteArray(BUFFER_SIZE)
            var downloaded = 0L

            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue

                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read

                        val sample = speedTracker.update(downloaded, totalBytes)
                        if (sample != null) {
                            onProgress(
                                DownloadProgress(
                                    status = PackInstallStatus.DOWNLOADING,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = sample.first
                                )
                            )
                        }
                    }
                    output.flush()
                }
            }

            onProgress(
                DownloadProgress(
                    status = PackInstallStatus.DOWNLOADING,
                    downloadedBytes = downloaded,
                    totalBytes = if (totalBytes > 0L) totalBytes else downloaded,
                    speedBytesPerSec = 0L
                )
            )
            return digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
        } finally {
            conn.disconnect()
        }
    }

    private fun extractAndCommitPack(
        zipFile: File,
        spec: CodecPackSpec,
        artifact: CodecArtifact,
        packRoot: File,
        stagingDir: File
    ) {
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        if (!stagingDir.mkdirs()) {
            throw IOException("Cannot create staging directory")
        }

        val allowed = spec.orderedLibraries.toSet()
        val stagingCanonical = stagingDir.canonicalPath + File.separator
        val buffer = ByteArray(BUFFER_SIZE)

        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }
                val entryName = entry.name.substringAfterLast('/')
                if (entryName in allowed) {
                    val outFile = File(stagingDir, entryName)
                    if (!outFile.canonicalPath.startsWith(stagingCanonical)) {
                        throw SecurityException("Blocked unsafe zip entry: ${entry.name}")
                    }
                    FileOutputStream(outFile).use { out ->
                        while (true) {
                            val n = zis.read(buffer)
                            if (n < 0) break
                            if (n > 0) out.write(buffer, 0, n)
                        }
                    }
                    NativePackLoader.enforceReadOnly(outFile)
                }
                zis.closeEntry()
            }
        }

        for (libName in spec.orderedLibraries) {
            val extracted = File(stagingDir, libName)
            if (!extracted.isFile || extracted.length() <= 0L) {
                throw IOException("Missing required library in archive: $libName")
            }
        }

        val marker = File(stagingDir, NativePackLoader.INSTALLED_MARKER)
        marker.writeText(NativePackLoader.expectedMarkerValue(artifact.zipSha256), Charsets.UTF_8)
        NativePackLoader.enforceReadOnly(marker)

        val versionDir = File(packRoot, "v${spec.version}").apply { mkdirs() }
        val targetDir = File(versionDir, artifact.abi)
        val backupDir = File(packRoot, ".old_${artifact.abi}_${System.currentTimeMillis()}")

        if (targetDir.exists() && !targetDir.renameTo(backupDir)) {
            targetDir.deleteRecursively()
        }
        if (!stagingDir.renameTo(targetDir)) {
            stagingDir.copyRecursively(targetDir, overwrite = true)
            stagingDir.deleteRecursively()
            spec.orderedLibraries.forEach { lib ->
                NativePackLoader.enforceReadOnly(File(targetDir, lib))
            }
            NativePackLoader.enforceReadOnly(File(targetDir, NativePackLoader.INSTALLED_MARKER))
        }
        if (backupDir.exists()) backupDir.deleteRecursively()

        // Clean any older version directories once the new version is committed
        val currentVersionFolderName = "v${spec.version}"
        packRoot.listFiles()?.forEach { child ->
            if (child.name != currentVersionFolderName) {
                child.deleteRecursively()
            }
        }
    }

    private suspend fun openWithRedirects(
        url: String,
        method: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): Pair<HttpURLConnection, String> {
        var currentUrl = url
        var redirects = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = method
                this.connectTimeout = connectTimeoutMs
                this.readTimeout = readTimeoutMs
                setRequestProperty("User-Agent", "SonyPhotoTransfer/2")
                setRequestProperty("Accept-Encoding", "identity")
            }

            val code = try {
                conn.responseCode
            } catch (e: Exception) {
                conn.disconnect()
                throw e
            }

            val isRedirect = code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 ||
                code == 308

            if (!isRedirect) {
                return conn to currentUrl
            }

            val location = conn.getHeaderField("Location")
            conn.disconnect()
            if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                throw IOException("HTTP $code redirect failed")
            }
            currentUrl = URL(URL(currentUrl), location).toString()
            redirects++
        }
    }
}
