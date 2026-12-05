package com.morningsea.sonytransfer.local

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.LruCache
import android.util.Size
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.exifinterface.media.ExifInterface
import com.morningsea.sonytransfer.PreviewState
import com.morningsea.sonytransfer.ptp.ExifHelper
import com.morningsea.sonytransfer.ptp.PhotoType
import com.morningsea.sonytransfer.ptp.classifyFormat
import com.morningsea.sonytransfer.storage.AppSettings
import com.morningsea.sonytransfer.storage.MediaSaver
import com.morningsea.sonytransfer.storage.StorageMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

private const val TAG = "LocalMediaRepo"

/**
 * Self-contained repository for querying, decoding thumbnails/EXIF/previews,
 * and safely deleting locally stored photos, Sony `.ARW` RAWs, and videos.
 */
object LocalMediaRepository {

    private const val ARW_THUMB_DIR = "local_arw_thumbs"

    private val memoryThumbCache = LruCache<String, Bitmap>(180)
    private val thumbSemaphore = Semaphore(4)

    data class LocalScanResult(
        val items: List<LocalMediaItem>,
        val albums: List<LocalAlbumSummary>,
        val hasPermission: Boolean,
        val isSafUnavailable: Boolean
    )

    sealed interface DeleteOutcome {
        data class Completed(
            val deletedItems: List<LocalMediaItem>,
            val failedCount: Int
        ) : DeleteOutcome

        data class NeedsSystemApproval(
            val intentSender: IntentSender,
            val alreadyDeleted: List<LocalMediaItem>,
            val pendingItems: List<LocalMediaItem>
        ) : DeleteOutcome
    }

    fun hasStorageReadPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val img = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) ==
                PackageManager.PERMISSION_GRANTED
            val vid = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) ==
                PackageManager.PERMISSION_GRANTED
            val userSelected = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
            img || vid || userSelected
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun queryMedia(
        context: Context,
        settings: AppSettings,
        scope: LocalBrowseScope
    ): LocalScanResult {
        val hasPerm = hasStorageReadPermission(context)
        val albums = queryDeviceAlbums(context)

        if (scope is LocalBrowseScope.DownloadFolder &&
            settings.storageMode == StorageMode.SAF_TREE &&
            !settings.safTreeUri.isNullOrBlank()
        ) {
            val safValid = MediaSaver.isSafUriValid(context, settings.safTreeUri)
            if (safValid) {
                val safItems = querySafDirectory(context, settings.safTreeUri)
                return LocalScanResult(
                    items = safItems,
                    albums = albums,
                    hasPermission = true,
                    isSafUnavailable = false
                )
            }
            val fallbackItems = queryMediaStore(
                context = context,
                relativePathFilter = settings.mediaStoreRelativePath,
                bucketIdFilter = null
            )
            return LocalScanResult(
                items = fallbackItems,
                albums = albums,
                hasPermission = hasPerm,
                isSafUnavailable = true
            )
        }

        val items = when (scope) {
            is LocalBrowseScope.DownloadFolder -> queryMediaStore(
                context = context,
                relativePathFilter = settings.mediaStoreRelativePath,
                bucketIdFilter = null
            )
            is LocalBrowseScope.AllDeviceMedia -> queryMediaStore(
                context = context,
                relativePathFilter = null,
                bucketIdFilter = null
            )
            is LocalBrowseScope.DeviceAlbum -> queryMediaStore(
                context = context,
                relativePathFilter = null,
                bucketIdFilter = scope.bucketId
            )
        }

        return LocalScanResult(
            items = items,
            albums = albums,
            hasPermission = hasPerm || items.isNotEmpty(),
            isSafUnavailable = false
        )
    }

    private fun querySafDirectory(context: Context, treeUriStr: String): List<LocalMediaItem> {
        val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUriStr)) ?: return emptyList()
        if (!root.exists()) return emptyList()
        val rootLabel = root.name ?: "SAF"
        val found = mutableListOf<LocalMediaItem>()

        fun walk(dir: DocumentFile, depth: Int, folderLabel: String) {
            if (depth > 2) return
            for (child in dir.listFiles()) {
                val name = child.name ?: continue
                if (name.startsWith(".")) continue
                if (child.isDirectory) {
                    walk(child, depth + 1, "$folderLabel/$name")
                } else if (child.isFile) {
                    val photoType = classifyFormat(0, name)
                    if (photoType == PhotoType.OTHER) continue
                    val uriStr = child.uri.toString()
                    val mime = child.type?.takeIf { it.isNotBlank() } ?: MediaSaver.resolveMimeType(
                        name,
                        if (photoType == PhotoType.VIDEO) MediaSaver.MediaType.VIDEO else MediaSaver.MediaType.IMAGE
                    )
                    val modified = child.lastModified().coerceAtLeast(0L)
                    found.add(
                        LocalMediaItem(
                            id = "saf:$uriStr",
                            uriString = uriStr,
                            displayName = name,
                            relativePath = folderLabel,
                            bucketId = null,
                            bucketName = rootLabel,
                            mimeType = mime,
                            fileSize = child.length().coerceAtLeast(0L),
                            width = 0,
                            height = 0,
                            durationMs = 0L,
                            captureDateMs = modified,
                            photoType = photoType,
                            isMediaStore = false
                        )
                    )
                }
            }
        }

        walk(root, 0, rootLabel)
        return found
    }

    private fun queryMediaStore(
        context: Context,
        relativePathFilter: String?,
        bucketIdFilter: String?
    ): List<LocalMediaItem> {
        val results = mutableListOf<LocalMediaItem>()
        results += queryCollection(
            context = context,
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            isVideoCollection = false,
            relativePathFilter = relativePathFilter,
            bucketIdFilter = bucketIdFilter
        )
        results += queryCollection(
            context = context,
            collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            isVideoCollection = true,
            relativePathFilter = relativePathFilter,
            bucketIdFilter = bucketIdFilter
        )
        return results
    }

    private fun queryCollection(
        context: Context,
        collection: Uri,
        isVideoCollection: Boolean,
        relativePathFilter: String?,
        bucketIdFilter: String?
    ): List<LocalMediaItem> {
        val found = mutableListOf<LocalMediaItem>()
        val cleanRel = relativePathFilter?.trim()?.trim('/')?.ifBlank { AppSettings.DEFAULT_RELATIVE_PATH }

        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add("datetaken")
            add("bucket_id")
            add("bucket_display_name")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
            } else {
                add(MediaStore.MediaColumns.DATA)
            }
            if (isVideoCollection) {
                add(MediaStore.Video.VideoColumns.DURATION)
            }
        }.toTypedArray()

        val selectionParts = mutableListOf<String>()
        val selectionArgs = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selectionParts += "${MediaStore.MediaColumns.IS_PENDING} = 0"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                selectionParts += "${MediaStore.MediaColumns.IS_TRASHED} = 0"
            }
            if (cleanRel != null) {
                selectionParts += "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
                selectionArgs += "$cleanRel/%"
            }
        } else if (cleanRel != null) {
            selectionParts += "${MediaStore.MediaColumns.DATA} LIKE ?"
            selectionArgs += "%/$cleanRel/%"
        }

        if (!bucketIdFilter.isNullOrBlank()) {
            selectionParts += "bucket_id = ?"
            selectionArgs += bucketIdFilter
        }

        val selection = selectionParts.joinToString(" AND ").ifBlank { null }
        val args = selectionArgs.toTypedArray().takeIf { it.isNotEmpty() }

        try {
            context.contentResolver.query(collection, projection, selection, args, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val widthIdx = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val heightIdx = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val modIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val takenIdx = cursor.getColumnIndex("datetaken")
                val bucketIdIdx = cursor.getColumnIndex("bucket_id")
                val bucketNameIdx = cursor.getColumnIndex("bucket_display_name")
                val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                } else {
                    cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                }
                val durIdx = if (isVideoCollection) {
                    cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
                } else -1

                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (name.isNullOrBlank()) continue
                    if (name.startsWith(".pending", ignoreCase = true) ||
                        name.startsWith(".trashed", ignoreCase = true) ||
                        name.startsWith(".")
                    ) continue

                    val pType = classifyFormat(0, name).let { classified ->
                        if (classified != PhotoType.OTHER) classified
                        else if (isVideoCollection) PhotoType.VIDEO else PhotoType.JPEG
                    }
                    if (pType == PhotoType.OTHER) continue

                    val id = cursor.getLong(idIdx)
                    val contentUri = ContentUris.withAppendedId(collection, id).toString()
                    val mime = (if (mimeIdx >= 0) cursor.getString(mimeIdx) else null)
                        ?: MediaSaver.resolveMimeType(
                            name,
                            if (pType == PhotoType.VIDEO) MediaSaver.MediaType.VIDEO else MediaSaver.MediaType.IMAGE
                        )
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                    val width = if (widthIdx >= 0) cursor.getInt(widthIdx).coerceAtLeast(0) else 0
                    val height = if (heightIdx >= 0) cursor.getInt(heightIdx).coerceAtLeast(0) else 0
                    val takenMs = if (takenIdx >= 0) cursor.getLong(takenIdx).coerceAtLeast(0L) else 0L
                    val modifiedMs = if (modIdx >= 0) cursor.getLong(modIdx).coerceAtLeast(0L) * 1000L else 0L
                    val captureMs = if (takenMs > 0L) takenMs else modifiedMs
                    val durationMs = if (durIdx >= 0) cursor.getLong(durIdx).coerceAtLeast(0L) else 0L
                    val bId = if (bucketIdIdx >= 0) cursor.getString(bucketIdIdx) else null
                    val bName = if (bucketNameIdx >= 0) cursor.getString(bucketNameIdx) else null
                    val relPath = if (relIdx >= 0) cursor.getString(relIdx) else null

                    found.add(
                        LocalMediaItem(
                            id = "ms:${if (isVideoCollection) "v" else "i"}:$id",
                            uriString = contentUri,
                            displayName = name,
                            relativePath = relPath,
                            bucketId = bId,
                            bucketName = bName,
                            mimeType = mime,
                            fileSize = size,
                            width = width,
                            height = height,
                            durationMs = durationMs,
                            captureDateMs = captureMs,
                            photoType = pType,
                            isMediaStore = true
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "queryCollection failed on $collection: ${e.message}")
        }
        return found
    }

    private fun queryDeviceAlbums(context: Context): List<LocalAlbumSummary> {
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )
        val projection = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            "bucket_id",
            "bucket_display_name"
        )
        val selection = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add("${MediaStore.MediaColumns.IS_PENDING} = 0")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add("${MediaStore.MediaColumns.IS_TRASHED} = 0")
            }
        }.joinToString(" AND ").ifBlank { null }

        for (collection in collections) {
            try {
                context.contentResolver.query(collection, projection, selection, null, null)?.use { c ->
                    val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val idIdx = c.getColumnIndex("bucket_id")
                    val labelIdx = c.getColumnIndex("bucket_display_name")
                    if (idIdx < 0 || labelIdx < 0) return@use
                    while (c.moveToNext()) {
                        val name = if (nameIdx >= 0) c.getString(nameIdx) else null
                        if (name != null && (name.startsWith(".pending", true) || name.startsWith(".trashed", true))) {
                            continue
                        }
                        val bId = c.getString(idIdx)?.takeIf { it.isNotBlank() } ?: continue
                        val bName = c.getString(labelIdx)?.takeIf { it.isNotBlank() } ?: bId
                        val prev = counts[bId]
                        counts[bId] = (prev?.first ?: bName) to ((prev?.second ?: 0) + 1)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "queryDeviceAlbums failed on $collection: ${e.message}")
            }
        }

        return counts.entries
            .map { (id, pair) -> LocalAlbumSummary(bucketId = id, bucketName = pair.first, count = pair.second) }
            .sortedByDescending { it.count }
    }

    // ── Thumbnail & Full Preview Pipeline ────────────────────────────────

    suspend fun loadGridThumbnail(context: Context, item: LocalMediaItem): Bitmap? {
        val cacheKey = "${item.uriString}|${item.fileSize}|${item.captureDateMs}"
        memoryThumbCache.get(cacheKey)?.let { return it }

        return withContext(Dispatchers.IO) {
            thumbSemaphore.withPermit {
                memoryThumbCache.get(cacheKey)?.let { return@withPermit it }
                val uri = Uri.parse(item.uriString)
                val decoded = when (item.photoType) {
                    PhotoType.RAW -> loadOrBuildArwThumb(context, uri, item, cacheKey)
                    PhotoType.VIDEO -> loadVideoFrame(context, uri, targetEdge = 420)
                    PhotoType.JPEG, PhotoType.OTHER -> loadJpegThumb(context, uri, item.isMediaStore)
                }
                if (decoded != null) {
                    memoryThumbCache.put(cacheKey, decoded)
                }
                decoded
            }
        }
    }

    suspend fun loadFullPreviewAndExif(context: Context, item: LocalMediaItem): PreviewState {
        return withContext(Dispatchers.IO) {
            val uri = Uri.parse(item.uriString)
            if (item.isVideo) {
                val poster = loadVideoFrame(context, uri, targetEdge = 1280)
                return@withContext PreviewState(isLoading = false, bitmap = poster, exif = null)
            }

            val exif = ExifHelper.readExif(context, uri)
            val rawOrient = exif?.orientation ?: ExifHelper.readOrientation(context, uri)
            val bmp = if (item.photoType == PhotoType.RAW) {
                decodeArwEmbeddedSafe(context, uri, item.fileSize, rawOrient, maxEdgePx = 2560)
            } else {
                ExifHelper.decodePreviewBitmap(
                    context = context,
                    uri = uri,
                    photoType = item.photoType,
                    orientation = rawOrient,
                    maxEdgePx = 2560
                )
            }
            PreviewState(
                isLoading = false,
                bitmap = bmp,
                exif = exif,
                error = if (bmp == null) "Unable to decode preview" else null
            )
        }
    }

    private fun loadJpegThumb(context: Context, uri: Uri, isMediaStore: Boolean): Bitmap? {
        if (isMediaStore && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return context.contentResolver.loadThumbnail(uri, Size(384, 384), null)
            } catch (_: Exception) {
                // Fall back to direct Exif-aware sampled decode
            }
        }
        val orient = ExifHelper.readOrientation(context, uri)
        return ExifHelper.decodePreviewBitmap(context, uri, PhotoType.JPEG, orient, maxEdgePx = 420)
    }

    private fun loadOrBuildArwThumb(
        context: Context,
        uri: Uri,
        item: LocalMediaItem,
        cacheKey: String
    ): Bitmap? {
        val dir = File(context.cacheDir, ARW_THUMB_DIR).apply { mkdirs() }
        val diskFile = File(dir, "${hashKey(cacheKey)}.jpg")
        if (diskFile.exists() && diskFile.length() > 0L) {
            BitmapFactory.decodeFile(diskFile.absolutePath)?.let { return it }
        }

        val orient = ExifHelper.readOrientation(context, uri)
        val bmp = decodeArwEmbeddedSafe(context, uri, item.fileSize, orient, maxEdgePx = 420) ?: return null
        writeCompressedThumb(diskFile, bmp)
        return bmp
    }

    private fun decodeArwEmbeddedSafe(
        context: Context,
        uri: Uri,
        knownSize: Long,
        arwOrientation: Int,
        maxEdgePx: Int
    ): Bitmap? {
        val embedded = ExifHelper.extractSonyRawPreview(context, uri, knownSize)
            ?: return ExifHelper.decodePreviewBitmap(context, uri, PhotoType.JPEG, arwOrientation, maxEdgePx)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(embedded, 0, embedded.size, bounds)
        val embOrient = ExifHelper.readOrientationFromBytes(embedded)
        val resolvedOrient = ExifHelper.resolveThumbnailOrientation(
            thumbExifOrientation = embOrient,
            knownFullOrientation = arwOrientation,
            imageWidth = 0,
            imageHeight = 0,
            thumbWidth = bounds.outWidth,
            thumbHeight = bounds.outHeight
        )
        return ExifHelper.decodeSampledBytes(embedded, resolvedOrient, maxEdgePx)
    }

    private fun loadVideoFrame(context: Context, uri: Uri, targetEdge: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return context.contentResolver.loadThumbnail(uri, Size(targetEdge, targetEdge), null)
            } catch (_: Exception) {
                // Fall back to MediaMetadataRetriever for SAF or high-bitrate codecs
            }
        }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    -1L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    targetEdge,
                    targetEdge
                )
            } else {
                @Suppress("DEPRECATION")
                retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun writeCompressedThumb(target: File, bitmap: Bitmap) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) tmp.delete()
        } catch (_: Exception) {
            tmp.delete()
        }
    }

    // ── Safe Deletion (MediaStore + SAF + API 29/30+ Approval) ───────────

    suspend fun deleteItems(context: Context, items: List<LocalMediaItem>): DeleteOutcome =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val deleted = mutableListOf<LocalMediaItem>()
            val pendingMediaStore = mutableListOf<LocalMediaItem>()
            var firstQRecoverableIntent: IntentSender? = null
            var failed = 0

            for (item in items) {
                val uri = Uri.parse(item.uriString)
                if (!item.isMediaStore) {
                    val ok = runCatching {
                        DocumentFile.fromSingleUri(context, uri)?.delete() == true
                    }.getOrDefault(false)
                    if (ok) {
                        memoryThumbCache.remove("${item.uriString}|${item.fileSize}|${item.captureDateMs}")
                        deleted += item
                    } else {
                        failed++
                    }
                    continue
                }

                try {
                    val rows = resolver.delete(uri, null, null)
                    if (rows > 0) {
                        memoryThumbCache.remove("${item.uriString}|${item.fileSize}|${item.captureDateMs}")
                        deleted += item
                    } else {
                        pendingMediaStore += item
                    }
                } catch (e: SecurityException) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        pendingMediaStore += item
                    } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                        pendingMediaStore += item
                        if (firstQRecoverableIntent == null) {
                            firstQRecoverableIntent = e.userAction.actionIntent.intentSender
                        }
                    } else {
                        failed++
                    }
                } catch (_: Exception) {
                    failed++
                }
            }

            if (pendingMediaStore.isNotEmpty()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val uris = pendingMediaStore.map { Uri.parse(it.uriString) }
                    val intentSender = MediaStore.createDeleteRequest(resolver, uris).intentSender
                    return@withContext DeleteOutcome.NeedsSystemApproval(
                        intentSender = intentSender,
                        alreadyDeleted = deleted,
                        pendingItems = pendingMediaStore
                    )
                } else if (firstQRecoverableIntent != null) {
                    return@withContext DeleteOutcome.NeedsSystemApproval(
                        intentSender = firstQRecoverableIntent,
                        alreadyDeleted = deleted,
                        pendingItems = listOf(pendingMediaStore.first())
                    )
                } else {
                    failed += pendingMediaStore.size
                }
            }

            DeleteOutcome.Completed(deletedItems = deleted, failedCount = failed)
        }

    fun clearThumbnailCaches(context: Context) {
        memoryThumbCache.evictAll()
        File(context.cacheDir, ARW_THUMB_DIR).listFiles()?.forEach { it.delete() }
    }

    fun arwCacheSizeBytes(context: Context): Long {
        val dir = File(context.cacheDir, ARW_THUMB_DIR)
        return dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    private fun hashKey(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
