package com.morningsea.sonytransfer.storage

import android.content.Context
import com.morningsea.sonytransfer.wifi.SonyQrParser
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
    /** Raw MAC address parsed from camera QR `M:` field (optional) */
    val macAddress: String? = null,
    /** Real AP BSSID observed from live Wi-Fi scan or active connection (enables silent reconnect) */
    val learnedBssid: String? = null,
    /** True once WifiNetworkSpecifier has succeeded at least once (user approved in OS dialog) */
    val specifierApproved: Boolean = false,
    val lastConnectedAt: Long = 0L
) {
    val displayTitle: String
        get() = modelName.ifBlank { ssid }

    /** Best known BSSID to pass to WifiNetworkSpecifier for Android 11+ silent auto-approval */
    val preferredBssid: String?
        get() = learnedBssid?.takeIf { isValidBssid(it) }
            ?: macAddress?.takeIf { isValidBssid(it) }

    companion object {
        private val MAC_REGEX = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")

        fun isValidBssid(bssid: String?): Boolean {
            if (bssid.isNullOrBlank()) return false
            val trimmed = bssid.trim()
            if (trimmed.equals("02:00:00:00:00:00", ignoreCase = true) ||
                trimmed.equals("00:00:00:00:00:00", ignoreCase = true)
            ) {
                return false
            }
            return MAC_REGEX.matches(trimmed)
        }
    }
}

/**
 * Persists saved Sony camera Wi-Fi credentials in app-private storage (`saved_cameras.json`)
 * so users only ever need to scan the camera QR code once.
 *
 * Includes automatic migration for legacy v2.0.0 entries where Sony's compact 4-character `S:`
 * QR suffix (e.g. `10E1` + `ZV-E10`) was saved without the `DIRECT-` prefix.
 */
class SavedCameraStore(private val storageFile: File) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, "saved_cameras.json"))

    private val _cameras = MutableStateFlow(readAndMigrateAll())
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
        val validMac = macAddress?.takeIf { SavedCamera.isValidBssid(it) } ?: existing?.macAddress

        val entry = SavedCamera(
            id = id,
            ssid = cleanSsid,
            password = password,
            modelName = resolvedModel,
            macAddress = validMac,
            learnedBssid = existing?.learnedBssid,
            specifierApproved = existing?.specifierApproved ?: false,
            lastConnectedAt = existing?.lastConnectedAt ?: System.currentTimeMillis()
        )

        val updated = (_cameras.value.filterNot { it.id == id } + entry)
            .sortedByDescending { it.lastConnectedAt }
        writeAll(updated)
        _cameras.value = updated
        return entry
    }

    fun markConnected(
        ssid: String,
        detectedModelName: String? = null,
        observedBssid: String? = null,
        viaNetworkSpecifier: Boolean = false
    ) {
        val id = ssid.trim().lowercase()
        val validBssid = observedBssid?.trim()?.lowercase()?.takeIf { SavedCamera.isValidBssid(it) }
        val updated = _cameras.value.map { cam ->
            if (cam.id == id) {
                cam.copy(
                    modelName = detectedModelName?.takeIf { it.isNotBlank() } ?: cam.modelName,
                    learnedBssid = validBssid ?: cam.learnedBssid,
                    specifierApproved = cam.specifierApproved || viaNetworkSpecifier,
                    lastConnectedAt = System.currentTimeMillis()
                )
            } else cam
        }.sortedByDescending { it.lastConnectedAt }
        writeAll(updated)
        _cameras.value = updated
    }

    fun updateLearnedBssid(ssid: String, observedBssid: String?) {
        val validBssid = observedBssid?.trim()?.lowercase()?.takeIf { SavedCamera.isValidBssid(it) } ?: return
        val id = ssid.trim().lowercase()
        val current = _cameras.value
        if (current.none { it.id == id && !it.learnedBssid.equals(validBssid, ignoreCase = true) }) return
        val updated = current.map { cam ->
            if (cam.id == id) cam.copy(learnedBssid = validBssid) else cam
        }
        writeAll(updated)
        _cameras.value = updated
    }

    fun delete(cameraId: String) {
        val updated = _cameras.value.filterNot { it.id == cameraId }
        writeAll(updated)
        _cameras.value = updated
    }

    private fun readAndMigrateAll(): List<SavedCamera> {
        if (!storageFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(storageFile.readText(Charsets.UTF_8))
            var migrated = false
            val dedup = LinkedHashMap<String, SavedCamera>()

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                var ssid = obj.optString("ssid", "").trim()
                if (ssid.isEmpty()) continue
                val model = obj.optString("modelName", "").trim()

                // Auto-migrate compact v2.0.0 W01 suffix (e.g. "10E1" + "ZV-E10" -> "DIRECT-10E1:ZV-E10")
                if (!ssid.startsWith("DIRECT-", ignoreCase = true) &&
                    ssid.length in 3..6 &&
                    !ssid.contains(':') &&
                    !ssid.contains(' ') &&
                    model.isNotEmpty()
                ) {
                    ssid = SonyQrParser.normalizeSonyDirectSsid(ssid, model)
                    migrated = true
                }

                val mac = obj.optString("macAddress", "").takeIf { SavedCamera.isValidBssid(it) }
                val learned = obj.optString("learnedBssid", "").takeIf { SavedCamera.isValidBssid(it) }
                val id = ssid.lowercase()
                val cam = SavedCamera(
                    id = id,
                    ssid = ssid,
                    password = obj.optString("password", ""),
                    modelName = model.ifBlank { ssid.substringAfter(':', ssid) },
                    macAddress = mac,
                    learnedBssid = learned,
                    specifierApproved = obj.optBoolean("specifierApproved", false),
                    lastConnectedAt = obj.optLong("lastConnectedAt", 0L)
                )
                dedup[id] = cam
            }

            val list = dedup.values.sortedByDescending { it.lastConnectedAt }
            if (migrated) writeAll(list)
            list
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
                        put("learnedBssid", cam.learnedBssid.orEmpty())
                        put("specifierApproved", cam.specifierApproved)
                        put("lastConnectedAt", cam.lastConnectedAt)
                    }
                )
            }
            storageFile.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }
}
