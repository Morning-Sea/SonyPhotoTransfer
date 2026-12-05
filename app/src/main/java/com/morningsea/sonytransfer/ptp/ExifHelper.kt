package com.morningsea.sonytransfer.ptp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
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
            parseExif(ExifInterface(file.absolutePath))
        } catch (e: Exception) {
            Log.w(TAG, "EXIF read failed for ${file.name}: ${e.message}")
            null
        }
    }

    fun readExif(context: Context, uri: Uri): PhotoExifInfo? {
        val fromFd = try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                parseExif(ExifInterface(pfd.fileDescriptor))
            }
        } catch (e: Exception) {
            Log.d(TAG, "EXIF fd read failed for $uri: ${e.message}")
            null
        }
        if (fromFd != null) return fromFd

        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                parseExif(ExifInterface(stream))
            }
        } catch (e: Exception) {
            Log.w(TAG, "EXIF stream read failed for $uri: ${e.message}")
            null
        }
    }

    fun readOrientation(context: Context, uri: Uri): Int {
        val fromFd = try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                ExifInterface(pfd.fileDescriptor).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_UNDEFINED
                )
            }
        } catch (_: Exception) {
            null
        }
        if (fromFd != null && fromFd != ExifInterface.ORIENTATION_UNDEFINED) return fromFd

        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun parseExif(exif: ExifInterface): PhotoExifInfo {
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

        return PhotoExifInfo(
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

    fun decodePreviewBitmap(
        context: Context,
        uri: Uri,
        photoType: PhotoType,
        orientation: Int = ExifInterface.ORIENTATION_NORMAL,
        maxEdgePx: Int = 2560
    ): Bitmap? {
        return try {
            if (photoType == PhotoType.RAW) {
                val embedded = extractSonyRawPreview(context, uri)
                if (embedded != null) {
                    return decodeSampledBytes(embedded, orientation, maxEdgePx)
                }
            }
            decodeSampledUri(context, uri, orientation, maxEdgePx)
        } catch (e: Exception) {
            Log.w(TAG, "decodePreviewBitmap(uri) failed for $uri: ${e.message}")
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
        val embedded = try {
            FileInputStream(arwFile).use { fis ->
                extractSonyRawPreview(fis)
            }
        } catch (_: Exception) {
            null
        }
        if (embedded != null) return embedded

        // Fallback to ExifInterface embedded thumbnail
        return try {
            ExifInterface(arwFile.absolutePath).thumbnailBytes
        } catch (_: Exception) {
            null
        }
    }

    fun extractSonyRawPreview(
        context: Context,
        uri: Uri,
        knownSize: Long = -1L
    ): ByteArray? {
        val cap = if (knownSize > 0L) {
            minOf(knownSize, 4L * 1024 * 1024).toInt()
        } else {
            4 * 1024 * 1024
        }
        val embedded = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                extractSonyRawPreview(stream, maxBytes = cap)
            }
        } catch (_: Exception) {
            null
        }
        if (embedded != null) return embedded

        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                ExifInterface(pfd.fileDescriptor).thumbnailBytes
            }
        } catch (_: Exception) {
            null
        }
    }

    fun extractSonyRawPreview(
        inputStream: InputStream,
        maxBytes: Int = 4 * 1024 * 1024
    ): ByteArray? {
        if (maxBytes < 64) return null
        val baos = ByteArrayOutputStream(minOf(maxBytes, 512 * 1024))
        val buf = ByteArray(64 * 1024)
        var remaining = maxBytes
        while (remaining > 0) {
            val read = inputStream.read(buf, 0, minOf(buf.size, remaining))
            if (read <= 0) break
            baos.write(buf, 0, read)
            remaining -= read
        }
        val data = baos.toByteArray()
        return scanEmbeddedJpeg(data)
    }

    private fun scanEmbeddedJpeg(data: ByteArray): ByteArray? {
        if (data.size < 64) return null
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

        // Only accept previews larger than 4KB (avoids tiny headers if a bigger preview exists)
        return if (bestStart >= 0 && bestLen > 4096) {
            data.copyOfRange(bestStart, bestEnd)
        } else {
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

    private fun decodeSampledUri(
        context: Context,
        uri: Uri,
        orientation: Int,
        maxEdgePx: Int
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
        }
        val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)
        } ?: return null
        return applyOrientation(raw, orientation)
    }

    /**
     * Truncation-tolerant pure-Kotlin EXIF orientation parser for partial file headers (e.g. first 8 KB).
     * Reads IFD0 tag 0x0112 directly from JPEG APP1 ("Exif\0\0") or raw TIFF/ARW containers even when
     * the full segment length exceeds the fetched byte buffer.
     */
    fun parseOrientationFromHeader(bytes: ByteArray): Int {
        if (bytes.size < 8) return ExifInterface.ORIENTATION_UNDEFINED
        return try {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            when {
                b0 == 0xFF && b1 == 0xD8 -> parseJpegHeaderOrientation(bytes)
                isTiffHeader(bytes, 0) -> parseTiffOrientation(bytes, 0)
                else -> ExifInterface.ORIENTATION_UNDEFINED
            }
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_UNDEFINED
        }
    }

    private fun parseJpegHeaderOrientation(bytes: ByteArray): Int {
        var i = 2
        while (i < bytes.size) {
            if ((bytes[i].toInt() and 0xFF) != 0xFF) break
            while (i < bytes.size && (bytes[i].toInt() and 0xFF) == 0xFF) {
                i++
            }
            if (i >= bytes.size) break
            val marker = bytes[i].toInt() and 0xFF
            i++

            // Standalone markers without payload length
            if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8) {
                continue
            }
            if (marker == 0xDA || marker == 0xD9) break

            if (i + 2 > bytes.size) break
            val segLen = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            if (segLen < 2) break

            if (marker == 0xE1 && i + 8 <= bytes.size &&
                bytes[i + 2] == 'E'.code.toByte() &&
                bytes[i + 3] == 'x'.code.toByte() &&
                bytes[i + 4] == 'i'.code.toByte() &&
                bytes[i + 5] == 'f'.code.toByte() &&
                bytes[i + 6] == 0.toByte() &&
                bytes[i + 7] == 0.toByte()
            ) {
                val orient = parseTiffOrientation(bytes, i + 8)
                if (orient != ExifInterface.ORIENTATION_UNDEFINED) return orient
            }

            val next = i.toLong() + segLen.toLong()
            if (next > bytes.size) break
            i = next.toInt()
        }
        return ExifInterface.ORIENTATION_UNDEFINED
    }

    private fun isTiffHeader(bytes: ByteArray, base: Int): Boolean {
        if (base < 0 || base + 4 > bytes.size) return false
        val isLe = bytes[base] == 'I'.code.toByte() &&
            bytes[base + 1] == 'I'.code.toByte() &&
            bytes[base + 2] == 0x2A.toByte() &&
            bytes[base + 3] == 0x00.toByte()
        val isBe = bytes[base] == 'M'.code.toByte() &&
            bytes[base + 1] == 'M'.code.toByte() &&
            bytes[base + 2] == 0x00.toByte() &&
            bytes[base + 3] == 0x2A.toByte()
        return isLe || isBe
    }

    private fun parseTiffOrientation(bytes: ByteArray, base: Int): Int {
        if (base < 0 || base + 8 > bytes.size) return ExifInterface.ORIENTATION_UNDEFINED
        val littleEndian = when {
            bytes[base] == 'I'.code.toByte() && bytes[base + 1] == 'I'.code.toByte() -> true
            bytes[base] == 'M'.code.toByte() && bytes[base + 1] == 'M'.code.toByte() -> false
            else -> return ExifInterface.ORIENTATION_UNDEFINED
        }
        if (readU16(bytes, base + 2, littleEndian) != 42) {
            return ExifInterface.ORIENTATION_UNDEFINED
        }
        val ifd0Rel = readU32(bytes, base + 4, littleEndian)
        if (ifd0Rel < 8L || base + ifd0Rel + 2L > bytes.size) {
            return ExifInterface.ORIENTATION_UNDEFINED
        }
        val ifd0 = (base + ifd0Rel).toInt()
        val entryCount = readU16(bytes, ifd0, littleEndian)
        for (k in 0 until entryCount) {
            val entry = ifd0 + 2 + k * 12
            if (entry + 12 > bytes.size) break
            val tag = readU16(bytes, entry, littleEndian)
            if (tag == 0x0112) {
                val value = readU16(bytes, entry + 8, littleEndian)
                return if (value in 1..8) value else ExifInterface.ORIENTATION_UNDEFINED
            }
        }
        return ExifInterface.ORIENTATION_UNDEFINED
    }

    private fun readU16(bytes: ByteArray, offset: Int, littleEndian: Boolean): Int {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        return if (littleEndian) b0 or (b1 shl 8) else (b0 shl 8) or b1
    }

    private fun readU32(bytes: ByteArray, offset: Int, littleEndian: Boolean): Long {
        val b0 = bytes[offset].toLong() and 0xFFL
        val b1 = bytes[offset + 1].toLong() and 0xFFL
        val b2 = bytes[offset + 2].toLong() and 0xFFL
        val b3 = bytes[offset + 3].toLong() and 0xFFL
        return if (littleEndian) {
            b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    /**
     * Reads EXIF Orientation directly from in-memory JPEG bytes (such as PTP GetThumb output).
     */
    fun readOrientationFromBytes(bytes: ByteArray): Int {
        val fast = parseOrientationFromHeader(bytes)
        if (fast != ExifInterface.ORIENTATION_UNDEFINED) return fast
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
            val swapsAxes = knownFullOrientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                knownFullOrientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                knownFullOrientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                knownFullOrientation == ExifInterface.ORIENTATION_TRANSVERSE
            if (swapsAxes && thumbHeight > thumbWidth) {
                // Thumbnail pixels (e.g. Sony 0xD8B1) are already portrait-rotated; avoid double-rotation
                return ExifInterface.ORIENTATION_NORMAL
            }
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
