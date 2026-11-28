package com.morningsea.sonytransfer.storage

import android.content.Context
import org.json.JSONArray
import java.io.File

/**
 * Persists fingerprints of unfinished transfer tasks so that if the camera powers off,
 * Wi-Fi drops completely, or the app is closed mid-batch, reconnecting immediately offers
 * one-tap resumption of the remaining items.
 */
class PendingQueueStore(private val storageFile: File) {

    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, "pending_transfer_queue.json")
    )

    fun savePendingFingerprints(fingerprints: List<String>) {
        if (fingerprints.isEmpty()) {
            clear()
            return
        }
        try {
            storageFile.parentFile?.mkdirs()
            val arr = JSONArray()
            fingerprints.distinct().forEach { arr.put(it) }
            storageFile.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun loadPendingFingerprints(): List<String> {
        if (!storageFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(storageFile.readText(Charsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val fp = arr.optString(i, "")
                    if (fp.isNotBlank()) add(fp)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clear() {
        try {
            if (storageFile.exists()) storageFile.delete()
        } catch (_: Exception) {}
    }
}
