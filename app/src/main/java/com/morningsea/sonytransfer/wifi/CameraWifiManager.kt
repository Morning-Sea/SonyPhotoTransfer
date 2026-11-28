package com.morningsea.sonytransfer.wifi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.morningsea.sonytransfer.storage.SavedCamera
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val TAG = "CameraWifi"

/**
 * Active camera Wi-Fi lease.
 *
 * When [isAppManaged] is true (connected via Android 10+ `WifiNetworkSpecifier`),
 * releasing this handle via [CameraWifiManager.releaseWifi] immediately drops the
 * camera Wi-Fi link and restores the phone's normal internet connection.
 */
data class WifiLease(
    val network: Network?,
    val ssid: String?,
    val isAppManaged: Boolean
)

/** Snapshot of nearby saved-camera hotspot availability */
data class NearbyWifiStatus(
    val connectedCameraSsid: String? = null,
    val detectedCameraSsids: Set<String> = emptySet(),
    val isCurrentWifiSonyCamera: Boolean = false
)

/**
 * Manages in-app Wi-Fi connection, process-level network binding, nearby camera hotspot
 * detection, and clean Wi-Fi release so the phone is never stuck on an offline camera hotspot.
 */
class CameraWifiManager(private val appContext: Context) {

    private val connectivityManager: ConnectivityManager
        get() = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val wifiManager: WifiManager
        get() = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private var activeCallback: ConnectivityManager.NetworkCallback? = null
    private var legacyNetworkId: Int = -1
    @Volatile var currentLease: WifiLease? = null
        private set

    // ── Current SSID & Nearby Detection ──────────────────────────────────

    fun getCurrentWifiSsid(): String? {
        return try {
            // Try modern NetworkCapabilities transportInfo on API 31+
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cm = connectivityManager
                val activeWifi = cm.allNetworks.firstOrNull { net ->
                    cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                }
                val wifiInfo = activeWifi?.let {
                    cm.getNetworkCapabilities(it)?.transportInfo as? WifiInfo
                }
                val cleaned = cleanSsid(wifiInfo?.ssid)
                if (cleaned != null) return cleaned
            }
            @Suppress("DEPRECATION")
            cleanSsid(wifiManager.connectionInfo?.ssid)
        } catch (e: Exception) {
            Log.d(TAG, "getCurrentWifiSsid failed: ${e.message}")
            null
        }
    }

    /**
     * Checks both currently connected Wi-Fi and cached/fresh Wi-Fi scan results for any
     * saved camera SSID. Respects Android permission checks safely.
     */
    fun scanNearbySavedCameras(
        savedCameras: List<SavedCamera>,
        triggerActiveScan: Boolean = false
    ): NearbyWifiStatus {
        val currentSsid = getCurrentWifiSsid()
        val savedSsidSet = savedCameras.map { it.ssid }.toSet()
        val connectedMatch = currentSsid?.takeIf { it in savedSsidSet }
        val isSonyDirect = currentSsid?.startsWith("DIRECT-", ignoreCase = true) == true

        val detected = mutableSetOf<String>()
        if (connectedMatch != null) detected.add(connectedMatch)

        val hasLocationPerm = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (hasLocationPerm) {
            try {
                if (triggerActiveScan) {
                    @Suppress("DEPRECATION")
                    wifiManager.startScan()
                }
                @Suppress("DEPRECATION")
                val results = wifiManager.scanResults.orEmpty()
                for (result in results) {
                    @Suppress("DEPRECATION")
                    val ssid = cleanSsid(result.SSID) ?: continue
                    if (ssid in savedSsidSet) {
                        detected.add(ssid)
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Wi-Fi scan unavailable: ${e.message}")
            }
        }

        return NearbyWifiStatus(
            connectedCameraSsid = connectedMatch,
            detectedCameraSsids = detected,
            isCurrentWifiSonyCamera = isSonyDirect || connectedMatch != null
        )
    }

    // ── Connect Directly to Saved Camera Wi-Fi ───────────────────────────

    /**
     * Connects to [camera] directly from inside the app.
     *
     * - If the phone is already connected to `camera.ssid`, binds the existing network directly.
     * - On Android 10+ (API 29+), uses `WifiNetworkSpecifier` so the link is strictly scoped to
     *   this app session and is torn down cleanly on [releaseWifi].
     */
    suspend fun connectToSavedCamera(
        camera: SavedCamera,
        timeoutMs: Long = 28_000L,
        onNetworkLost: () -> Unit = {}
    ): Result<WifiLease> {
        // Already on this camera's Wi-Fi? Bind immediately without prompting!
        val currentSsid = getCurrentWifiSsid()
        if (currentSsid != null && currentSsid == camera.ssid) {
            Log.i(TAG, "Already connected to ${camera.ssid}, binding existing Wi-Fi")
            val existing = tryBindExistingWifi()
            val lease = WifiLease(existing, camera.ssid, isAppManaged = false)
            currentLease = lease
            return Result.success(lease)
        }

        // Clean up any stale app-managed request first
        releaseWifi()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            connectWithNetworkSpecifier(camera, timeoutMs, onNetworkLost)
        } else {
            connectLegacyWifi(camera, timeoutMs)
        }
    }

    private suspend fun connectWithNetworkSpecifier(
        camera: SavedCamera,
        timeoutMs: Long,
        onNetworkLost: () -> Unit
    ): Result<WifiLease> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result.failure(IllegalStateException("Requires API 29+"))
        }

        val cm = connectivityManager
        val specifierBuilder = WifiNetworkSpecifier.Builder().setSsid(camera.ssid)
        if (camera.password.isNotEmpty()) {
            specifierBuilder.setWpa2Passphrase(camera.password)
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifierBuilder.build())
            .build()

        val result = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Result<WifiLease>> { cont ->
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val bound = cm.bindProcessToNetwork(network)
                        Log.i(TAG, "WifiNetworkSpecifier onAvailable (${camera.ssid}) bound=$bound")
                        val lease = WifiLease(network, camera.ssid, isAppManaged = true)
                        currentLease = lease
                        if (cont.isActive) cont.resume(Result.success(lease))
                    }

                    override fun onUnavailable() {
                        Log.w(TAG, "WifiNetworkSpecifier onUnavailable (${camera.ssid})")
                        if (activeCallback === this) activeCallback = null
                        if (cont.isActive) {
                            cont.resume(Result.failure(Exception("Camera Wi-Fi unavailable or cancelled")))
                        }
                    }

                    override fun onLost(network: Network) {
                        Log.w(TAG, "WifiNetworkSpecifier onLost (${camera.ssid})")
                        cm.bindProcessToNetwork(null)
                        currentLease = null
                        onNetworkLost()
                    }
                }

                activeCallback = callback
                try {
                    cm.requestNetwork(request, callback)
                } catch (e: Exception) {
                    activeCallback = null
                    if (cont.isActive) cont.resume(Result.failure(e))
                }

                cont.invokeOnCancellation {
                    if (currentLease == null) {
                        try { cm.unregisterNetworkCallback(callback) } catch (_: Exception) {}
                        if (activeCallback === callback) activeCallback = null
                    }
                }
            }
        }

        if (result == null) {
            releaseWifi()
            return Result.failure(Exception("Timed out connecting to ${camera.ssid}"))
        }
        if (result.isFailure) {
            releaseWifi()
        }
        return result
    }

    @Suppress("DEPRECATION")
    private suspend fun connectLegacyWifi(camera: SavedCamera, timeoutMs: Long): Result<WifiLease> {
        return try {
            val wm = wifiManager
            val config = WifiConfiguration().apply {
                SSID = "\"${camera.ssid}\""
                if (camera.password.isNotEmpty()) {
                    preSharedKey = "\"${camera.password}\""
                } else {
                    allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                }
            }
            val netId = wm.addNetwork(config)
            if (netId == -1) {
                return Result.failure(Exception("Failed to add legacy Wi-Fi config"))
            }
            legacyNetworkId = netId
            wm.disconnect()
            wm.enableNetwork(netId, true)
            wm.reconnect()

            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                if (getCurrentWifiSsid() == camera.ssid) {
                    val net = tryBindExistingWifi()
                    val lease = WifiLease(net, camera.ssid, isAppManaged = true)
                    currentLease = lease
                    return Result.success(lease)
                }
                delay(500)
            }
            releaseWifi()
            Result.failure(Exception("Timed out connecting to ${camera.ssid}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ── Bind Currently Connected Wi-Fi (Manual Fallback) ─────────────────

    /**
     * 3-tier Wi-Fi binding fallback when the user connected to the camera hotspot manually
     * in Android system settings.
     */
    suspend fun bindCurrentWifi(onNetworkLost: () -> Unit = {}): WifiLease {
        // Tier 1: bind existing active Wi-Fi network
        tryBindExistingWifi()?.let { net ->
            val lease = WifiLease(net, getCurrentWifiSsid(), isAppManaged = false)
            currentLease = lease
            return lease
        }

        // Tier 2: wait briefly for Wi-Fi network callback
        val cm = connectivityManager
        val netFromCallback = withTimeoutOrNull(4_000L) {
            suspendCancellableCoroutine<Network?> { cont ->
                val request = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build()
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        cm.bindProcessToNetwork(network)
                        activeCallback = this
                        if (cont.isActive) cont.resume(network)
                    }

                    override fun onLost(network: Network) {
                        cm.bindProcessToNetwork(null)
                        currentLease = null
                        onNetworkLost()
                    }
                }
                try {
                    cm.registerNetworkCallback(request, callback)
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
                cont.invokeOnCancellation {
                    try { cm.unregisterNetworkCallback(callback) } catch (_: Exception) {}
                }
            }
        }

        // Tier 3: proceed raw (works if mobile data is off)
        val lease = WifiLease(netFromCallback, getCurrentWifiSsid(), isAppManaged = false)
        currentLease = lease
        return lease
    }

    private fun tryBindExistingWifi(): Network? {
        val cm = connectivityManager
        return try {
            for (network in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(network) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    val bound = cm.bindProcessToNetwork(network)
                    Log.i(TAG, "bindProcessToNetwork(existing Wi-Fi) = $bound")
                    if (bound) return network
                }
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "tryBindExistingWifi failed: ${e.message}")
            null
        }
    }

    // ── Release Camera Wi-Fi Cleanly ─────────────────────────────────────

    /**
     * Unbinds the process network and releases any `WifiNetworkSpecifier` request so Android
     * immediately tears down the offline camera Wi-Fi and restores internet access.
     *
     * @return true if an app-managed camera Wi-Fi connection was released.
     */
    fun releaseWifi(): Boolean {
        val wasAppManaged = currentLease?.isAppManaged == true
        val cm = connectivityManager
        try {
            cm.bindProcessToNetwork(null)
        } catch (_: Exception) {}

        activeCallback?.let { cb ->
            try { cm.unregisterNetworkCallback(cb) } catch (_: Exception) {}
        }
        activeCallback = null

        if (legacyNetworkId != -1) {
            try {
                @Suppress("DEPRECATION")
                wifiManager.removeNetwork(legacyNetworkId)
                @Suppress("DEPRECATION")
                wifiManager.reconnect()
            } catch (_: Exception) {}
            legacyNetworkId = -1
        }

        currentLease = null
        Log.i(TAG, "Camera Wi-Fi released (wasAppManaged=$wasAppManaged)")
        return wasAppManaged
    }

    private fun cleanSsid(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim().removeSurrounding("\"")
        if (trimmed.isEmpty() || trimmed.equals("<unknown ssid>", ignoreCase = true)) return null
        return trimmed
    }
}
