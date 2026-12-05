package com.morningsea.sonytransfer.storage

import android.content.Context
import com.morningsea.sonytransfer.ptp.ContentItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Physical file identity discovered by scanning the active download destination.
 */
data class LocalFileEntry(
    val filenameLower: String,
    val fileSize: Long,
    val uriString: String? = null
)

/**
 * Record stored locally whenever a photo or video completes transferring.
 */
data class DownloadRecord(
    val fingerprint: String,
    val legacyFingerprint: String,
    val filename: String,
    val fileSize: Long,
    val savedUri: String,
    val downloadedAt: Long
)

/**
 * Result of dual-layer deduplication matching against both local storage scan and history.
 */
data class DeduplicationResult(
    /** Set of [ContentItem.fingerprint] values confirmed downloaded and still present */
    val downloadedFingerprints: Set<String>,
    /** Optional map of [ContentItem.fingerprint] -> local content/file URI (for local playback) */
    val localUriByFingerprint: Map<String, String>
)

/**
 * Dual-layer download deduplication store.
 *
 * Layer 1: Persistent download history (`download_history.json`) keyed by stable fingerprints
 *          (`filename|size|captureDateSec`) rather than volatile PTP handles.
 * Layer 2: Live scan of the active download folder (MediaStore or SAF):
 *          - Automatically marks files downloaded by previous versions of the app.
 *          - Automatically unmarks items if the user deleted them from their phone gallery,
 *            allowing clean re-download without manual cache clearing.
 */
class DownloadHistoryStore(private val storageFile: File) {

    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, "download_history.json")
    )

    private val lock = Any()
    private val recordsByFingerprint = LinkedHashMap<String, DownloadRecord>()

    init {
        loadFromDisk()
    }

    fun recordDownload(item: ContentItem, savedUri: String) {
        synchronized(lock) {
            val rec = DownloadRecord(
                fingerprint = item.fingerprint,
                legacyFingerprint = item.legacyFingerprint,
                filename = item.safeFilename,
                fileSize = item.fileSize,
                savedUri = savedUri,
                downloadedAt = System.currentTimeMillis()
            )
            recordsByFingerprint[item.fingerprint] = rec
            saveToDisk()
        }
    }

    fun removeByFiles(
        deleted: List<Pair<String, Long>>,
        deletedUris: Set<String> = emptySet()
    ) {
        if (deleted.isEmpty() && deletedUris.isEmpty()) return
        val targets = deleted.map { (name, size) -> name.lowercase() to size }
        synchronized(lock) {
            var changed = false
            val iter = recordsByFingerprint.entries.iterator()
            while (iter.hasNext()) {
                val rec = iter.next().value
                val uriMatched = rec.savedUri.isNotBlank() && rec.savedUri in deletedUris
                val fileMatched = targets.any { (nameLower, fileSize) ->
                    rec.filename.lowercase() == nameLower &&
                        (fileSize <= 0L || rec.fileSize <= 0L || rec.fileSize == fileSize)
                }
                if (uriMatched || fileMatched) {
                    iter.remove()
                    changed = true
                }
            }
            if (changed) saveToDisk()
        }
    }

    /**
     * Resolves which camera [items] are already downloaded on the phone.
     *
     * @param items Current camera gallery items.
     * @param scannedLocalFiles Live file entries found in the active download destination.
     * @param scanSucceeded Whether destination scanning had permission/access. If false (e.g.
     *        read permission denied), gracefully falls back to Layer-1 history alone.
     */
    fun matchDownloaded(
        items: List<ContentItem>,
        scannedLocalFiles: List<LocalFileEntry>,
        scanSucceeded: Boolean
    ): DeduplicationResult {
        val localByNameAndSize = HashMap<String, LocalFileEntry>(scannedLocalFiles.size)
        val localByNameOnly = HashMap<String, LocalFileEntry>(scannedLocalFiles.size)
        for (entry in scannedLocalFiles) {
            localByNameAndSize["${entry.filenameLower}|${entry.fileSize}"] = entry
            localByNameOnly[entry.filenameLower] = entry
        }

        val downloaded = HashSet<String>()
        val uriMap = HashMap<String, String>()

        synchronized(lock) {
            for (item in items) {
                val safeNameLower = item.safeFilename.lowercase()
                val rawNameLower = item.filename.lowercase()

                // 1. Direct match in target destination folder (exact filename + size, or close match)
                val localMatch = localByNameAndSize["$safeNameLower|${item.fileSize}"]
                    ?: localByNameAndSize["$rawNameLower|${item.fileSize}"]
                    ?: localByNameOnly[safeNameLower]?.takeIf { item.fileSize <= 0L || it.fileSize == item.fileSize }

                if (localMatch != null) {
                    downloaded.add(item.fingerprint)
                    val uri = localMatch.uriString ?: recordsByFingerprint[item.fingerprint]?.savedUri
                    if (!uri.isNullOrBlank()) uriMap[item.fingerprint] = uri
                    continue
                }

                // 2. Fallback to Layer-1 history ONLY when destination scan wasn't possible
                //    (When scan succeeded and file is gone, the user deleted it -> allow re-download!)
                val hist = recordsByFingerprint[item.fingerprint]
                    ?: recordsByFingerprint.values.firstOrNull { it.legacyFingerprint == item.legacyFingerprint }
                if (hist != null && !scanSucceeded) {
                    downloaded.add(item.fingerprint)
                    if (hist.savedUri.isNotBlank()) uriMap[item.fingerprint] = hist.savedUri
                }
            }
        }

        return DeduplicationResult(downloaded, uriMap)
    }

    private fun loadFromDisk() {
        if (!storageFile.exists()) return
        try {
            val arr = JSONArray(storageFile.readText(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val fp = obj.optString("fingerprint", "")
                if (fp.isBlank()) continue
                recordsByFingerprint[fp] = DownloadRecord(
                    fingerprint = fp,
                    legacyFingerprint = obj.optString("legacyFingerprint", ""),
                    filename = obj.optString("filename", ""),
                    fileSize = obj.optLong("fileSize", 0L),
                    savedUri = obj.optString("savedUri", ""),
                    downloadedAt = obj.optLong("downloadedAt", 0L)
                )
            }
        } catch (_: Exception) {}
    }

    private fun saveToDisk() {
        try {
            storageFile.parentFile?.mkdirs()
            val arr = JSONArray()
            for (rec in recordsByFingerprint.values) {
                arr.put(
                    JSONObject().apply {
                        put("fingerprint", rec.fingerprint)
                        put("legacyFingerprint", rec.legacyFingerprint)
                        put("filename", rec.filename)
                        put("fileSize", rec.fileSize)
                        put("savedUri", rec.savedUri)
                        put("downloadedAt", rec.downloadedAt)
                    }
                )
            }
            storageFile.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }
}
