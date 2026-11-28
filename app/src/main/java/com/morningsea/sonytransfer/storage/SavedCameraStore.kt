package com.morningsea.sonytransfer.storage

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Saved Sony camera Wi-Fi profile created via QR scan or manual credential entry.
 */
data class SavedCamera(
    val id: String,
    val ssid: String,
    val password: String,
    val modelName: String,
    val macAddress: String? = null,
    val lastConnectedAt: Long = 0L
) {
    val displayTitle: String
        get() = modelName.ifBlank { ssid }
}

/**
 * Persists saved Sony camera Wi-Fi credentials in app-private storage (`saved_cameras.json`)
 * so users only ever need to scan the camera QR code once.
 */
class SavedCameraStore(private val storageFile: File) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, "saved_cameras.json"))

    private val _cameras = MutableStateFlow(readAll())
    val cameras: StateFlow<List<SavedCamera>> = _cameras.asStateFlow()

    fun saveOrUpdate(
        ssid: String,
        password: String,
        modelName: String? = null,
        macAddress: String? = null
    ): SavedCamera {
        val cleanSsid = ssid.trim()
        val id = cleanSsid.lowercase()
        val existing = _cameras.value.firstOrNull { it.id == id }
        val resolvedModel = modelName?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing?.modelName?.takeIf { it.isNotBlank() }
            ?: cleanSsid.substringAfter(':', cleanSsid)

        val entry = SavedCamera(
            id = id,
            ssid = cleanSsid,
            password = password,
            modelName = resolvedModel,
            macAddress = macAddress ?: existing?.macAddress,
            lastConnectedAt = existing?.lastConnectedAt ?: System.currentTimeMillis()
        )

        val updated = (_cameras.value.filterNot { it.id == id } + entry)
            .sortedByDescending { it.lastConnectedAt }
        writeAll(updated)
        _cameras.value = updated
        return entry
    }

    fun markConnected(ssid: String, detectedModelName: String? = null) {
        val id = ssid.trim().lowercase()
        val updated = _cameras.value.map { cam ->
            if (cam.id == id) {
                cam.copy(
                    modelName = detectedModelName?.takeIf { it.isNotBlank() } ?: cam.modelName,
                    lastConnectedAt = System.currentTimeMillis()
                )
            } else cam
        }.sortedByDescending { it.lastConnectedAt }
        writeAll(updated)
        _cameras.value = updated
    }

    fun delete(cameraId: String) {
        val updated = _cameras.value.filterNot { it.id == cameraId }
        writeAll(updated)
        _cameras.value = updated
    }

    private fun readAll(): List<SavedCamera> {
        if (!storageFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(storageFile.readText(Charsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val ssid = obj.optString("ssid", "").trim()
                    if (ssid.isEmpty()) continue
                    add(
                        SavedCamera(
                            id = obj.optString("id", ssid.lowercase()),
                            ssid = ssid,
                            password = obj.optString("password", ""),
                            modelName = obj.optString("modelName", ssid),
                            macAddress = obj.optString("macAddress", "").takeIf { it.isNotBlank() },
                            lastConnectedAt = obj.optLong("lastConnectedAt", 0L)
                        )
                    )
                }
            }.sortedByDescending { it.lastConnectedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeAll(list: List<SavedCamera>) {
        try {
            storageFile.parentFile?.mkdirs()
            val arr = JSONArray()
            for (cam in list) {
                arr.put(
                    JSONObject().apply {
                        put("id", cam.id)
                        put("ssid", cam.ssid)
                        put("password", cam.password)
                        put("modelName", cam.modelName)
                        put("macAddress", cam.macAddress.orEmpty())
                        put("lastConnectedAt", cam.lastConnectedAt)
                    }
                )
            }
            storageFile.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }
}
