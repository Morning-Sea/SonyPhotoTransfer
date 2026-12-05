package com.morningsea.sonytransfer.codec

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import com.homesoft.photo.libraw.LibRaw
import com.morningsea.sonytransfer.ptp.ExifHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "RawDecoderEngine"

/**
 * High-resolution Sony `.ARW` Bayer demosaic engine powered by the optional `raw_libraw` pack.
 *
 * Uses `pfd.detachFd()` for `content://` URIs because `LibRaw_fd_datastream` wraps the descriptor
 * via `::fdopen()` + `fclose()`, preventing Android 11+ `fdsan` double-close crashes.
 */
object RawDecoderEngine {

    private const val MAX_GPU_EDGE_PX = 4096

    private val decodeMutex = Mutex()
    private val memoryBitmapCache = LruCache<String, Bitmap>(2)

    fun isAvailable(context: Context): Boolean =
        NativePackLoader.isPackInstalled(context, CodecCatalog.RAW_LIBRAW_SPEC)

    fun clearCache() {
        memoryBitmapCache.evictAll()
    }

    /**
     * Maps `libraw.imgdata.sizes.flip` (`0..7`) returned by `LibRaw.getOrientation()`
     * into the corresponding `androidx.exifinterface.media.ExifInterface` orientation constant.
     *
     * Note: `AndroidLibRaw.doGetBitmap()` copies `imgdata.image` directly without running
     * `dcraw_make_mem_image()`, so we must apply `flip` rotation explicitly in Kotlin.
     */
    fun libRawFlipToExifOrientation(flip: Int): Int = when (flip) {
        0 -> ExifInterface.ORIENTATION_NORMAL
        1 -> ExifInterface.ORIENTATION_FLIP_HORIZONTAL
        2 -> ExifInterface.ORIENTATION_FLIP_VERTICAL
        3 -> ExifInterface.ORIENTATION_ROTATE_180
        4 -> ExifInterface.ORIENTATION_TRANSPOSE
        5 -> ExifInterface.ORIENTATION_ROTATE_270
        6 -> ExifInterface.ORIENTATION_ROTATE_90
        7 -> ExifInterface.ORIENTATION_TRANSVERSE
        else -> ExifInterface.ORIENTATION_NORMAL
    }

    /**
     * Resolves the effective EXIF orientation for a decoded RAW bitmap, preferring non-zero
     * `libRawFlip` and falling back to [fallbackExifOrientation] if LibRaw reports `0`.
     */
    fun resolveRawExifOrientation(
        libRawFlip: Int,
        fallbackExifOrientation: Int
    ): Int {
        if (libRawFlip > 0) {
            return libRawFlipToExifOrientation(libRawFlip)
        }
        return if (fallbackExifOrientation in 2..8) {
            fallbackExifOrientation
        } else {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    suspend fun decodeUri(
        context: Context,
        uri: Uri,
        knownSize: Long,
        quality: RawDecodeQuality,
        maxEdgePx: Int = MAX_GPU_EDGE_PX,
        fallbackExifOrientation: Int = ExifInterface.ORIENTATION_UNDEFINED
    ): Bitmap? {
        val cacheKey = "uri:$uri|$knownSize|${quality.name}"
        memoryBitmapCache.get(cacheKey)?.let { return it }

        return withContext(Dispatchers.IO) {
            decodeMutex.withLock {
                memoryBitmapCache.get(cacheKey)?.let { return@withLock it }
                currentCoroutineContext().ensureActive()

                val loaded = NativePackLoader.ensureLoaded(context, CodecCatalog.RAW_LIBRAW_SPEC)
                if (loaded.isFailure) return@withLock null

                var detachedFd = -1
                try {
                    val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                        ?: return@withLock null
                    detachedFd = pfd.detachFd()

                    currentCoroutineContext().ensureActive()

                    LibRaw().use { libRaw ->
                        val fdToPass = detachedFd
                        detachedFd = -1 // LibRaw_fd_datastream calls fdopen + fclose inside openFd
                        val rc = libRaw.openFd(fdToPass)
                        if (rc != 0) {
                            Log.w(TAG, "LibRaw openFd($uri) failed: rc=$rc")
                            return@withLock null
                        }
                        val bmp = processConfiguredBitmap(
                            libRaw = libRaw,
                            quality = quality,
                            maxEdgePx = maxEdgePx,
                            fallbackExifOrientation = fallbackExifOrientation
                        )
                        if (bmp != null) {
                            memoryBitmapCache.put(cacheKey, bmp)
                        }
                        bmp
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "decodeUri failed for $uri: ${t.message}")
                    null
                } finally {
                    if (detachedFd >= 0) {
                        runCatching { ParcelFileDescriptor.adoptFd(detachedFd).close() }
                    }
                }
            }
        }
    }

    suspend fun decodeFile(
        context: Context,
        file: File,
        quality: RawDecodeQuality,
        maxEdgePx: Int = MAX_GPU_EDGE_PX,
        fallbackExifOrientation: Int = ExifInterface.ORIENTATION_UNDEFINED
    ): Bitmap? {
        if (!file.isFile || file.length() <= 0L) return null
        val cacheKey = "file:${file.absolutePath}|${file.length()}|${quality.name}"
        memoryBitmapCache.get(cacheKey)?.let { return it }

        return withContext(Dispatchers.IO) {
            decodeMutex.withLock {
                memoryBitmapCache.get(cacheKey)?.let { return@withLock it }
                currentCoroutineContext().ensureActive()

                val loaded = NativePackLoader.ensureLoaded(context, CodecCatalog.RAW_LIBRAW_SPEC)
                if (loaded.isFailure) return@withLock null

                try {
                    LibRaw().use { libRaw ->
                        val rc = libRaw.open(file.absolutePath)
                        if (rc != 0) {
                            Log.w(TAG, "LibRaw open(${file.name}) failed: rc=$rc")
                            return@withLock null
                        }
                        val bmp = processConfiguredBitmap(
                            libRaw = libRaw,
                            quality = quality,
                            maxEdgePx = maxEdgePx,
                            fallbackExifOrientation = fallbackExifOrientation
                        )
                        if (bmp != null) {
                            memoryBitmapCache.put(cacheKey, bmp)
                        }
                        bmp
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "decodeFile failed for ${file.name}: ${t.message}")
                    null
                }
            }
        }
    }

    private suspend fun processConfiguredBitmap(
        libRaw: LibRaw,
        quality: RawDecodeQuality,
        maxEdgePx: Int,
        fallbackExifOrientation: Int
    ): Bitmap? {
        currentCoroutineContext().ensureActive()

        libRaw.setCameraWhiteBalance(true)
        libRaw.setUseCameraMatrix(LibRaw.USE_CAMERA_MATRIX_DEFAULT)
        libRaw.setOutputColorSpace(LibRaw.COLORSPACE_SRGB)
        libRaw.setAutoBrightness(true)
        libRaw.setHighlightMode(2)
        libRaw.setOrientation(LibRaw.ROTATE_DEFAULT)
        libRaw.setQuality(3) // AHD demosaic
        libRaw.setHalfSize(quality == RawDecodeQuality.BALANCED_HD)

        val rc = libRaw.dcrawProcess()
        if (rc != 0) {
            Log.w(TAG, "dcrawProcess failed: rc=$rc")
            return null
        }

        currentCoroutineContext().ensureActive()
        val libRawFlip = libRaw.orientation
        val rawBitmap = libRaw.getMutableBitmap(Bitmap.Config.ARGB_8888) ?: return null
        val capped = capMaxEdge(rawBitmap, maxEdgePx)
        val resolvedOrient = resolveRawExifOrientation(libRawFlip, fallbackExifOrientation)
        val oriented = ExifHelper.applyOrientation(capped, resolvedOrient)
        Log.i(
            TAG,
            "Decoded RAW: raw=${rawBitmap.width}x${rawBitmap.height}, flip=$libRawFlip -> " +
                "exifOrient=$resolvedOrient -> final=${oriented.width}x${oriented.height}"
        )
        return oriented
    }

    private fun capMaxEdge(bitmap: Bitmap, maxEdgePx: Int): Bitmap {
        if (maxEdgePx <= 0) return bitmap
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxEdgePx) return bitmap

        val scale = maxEdgePx.toFloat() / longest.toFloat()
        val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        if (scaled != bitmap) {
            bitmap.recycle()
        }
        return scaled
    }
}
