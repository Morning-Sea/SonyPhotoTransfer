package com.morningsea.sonytransfer.ptp

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.util.Log
import com.fimagena.libptp.PtpConnection
import com.fimagena.libptp.PtpDataType
import com.fimagena.libptp.PtpExceptions
import com.fimagena.libptp.PtpOperation
import com.fimagena.libptp.PtpSession
import com.fimagena.libptp.ptpip.PtpIpConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "SonyCam"

/** PTP/IP standard port (ISO 15740) */
private const val PTP_PORT = 15740

/** Any 16-byte GUID works for Sony cameras when X_PTP_PairingNecessity=Unnecessary */
private val PTP_GUID = shortArrayOf(
    0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
    0xff.toShort(), 0xff.toShort(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
)

private const val FRIENDLY_NAME = "SonyTransfer"
private const val MTP_PROP_SONY_THUMBNAIL_DATA = 0xD8B1L
private const val MTP_PROP_OBJECT_SIZE = 0xDC04L
private const val PTP_MAX_UINT32 = 0xFFFFFFFFL

/**
 * Unwraps an MTP AUINT8 array payload (`uint32 LE length` + bytes), with fallback for raw JPEG bytes.
 */
fun unwrapMtpUint8Array(raw: ByteArray): ByteArray? {
    if (raw.size >= 4) {
        val count = (raw[0].toLong() and 0xFFL) or
            ((raw[1].toLong() and 0xFFL) shl 8) or
            ((raw[2].toLong() and 0xFFL) shl 16) or
            ((raw[3].toLong() and 0xFFL) shl 24)
        if (count in 1L..(raw.size - 4L)) {
            return raw.copyOfRange(4, (4 + count).toInt())
        }
    }
    if (raw.size >= 2 &&
        (raw[0].toInt() and 0xFF) == 0xFF &&
        (raw[1].toInt() and 0xFF) == 0xD8
    ) {
        return raw
    }
    return null
}

/**
 * Parses an MTP UINT64 little-endian property payload (8 bytes), e.g. `0xDC04 ObjectSize`.
 */
fun parseMtpUInt64(raw: ByteArray): Long? {
    if (raw.size < 8) return null
    var value = 0L
    for (i in 0 until 8) {
        value = value or ((raw[i].toLong() and 0xFFL) shl (i * 8))
    }
    return value.takeIf { it >= 0L }
}

// PTP / MTP Object Format Codes
private const val FMT_ASSOCIATION = 0x3001  // Folder
private const val FMT_JPEG = 0x3801         // JPEG / EXIF
private const val FMT_TIFF = 0x3802         // TIFF
private const val FMT_RAW_SONY = 0xB101     // Sony ARW RAW
private const val FMT_MP4 = 0x300D          // MP4 video
private const val FMT_AVCHD = 0x3004        // AVCHD video
private const val FMT_MTP_MP4 = 0xB981
private const val FMT_MTP_3GP = 0xB988
private const val FMT_MTP_3G2 = 0xB989
private const val FMT_MTP_AVCHD = 0xB98A

enum class PhotoType { JPEG, RAW, VIDEO, OTHER }

/**
 * Metadata for a single photo/video object reported by PTP GetObjectInfo.
 *
 * Uses [fingerprint] (filename + fileSize + captureDateSec) as a cross-session stable
 * identity because Sony cameras may reassign PTP ObjectHandles after reconnecting.
 */
data class ContentItem(
    val handle: Long,
    val filename: String,
    val fileSize: Long,
    val imageWidth: Int,
    val imageHeight: Int,
    val thumbFormat: Int,
    val formatCode: Int,
    val captureDate: Date?,
    val photoType: PhotoType
) {
    /** Stable identity across sessions and SD re-reads */
    val fingerprint: String
        get() {
            val sec = captureDate?.time?.div(1000L) ?: 0L
            return "${filename.lowercase()}|$fileSize|$sec"
        }

    /** Fallback identity matching files already saved without captureDate metadata */
    val legacyFingerprint: String
        get() = "${filename.lowercase()}|$fileSize"

    /** Ensure saved filename always carries an appropriate file extension */
    val safeFilename: String
        get() {
            val base = filename.ifBlank { "IMG_$handle" }
            return when (photoType) {
                PhotoType.JPEG -> if ('.' in base) base else "$base.JPG"
                PhotoType.RAW -> if (base.endsWith(".arw", ignoreCase = true)) base else "$base.ARW"
                PhotoType.VIDEO -> if ('.' in base) base else "$base.MP4"
                PhotoType.OTHER -> base
            }
        }
}

/** Classify by PTP format code first, falling back to filename extension */
fun classifyFormat(code: Int, filename: String): PhotoType {
    when (code) {
        FMT_JPEG, FMT_TIFF -> return PhotoType.JPEG
        FMT_RAW_SONY -> return PhotoType.RAW
        FMT_MP4, FMT_AVCHD, FMT_MTP_MP4, FMT_MTP_3GP, FMT_MTP_3G2, FMT_MTP_AVCHD ->
            return PhotoType.VIDEO
        FMT_ASSOCIATION -> return PhotoType.OTHER
    }
    val lower = filename.lowercase()
    return when {
        lower.endsWith(".mp4") || lower.endsWith(".mov") ||
            lower.endsWith(".mts") || lower.endsWith(".m2ts") ||
            lower.endsWith(".avi") || lower.endsWith(".mpg") ||
            lower.endsWith(".xavc") -> PhotoType.VIDEO
        lower.endsWith(".arw") -> PhotoType.RAW
        lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> PhotoType.JPEG
        (code and 0x0800) != 0 -> PhotoType.JPEG
        else -> PhotoType.OTHER
    }
}

/**
 * Clean, standalone PTP/IP client for Sony cameras (verified on ZV-E10 v2.02).
 *
 * Key design features:
 * - True streaming GetObject ([downloadPhotoToStream]) so 2GB+ videos never OOM.
 * - Priority scheduling so downloads and full-screen previews preempt background thumbnails.
 * - [forceAbort] immediately closes the TCP socket so stall watchdogs and instant cancels
 *   unblock without hanging.
 */
class SonyCameraClient {

    @Volatile private var ptpConnection: PtpConnection? = null
    @Volatile private var ptpSession: PtpSession? = null
    @Volatile private var supportsMtpObjectPropValue = false
    @Volatile private var supportsSonyRotatedThumb = false

    /** Serializes PTP/IP transactions cleanly on coroutines */
    private val transactionMutex = Mutex()

    /** Count of active high-priority operations (download or full-res preview) */
    private val highPriorityCount = AtomicInteger(0)

    val isConnected: Boolean
        get() = ptpConnection?.isConnected == true && ptpSession != null

    // ── Gateway Resolution ───────────────────────────────────────────────

    fun getGatewayIp(context: Context, network: Network? = null): String? {
        // Prefer modern LinkProperties API (reliable on Android 10+ with WifiNetworkSpecifier)
        if (network != null) {
            try {
                val cm = context.applicationContext
                    .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val routes = cm.getLinkProperties(network)?.routes.orEmpty()
                val gw = routes.firstNotNullOfOrNull { route ->
                    (route.gateway as? Inet4Address)
                        ?.hostAddress
                        ?.takeIf { it != "0.0.0.0" }
                }
                if (!gw.isNullOrBlank()) return gw
            } catch (e: Exception) {
                Log.w(TAG, "LinkProperties gateway lookup failed: ${e.message}")
            }
        }
        // Fallback: legacy WifiManager.dhcpInfo
        return try {
            @Suppress("DEPRECATION")
            val wm = context.applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val gw = wm.dhcpInfo?.gateway ?: 0
            if (gw == 0) null
            else "${gw and 0xFF}.${(gw shr 8) and 0xFF}.${(gw shr 16) and 0xFF}.${(gw shr 24) and 0xFF}"
        } catch (_: Exception) {
            null
        }
    }

    // ── Connect & Session Management ─────────────────────────────────────

    suspend fun connectToCamera(ip: String): Result<String> = withContext(Dispatchers.IO) {
        disconnect()
        try {
            Log.i(TAG, "Connecting to PTP/IP at $ip:$PTP_PORT")
            val address = PtpIpConnection.PtpIpAddress(InetAddress.getByName(ip), PTP_PORT)
            val hostId = PtpIpConnection.PtpIpHostId(PTP_GUID, FRIENDLY_NAME)
            val transport = PtpIpConnection()
            val connection = PtpConnection(transport)
            connection.connect(address, hostId)
            ptpConnection = connection

            Log.i(TAG, "PTP/IP connected, opening session…")
            val session = connection.openSession()
            ptpSession = session

            val deviceInfo = connection.deviceInfo
            val modelName = deviceInfo?.mModel?.mString?.takeIf { it.isNotBlank() } ?: "Sony Camera"
            supportsMtpObjectPropValue = deviceInfo?.mOperationsSupported?.elements?.any {
                it.mValue == PtpOperation.OPSCODE_MTP_GetObjectPropValue
            } == true
            supportsSonyRotatedThumb = supportsMtpObjectPropValue
            Log.i(TAG, "PTP session opened: $modelName (sonyRotatedThumb=$supportsSonyRotatedThumb)")
            Result.success(modelName)
        } catch (e: Exception) {
            Log.e(TAG, "PTP connect failed: ${e.javaClass.simpleName}: ${e.message}")
            forceAbort()
            Result.failure(e)
        }
    }

    // ── List All Media Objects ───────────────────────────────────────────

    suspend fun getPhotoList(): Result<List<ContentItem>> = withContext(Dispatchers.IO) {
        val session = ptpSession ?: return@withContext Result.failure(Exception("No PTP session"))
        highPriorityCount.incrementAndGet()
        try {
            transactionMutex.withLock {
                val storageIds = session.storageIDs
                Log.i(TAG, "Found ${storageIds.size} storage(s)")

                val allItems = mutableListOf<ContentItem>()
                for (storageId in storageIds) {
                    val handles = session.getObjectHandles(storageId)
                    Log.i(TAG, "Storage ${storageId.mValue}: ${handles.size} objects")

                    for (handle in handles) {
                        try {
                            val info = session.getObjectInfo(handle)
                            val fmtCode = info.mObjectFormatCode.mValue
                            val fname = info.mFilename.mString
                            if (fmtCode == FMT_ASSOCIATION) continue

                            val pType = classifyFormat(fmtCode, fname)
                            val resolvedSize = resolveObjectSize(session, handle, info.mObjectCompressedSize.mValue)
                            allItems.add(
                                ContentItem(
                                    handle = handle.mValue,
                                    filename = fname.ifEmpty { "IMG_${handle.mValue}" },
                                    fileSize = resolvedSize,
                                    imageWidth = info.mImagePixWidth.mValue.toInt(),
                                    imageHeight = info.mImagePixHeight.mValue.toInt(),
                                    thumbFormat = info.mThumbFormat.mValue,
                                    formatCode = fmtCode,
                                    captureDate = info.mCaptureDate.mDate,
                                    photoType = pType
                                )
                            )
                        } catch (e: Exception) {
                            Log.w(TAG, "Skip handle ${handle.mValue}: ${e.message}")
                        }
                    }
                }

                allItems.sortByDescending { it.captureDate?.time ?: 0L }
                Log.i(TAG, "Listed ${allItems.size} media items")
                Result.success(allItems)
            }
        } catch (e: Exception) {
            Log.e(TAG, "getPhotoList failed: ${e.message}")
            Result.failure(e)
        } finally {
            highPriorityCount.decrementAndGet()
        }
    }

    // ── Low-Priority Thumbnail Fetch ─────────────────────────────────────

    suspend fun getThumbnail(handle: Long): Result<ByteArray> = withContext(Dispatchers.IO) {
        // Yield whenever a download or full-res preview needs the single PTP channel
        while (highPriorityCount.get() > 0) {
            delay(120)
        }
        val session = ptpSession ?: return@withContext Result.failure(Exception("No PTP session"))
        transactionMutex.withLock {
            if (highPriorityCount.get() > 0) {
                return@withLock Result.failure(Exception("Preempted by high-priority task"))
            }
            if (supportsSonyRotatedThumb) {
                try {
                    val raw = session.getObjectPropValue(
                        PtpDataType.ObjectHandle(handle),
                        MTP_PROP_SONY_THUMBNAIL_DATA
                    )
                    val jpeg = raw?.let(::unwrapMtpUint8Array)
                    if (jpeg != null && jpeg.size >= 2 &&
                        (jpeg[0].toInt() and 0xFF) == 0xFF &&
                        (jpeg[1].toInt() and 0xFF) == 0xD8
                    ) {
                        Log.i(TAG, "Got Sony 0xD8B1 thumbnail for $handle: ${jpeg.size} bytes")
                        return@withLock Result.success(jpeg)
                    }
                } catch (e: PtpExceptions.OperationFailed) {
                    if (e.mResponseCode == PtpOperation.RSPCODE_OperationNotSupported) {
                        supportsMtpObjectPropValue = false
                        supportsSonyRotatedThumb = false
                    } else if (e.mResponseCode == PtpOperation.RSPCODE_MTP_InvalidObjectPropCode ||
                        e.mResponseCode == PtpOperation.RSPCODE_MTP_ObjectPropNotSupported
                    ) {
                        supportsSonyRotatedThumb = false
                    }
                    Log.d(TAG, "0xD8B1 thumbnail failed for $handle (${e.message}), falling back to GetThumb")
                } catch (e: Exception) {
                    Log.d(TAG, "0xD8B1 thumbnail error for $handle: ${e.message}")
                }
            }
            try {
                val thumb = session.getThumb(PtpDataType.ObjectHandle(handle))
                if (thumb == null || thumb.isEmpty()) {
                    Result.failure(Exception("Empty thumbnail"))
                } else {
                    Result.success(thumb)
                }
            } catch (e: Exception) {
                Log.d(TAG, "getThumb failed for $handle: ${e.message}")
                Result.failure(e)
            }
        }
    }

    // ── High-Priority Streaming Transfer (Downloads & Full Previews) ─────

    /**
     * Streams any object directly to [outputStream] via modified libptp `getObjectToStream()`,
     * keeping memory constant even for 2GB+ 4K videos.
     */
    suspend fun downloadPhotoToStream(
        handle: Long,
        totalSize: Long,
        outputStream: OutputStream,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val session = ptpSession ?: return@withContext Result.failure(Exception("No PTP session"))
        highPriorityCount.incrementAndGet()
        try {
            transactionMutex.withLock {
                Log.i(TAG, "Streaming GetObject handle=$handle (${totalSize / 1024 / 1024}MB)")
                session.getObjectToStream(
                    PtpDataType.ObjectHandle(handle),
                    outputStream,
                    object : PtpSession.DataLoadListener {
                        override fun onDataLoaded(loaded: Long, expected: Long) {
                            val safeExpected = if (expected > 0L) expected else totalSize
                            val safeLoaded = loaded.coerceIn(0L, safeExpected.coerceAtLeast(loaded))
                            onProgress(safeLoaded, safeExpected)
                        }
                    }
                )
                outputStream.flush()
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Stream download failed for $handle: ${e.message}")
            Result.failure(e)
        } finally {
            highPriorityCount.decrementAndGet()
        }
    }

    /**
     * Streams a photo into a local preview cache file with high priority.
     * Writes atomically via a `.tmp` file so interrupted previews never corrupt the cache.
     */
    suspend fun downloadPreviewToFile(
        handle: Long,
        totalSize: Long,
        targetFile: File,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        try {
            targetFile.parentFile?.mkdirs()
            val result = FileOutputStream(tempFile).use { fos ->
                downloadPhotoToStream(handle, totalSize, fos, onProgress)
            }
            if (result.isSuccess) {
                if (targetFile.exists()) targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                Result.success(targetFile)
            } else {
                tempFile.delete()
                Result.failure(result.exceptionOrNull() ?: Exception("Preview download failed"))
            }
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        }
    }

    suspend fun getObjectSize(handle: Long): Long = withContext(Dispatchers.IO) {
        val session = ptpSession ?: return@withContext 0L
        try {
            transactionMutex.withLock {
                val objHandle = PtpDataType.ObjectHandle(handle)
                val reported = session.getObjectInfo(objHandle).mObjectCompressedSize.mValue
                resolveObjectSize(session, objHandle, reported)
            }
        } catch (_: Exception) {
            0L
        }
    }

    private fun resolveObjectSize(
        session: PtpSession,
        handle: PtpDataType.ObjectHandle,
        reportedSize: Long
    ): Long {
        if (reportedSize != PTP_MAX_UINT32 || !supportsMtpObjectPropValue) return reportedSize
        return try {
            val raw = session.getObjectPropValue(handle, MTP_PROP_OBJECT_SIZE)
            raw?.let(::parseMtpUInt64)?.takeIf { it > 0L } ?: reportedSize
        } catch (e: PtpExceptions.OperationFailed) {
            if (e.mResponseCode == PtpOperation.RSPCODE_OperationNotSupported) {
                supportsMtpObjectPropValue = false
            }
            Log.d(TAG, "0xDC04 ObjectSize failed for ${handle.mValue} (${e.message}), keeping $reportedSize")
            reportedSize
        } catch (e: Exception) {
            Log.d(TAG, "0xDC04 ObjectSize error for ${handle.mValue}: ${e.message}")
            reportedSize
        }
    }

    // ── Disconnect & Emergency Abort ─────────────────────────────────────

    /**
     * Tears down the PTP/IP connection without blocking on CloseSession's synchronized
     * transaction lock (prevents ANRs if a thumbnail/download transaction is still running).
     * Always invoke from a background IO thread.
     */
    fun disconnect() {
        forceAbort()
    }

    /**
     * Immediately tears down the TCP sockets without waiting for CloseSession.
     * Used by disconnect, stall watchdog, and "Stop Immediately" cancellation.
     */
    fun forceAbort() {
        val conn = ptpConnection
        ptpSession = null
        ptpConnection = null
        supportsMtpObjectPropValue = false
        supportsSonyRotatedThumb = false
        try { conn?.close() } catch (_: Exception) {}
        Log.i(TAG, "PTP connection closed")
    }
}
