package com.morningsea.sonytransfer.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "MediaSaver"

/**
 * Unified storage engine supporting both:
 * 1. Android MediaStore (`DCIM/SonyTransfer`, `Pictures/SonyTransfer`, `DCIM/Camera`, etc.)
 * 2. Arbitrary user-chosen folders via Storage Access Framework (`DocumentFile` / SAF tree URI)
 *
 * Highlights:
 * - True streaming [openOutputStream] so 2GB+ videos write directly to disk without OOM.
 * - Preserves original capture timestamp (`DATE_TAKEN`) so the phone Gallery timeline stays accurate.
 * - Optional `YYYY-MM-DD` date subfolders.
 * - Strict failure cleanup so cancelled or interrupted transfers leave zero broken files behind.
 * - Live destination scanning ([scanExistingFiles]) for dual-layer deduplication.
 */
object MediaSaver {

    enum class MediaType { IMAGE, VIDEO }

    data class StreamHandle(
        val uri: String,
        val stream: OutputStream,
        val isMediaStorePending: Boolean,
        val isSafDocument: Boolean,
        val legacyFilePath: String? = null
    )

    data class ScanOutcome(
        val entries: List<LocalFileEntry>,
        val succeeded: Boolean
    )

    fun resolveMimeType(filename: String, type: MediaType): String = when {
        filename.endsWith(".arw", ignoreCase = true) -> "image/x-sony-arw"
        filename.endsWith(".jpg", ignoreCase = true) ||
            filename.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
        filename.endsWith(".png", ignoreCase = true) -> "image/png"
        filename.endsWith(".mp4", ignoreCase = true) ||
            filename.endsWith(".mov", ignoreCase = true) -> "video/mp4"
        filename.endsWith(".mts", ignoreCase = true) ||
            filename.endsWith(".m2ts", ignoreCase = true) -> "video/mp2t"
        filename.endsWith(".avi", ignoreCase = true) -> "video/x-msvideo"
        else -> if (type == MediaType.VIDEO) "video/mp4" else "image/jpeg"
    }

    /** Formats capture date as `YYYY-MM-DD` when date subfolders are enabled */
    fun formatDateSubfolder(captureDate: Date?): String? {
        if (captureDate == null) return null
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(captureDate)
    }

    /** Checks whether a persisted SAF tree URI is still accessible and writable */
    fun isSafUriValid(context: Context, uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return try {
            val uri = Uri.parse(uriString)
            val doc = DocumentFile.fromTreeUri(context, uri)
            doc != null && doc.exists() && doc.canWrite()
        } catch (_: Exception) {
            false
        }
    }

    // ── Open Streaming Output ────────────────────────────────────────────

    fun openOutputStream(
        context: Context,
        settings: AppSettings,
        filename: String,
        type: MediaType,
        captureDate: Date? = null
    ): Result<StreamHandle> {
        val dateFolder = if (settings.organizeByDate) formatDateSubfolder(captureDate) else null
        val mimeType = resolveMimeType(filename, type)

        // Try SAF first if user configured a custom folder and it's still accessible
        if (settings.storageMode == StorageMode.SAF_TREE && !settings.safTreeUri.isNullOrBlank()) {
            val safResult = openSafStream(context, settings.safTreeUri, filename, mimeType, dateFolder)
            if (safResult.isSuccess) return safResult
            Log.w(TAG, "SAF folder unavailable (${safResult.exceptionOrNull()?.message}), falling back to MediaStore")
        }

        val baseRelPath = settings.mediaStoreRelativePath.trim().trim('/')
            .ifBlank { AppSettings.DEFAULT_RELATIVE_PATH }
        val finalRelPath = if (dateFolder != null) "$baseRelPath/$dateFolder" else baseRelPath

        return openMediaStoreStream(context, finalRelPath, filename, mimeType, type, captureDate)
    }

    private fun openSafStream(
        context: Context,
        treeUriStr: String,
        filename: String,
        mimeType: String,
        dateSubfolder: String?
    ): Result<StreamHandle> {
        return try {
            val treeUri = Uri.parse(treeUriStr)
            var dir = DocumentFile.fromTreeUri(context, treeUri)
                ?: return Result.failure(Exception("Cannot resolve SAF folder"))
            if (!dir.exists() || !dir.canWrite()) {
                return Result.failure(Exception("SAF folder is not writable"))
            }

            if (dateSubfolder != null) {
                dir = dir.findFile(dateSubfolder)?.takeIf { it.isDirectory }
                    ?: dir.createDirectory(dateSubfolder)
                    ?: return Result.failure(Exception("Cannot create date subfolder $dateSubfolder"))
            }

            // Avoid duplicate suffix when re-downloading if an exact file already exists
            dir.findFile(filename)?.takeIf { it.isFile }?.delete()

            val targetDoc = dir.createFile(mimeType, filename)
                ?: return Result.failure(Exception("SAF createFile failed for $filename"))
            val stream = context.contentResolver.openOutputStream(targetDoc.uri)
                ?: run {
                    targetDoc.delete()
                    return Result.failure(Exception("Cannot open SAF output stream"))
                }

            Result.success(
                StreamHandle(
                    uri = targetDoc.uri.toString(),
                    stream = stream,
                    isMediaStorePending = false,
                    isSafDocument = true
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun openMediaStoreStream(
        context: Context,
        relativePath: String,
        filename: String,
        mimeType: String,
        type: MediaType,
        captureDate: Date?
    ): Result<StreamHandle> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collectionUri = if (type == MediaType.VIDEO) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }

                // Ensure compatibility: Android 10+ MediaStore allows DCIM/ and Pictures/ for both
                val safeRelPath = ensureValidMediaStoreRoot(relativePath, type)
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, safeRelPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                    if (captureDate != null) {
                        put(MediaStore.MediaColumns.DATE_TAKEN, captureDate.time)
                    }
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(collectionUri, values)
                    ?: return Result.failure(Exception("MediaStore insert failed"))
                val stream = resolver.openOutputStream(uri)
                    ?: run {
                        try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                        return Result.failure(Exception("Cannot open MediaStore output stream"))
                    }

                Result.success(
                    StreamHandle(
                        uri = uri.toString(),
                        stream = stream,
                        isMediaStorePending = true,
                        isSafDocument = false
                    )
                )
            } else {
                // Android 8–9 direct public storage
                @Suppress("DEPRECATION")
                val root = Environment.getExternalStorageDirectory()
                val dir = File(root, relativePath)
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, filename)
                Result.success(
                    StreamHandle(
                        uri = file.absolutePath,
                        stream = file.outputStream(),
                        isMediaStorePending = false,
                        isSafDocument = false,
                        legacyFilePath = file.absolutePath
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun ensureValidMediaStoreRoot(path: String, type: MediaType): String {
        val clean = path.trim('/')
        val validPrefixes = if (type == MediaType.VIDEO) {
            listOf("DCIM", "Pictures", "Movies")
        } else {
            listOf("DCIM", "Pictures")
        }
        return if (validPrefixes.any { clean.equals(it, true) || clean.startsWith("$it/", true) }) {
            clean
        } else {
            AppSettings.DEFAULT_RELATIVE_PATH
        }
    }

    // ── Finalize & Failure Cleanup ───────────────────────────────────────

    fun finalizeStream(context: Context, handle: StreamHandle) {
        try { handle.stream.flush() } catch (_: Exception) {}
        try { handle.stream.close() } catch (_: Exception) {}

        if (handle.isMediaStorePending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val uri = Uri.parse(handle.uri)
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(uri, values, null, null)
            } catch (e: Exception) {
                Log.w(TAG, "finalizeStream update failed: ${e.message}")
            }
        } else if (handle.legacyFilePath != null) {
            try {
                MediaScannerConnection.scanFile(context, arrayOf(handle.legacyFilePath), null, null)
            } catch (_: Exception) {}
        }
    }

    /** Removes partial / corrupted output whenever a transfer fails or is cancelled */
    fun cleanupFailedStream(context: Context, handle: StreamHandle) {
        try { handle.stream.close() } catch (_: Exception) {}

        when {
            handle.isMediaStorePending && handle.uri.startsWith("content://") -> {
                try {
                    context.contentResolver.delete(Uri.parse(handle.uri), null, null)
                } catch (_: Exception) {}
            }
            handle.isSafDocument && handle.uri.startsWith("content://") -> {
                try {
                    DocumentFile.fromSingleUri(context, Uri.parse(handle.uri))?.delete()
                } catch (_: Exception) {}
            }
            handle.legacyFilePath != null -> {
                try { File(handle.legacyFilePath).delete() } catch (_: Exception) {}
            }
        }
    }

    // ── Fast Copy from Preview Disk Cache ────────────────────────────────

    /**
     * Copies an already-previewed original JPEG from disk cache straight to the target folder,
     * saving a redundant Wi-Fi round-trip.
     */
    fun copyCachedFileToDestination(
        context: Context,
        settings: AppSettings,
        cachedFile: File,
        filename: String,
        type: MediaType,
        captureDate: Date? = null
    ): Result<String> {
        val openResult = openOutputStream(context, settings, filename, type, captureDate)
        if (openResult.isFailure) {
            return Result.failure(openResult.exceptionOrNull() ?: Exception("Cannot open destination"))
        }
        val handle = openResult.getOrThrow()
        return try {
            FileInputStream(cachedFile).use { input ->
                input.copyTo(handle.stream, bufferSize = 64 * 1024)
            }
            finalizeStream(context, handle)
            Result.success(handle.uri)
        } catch (e: Exception) {
            cleanupFailedStream(context, handle)
            Result.failure(e)
        }
    }

    // ── Destination Scan (Layer-2 Deduplication) ─────────────────────────

    /**
     * Scans the active download destination for existing files so already-saved photos
     * (including those saved by older versions of this app) are automatically dimmed.
     */
    fun scanExistingFiles(context: Context, settings: AppSettings): ScanOutcome {
        return try {
            if (settings.storageMode == StorageMode.SAF_TREE && !settings.safTreeUri.isNullOrBlank()) {
                scanSafDirectory(context, settings.safTreeUri)
            } else {
                scanMediaStoreDirectory(context, settings.mediaStoreRelativePath)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Destination scan failed: ${e.message}")
            ScanOutcome(emptyList(), succeeded = false)
        }
    }

    private fun scanSafDirectory(context: Context, treeUriStr: String): ScanOutcome {
        val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUriStr))
            ?: return ScanOutcome(emptyList(), succeeded = false)
        if (!root.exists()) return ScanOutcome(emptyList(), succeeded = false)

        val found = mutableListOf<LocalFileEntry>()
        fun collect(dir: DocumentFile, depth: Int) {
            if (depth > 2) return
            for (child in dir.listFiles()) {
                if (child.isDirectory) {
                    collect(child, depth + 1)
                } else if (child.isFile) {
                    val name = child.name ?: continue
                    found.add(
                        LocalFileEntry(
                            filenameLower = name.lowercase(),
                            fileSize = child.length(),
                            uriString = child.uri.toString()
                        )
                    )
                }
            }
        }
        collect(root, 0)
        return ScanOutcome(found, succeeded = true)
    }

    private fun scanMediaStoreDirectory(context: Context, relativePath: String): ScanOutcome {
        val cleanRel = relativePath.trim().trim('/').ifBlank { AppSettings.DEFAULT_RELATIVE_PATH }
        val found = mutableListOf<LocalFileEntry>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collections = listOf(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            )
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.IS_PENDING
            )
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
            val selectionArgs = arrayOf("$cleanRel%")

            for (collection in collections) {
                context.contentResolver.query(collection, projection, selection, selectionArgs, null)
                    ?.use { cursor ->
                        val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                        val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                        while (cursor.moveToNext()) {
                            val id = cursor.getLong(idIdx)
                            val name = cursor.getString(nameIdx) ?: continue
                            val size = cursor.getLong(sizeIdx)
                            val itemUri = ContentUris.withAppendedId(collection, id).toString()
                            found.add(LocalFileEntry(name.lowercase(), size, itemUri))
                        }
                    }
            }
            return ScanOutcome(found, succeeded = true)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStorageDirectory(), cleanRel)
            if (!dir.exists()) return ScanOutcome(emptyList(), succeeded = true)
            dir.walkTopDown().maxDepth(2).filter { it.isFile }.forEach { f ->
                found.add(LocalFileEntry(f.name.lowercase(), f.length(), f.absolutePath))
            }
            return ScanOutcome(found, succeeded = true)
        }
    }
}
