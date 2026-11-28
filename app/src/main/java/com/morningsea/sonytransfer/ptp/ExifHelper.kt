package com.morningsea.sonytransfer.ptp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TAG = "ExifHelper"

/**
 * Structured shooting parameters extracted from JPEG or Sony ARW EXIF headers.
 */
data class PhotoExifInfo(
    val cameraModel: String? = null,
    val lensModel: String? = null,
    val aperture: String? = null,
    val shutterSpeed: String? = null,
    val iso: String? = null,
    val focalLength: String? = null,
    val focalLength35mm: String? = null,
    val exposureBias: String? = null,
    val whiteBalance: String? = null,
    val meteringMode: String? = null,
    val flash: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val dateTime: String? = null,
    val orientation: Int = ExifInterface.ORIENTATION_NORMAL
) {
    val hasShootingParams: Boolean
        get() = aperture != null || shutterSpeed != null || iso != null || focalLength != null

    /** Compact hero pills shown at the bottom of the full-screen viewer */
    fun summaryPills(): List<String> = buildList {
        aperture?.let { add(it) }
        shutterSpeed?.let { add(it) }
        iso?.let { add("ISO $it") }
        focalLength?.let { add(it) }
    }
}

/**
 * Self-contained helper for reading EXIF metadata from both JPEG and Sony ARW files,
 * extracting embedded high-res JPEG previews from Sony ARW RAW containers, and safely
 * decoding orientation-corrected bitmaps without OOM.
 */
object ExifHelper {

    fun readExif(file: File): PhotoExifInfo? {
        if (!file.exists() || file.length() == 0L) return null
        return try {
            val exif = ExifInterface(file.absolutePath)

            val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
            val cameraModel = when {
                model.isBlank() -> make.ifBlank { null }
                make.isNotBlank() && !model.startsWith(make, ignoreCase = true) -> "$make $model"
                else -> model
            }

            val lens = exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim()?.takeIf { it.isNotBlank() }

            val aperture = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0)
                .takeIf { it > 0 }
                ?.let { formatAperture(it) }

            val shutter = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, -1.0)
                .takeIf { it > 0 }
                ?.let { formatShutterSpeed(it) }

            val iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
                ?: exif.getAttribute(ExifInterface.TAG_ISO_SPEED)

            val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
                .takeIf { it > 0 }
                ?.let { formatFocalLength(it) }

            val focal35 = exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, -1)
                .takeIf { it > 0 }
                ?.let { "${it}mm" }

            val bias = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, Double.NaN)
                .takeIf { !it.isNaN() }
                ?.let { formatExposureBias(it) }

            val wb = when (exif.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1)) {
                ExifInterface.WHITE_BALANCE_AUTO.toInt() -> "Auto"
                ExifInterface.WHITE_BALANCE_MANUAL.toInt() -> "Manual"
                else -> null
            }

            val metering = when (exif.getAttributeInt(ExifInterface.TAG_METERING_MODE, -1)) {
                1 -> "Average"
                2 -> "Center-weighted"
                3 -> "Spot"
                4 -> "Multi-spot"
                5 -> "Multi-segment"
                6 -> "Partial"
                else -> null
            }

            val flashVal = exif.getAttributeInt(ExifInterface.TAG_FLASH, -1)
            val flash = if (flashVal >= 0) {
                if ((flashVal and 0x01) != 0) "Fired" else "Did not fire"
            } else null

            val width = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
            val height = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
            val dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )

            PhotoExifInfo(
                cameraModel = cameraModel,
                lensModel = lens,
                aperture = aperture,
                shutterSpeed = shutter,
                iso = iso,
                focalLength = focal,
                focalLength35mm = focal35,
                exposureBias = bias,
                whiteBalance = wb,
                meteringMode = metering,
                flash = flash,
                width = width,
                height = height,
                dateTime = dateTime,
                orientation = orientation
            )
        } catch (e: Exception) {
            Log.w(TAG, "EXIF read failed for ${file.name}: ${e.message}")
            null
        }
    }

    /**
     * Decodes a preview bitmap for either JPEG or Sony ARW files, automatically
     * applying EXIF rotation and downsampling to [maxEdgePx] to prevent GPU/OOM errors.
     */
    fun decodePreviewBitmap(
        file: File,
        photoType: PhotoType,
        orientation: Int = ExifInterface.ORIENTATION_NORMAL,
        maxEdgePx: Int = 2560
    ): Bitmap? {
        return try {
            if (photoType == PhotoType.RAW) {
                val embedded = extractSonyRawPreview(file)
                if (embedded != null) {
                    return decodeSampledBytes(embedded, orientation, maxEdgePx)
                }
            }
            decodeSampledFile(file, orientation, maxEdgePx)
        } catch (e: Exception) {
            Log.w(TAG, "decodePreviewBitmap failed for ${file.name}: ${e.message}")
            null
        }
    }

    /**
     * Extracts the largest embedded JPEG preview inside a Sony `.ARW` RAW file.
     *
     * Sony ARW files embed a 1616x1080 (or full-size) JPEG preview near the beginning of the
     * file (usually within the first 2MB). Extracting it is dramatically faster and far more
     * compatible across Android devices than full software RAW demosaicing.
     */
    fun extractSonyRawPreview(arwFile: File): ByteArray? {
        if (!arwFile.exists()) return null
        // Read up to first 4MB where Sony cameras place the embedded JPEG preview
        val scanLimit = minOf(arwFile.length(), 4L * 1024 * 1024).toInt()
        if (scanLimit < 64) return null

        val data = ByteArray(scanLimit)
        FileInputStream(arwFile).use { fis ->
            var offset = 0
            while (offset < scanLimit) {
                val read = fis.read(data, offset, scanLimit - offset)
                if (read <= 0) break
                offset += read
            }
        }

        // Scan for embedded JPEG segments (SOI = FF D8 FF, EOI = FF D9) and keep the largest one
        var bestStart = -1
        var bestEnd = -1
        var bestLen = 0

        var i = 16
        while (i < data.size - 4) {
            if (data[i] == 0xFF.toByte() &&
                data[i + 1] == 0xD8.toByte() &&
                data[i + 2] == 0xFF.toByte()
            ) {
                val marker = data[i + 3].toInt() and 0xFF
                if (marker in 0xE0..0xEF || marker == 0xDB || marker == 0xC0) {
                    val end = findJpegEnd(data, i + 2)
                    if (end > i) {
                        val len = end - i
                        if (len > bestLen) {
                            bestLen = len
                            bestStart = i
                            bestEnd = end
                        }
                        i = end
                        continue
                    }
                }
            }
            i++
        }

        // Only accept previews larger than 20KB (avoids tiny 160x120 thumbnail if a bigger one exists)
        if (bestStart >= 0 && bestLen > 4096) {
            return data.copyOfRange(bestStart, bestEnd)
        }

        // Fallback to ExifInterface embedded thumbnail
        return try {
            ExifInterface(arwFile.absolutePath).thumbnailBytes
        } catch (_: Exception) {
            null
        }
    }

    private fun findJpegEnd(data: ByteArray, start: Int): Int {
        var j = start
        while (j < data.size - 1) {
            if (data[j] == 0xFF.toByte() && data[j + 1] == 0xD9.toByte()) {
                return j + 2
            }
            j++
        }
        return -1
    }

    private fun decodeSampledFile(file: File, orientation: Int, maxEdgePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        return applyOrientation(raw, orientation)
    }

    /**
     * Reads EXIF Orientation directly from in-memory JPEG bytes (such as PTP GetThumb output).
     */
    fun readOrientationFromBytes(bytes: ByteArray): Int {
        if (bytes.size < 16) return ExifInterface.ORIENTATION_UNDEFINED
        return try {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_UNDEFINED
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_UNDEFINED
        }
    }

    /**
     * Decodes a thumbnail JPEG byte array with proper EXIF orientation correction and bounded
     * dimensions so portrait thumbnails from Sony cameras display upright immediately.
     */
    fun decodeThumbnailBitmap(
        bytes: ByteArray,
        knownOrientation: Int? = null,
        imageWidth: Int = 0,
        imageHeight: Int = 0,
        maxEdgePx: Int = 420
    ): Bitmap? {
        return try {
            val thumbExifOrient = readOrientationFromBytes(bytes)
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val scaled = if (raw.width > maxEdgePx || raw.height > maxEdgePx) {
                val scale = maxEdgePx.toFloat() / maxOf(raw.width, raw.height)
                val s = Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * scale).toInt().coerceAtLeast(1),
                    (raw.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                if (s != raw) raw.recycle()
                s
            } else {
                raw
            }

            val resolvedOrientation = resolveThumbnailOrientation(
                thumbExifOrientation = thumbExifOrient,
                knownFullOrientation = knownOrientation,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                thumbWidth = scaled.width,
                thumbHeight = scaled.height
            )
            applyOrientation(scaled, resolvedOrientation)
        } catch (e: Exception) {
            Log.w(TAG, "decodeThumbnailBitmap failed: ${e.message}")
            null
        }
    }

    /**
     * Pure orientation decision helper (unit-tested):
     * 1. Prefer EXIF orientation embedded inside the thumbnail itself.
     * 2. Fall back to full-image EXIF orientation if previously read/cached.
     * 3. If both are absent/normal, check whether PTP ObjectInfo reports portrait dimensions
     *    (`imageHeight > imageWidth`) while the thumbnail pixels are still landscape.
     */
    fun resolveThumbnailOrientation(
        thumbExifOrientation: Int,
        knownFullOrientation: Int?,
        imageWidth: Int,
        imageHeight: Int,
        thumbWidth: Int,
        thumbHeight: Int
    ): Int {
        if (thumbExifOrientation != ExifInterface.ORIENTATION_UNDEFINED &&
            thumbExifOrientation != ExifInterface.ORIENTATION_NORMAL
        ) {
            return thumbExifOrientation
        }
        if (knownFullOrientation != null &&
            knownFullOrientation != ExifInterface.ORIENTATION_UNDEFINED &&
            knownFullOrientation != ExifInterface.ORIENTATION_NORMAL
        ) {
            return knownFullOrientation
        }
        if (imageWidth > 0 && imageHeight > imageWidth && thumbWidth > thumbHeight) {
            // Sony portrait thumbnails without EXIF are stored sensor-native (rotated 90° CW -> need 270° / 90° CCW)
            return ExifInterface.ORIENTATION_ROTATE_270
        }
        return ExifInterface.ORIENTATION_NORMAL
    }

    fun decodeSampledBytes(bytes: ByteArray, orientation: Int, maxEdgePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
        }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return applyOrientation(raw, orientation)
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxEdgePx: Int): Int {
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= maxEdgePx) {
            longest /= 2
            sample *= 2
        }
        return sample
    }

    fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated != bitmap) bitmap.recycle()
            rotated
        } catch (_: OutOfMemoryError) {
            bitmap
        }
    }

    // ── Formatting Helpers ───────────────────────────────────────────────

    fun formatAperture(fNumber: Double): String {
        val rounded = (fNumber * 10.0).roundToInt() / 10.0
        return if (rounded == rounded.toInt().toDouble()) {
            "f/${rounded.toInt()}"
        } else {
            String.format(Locale.US, "f/%.1f", rounded)
        }
    }

    fun formatShutterSpeed(seconds: Double): String {
        return when {
            seconds >= 1.0 -> {
                if (abs(seconds - seconds.roundToInt()) < 0.05) {
                    "${seconds.roundToInt()}s"
                } else {
                    String.format(Locale.US, "%.1fs", seconds)
                }
            }
            seconds >= 0.3 -> String.format(Locale.US, "%.1fs", seconds)
            else -> {
                val denom = (1.0 / seconds).roundToInt().coerceAtLeast(1)
                "1/${denom}s"
            }
        }
    }

    fun formatFocalLength(mm: Double): String {
        return if (abs(mm - mm.roundToInt()) < 0.05) {
            "${mm.roundToInt()}mm"
        } else {
            String.format(Locale.US, "%.1fmm", mm)
        }
    }

    fun formatExposureBias(ev: Double): String {
        return when {
            abs(ev) < 0.05 -> "0 EV"
            ev > 0 -> String.format(Locale.US, "+%.1f EV", ev)
            else -> String.format(Locale.US, "%.1f EV", ev)
        }
    }
}
