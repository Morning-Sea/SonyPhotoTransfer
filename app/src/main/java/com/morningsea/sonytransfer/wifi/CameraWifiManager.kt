package com.morningsea.sonytransfer.wifi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.MacAddress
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
import com.morningsea.sonytransfer.util.LocationWifiReadiness
import com.morningsea.sonytransfer.util.PermissionHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import kotlin.coroutines.resume

private const val TAG = "CameraWifi"
private const val SONY_CAMERA_GATEWAY_IP = "192.168.122.1"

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
    val isAppManaged: Boolean,
    val observedBssid: String? = null
)

/** Snapshot of nearby saved-camera hotspot availability and system scan readiness */
data class NearbyWifiStatus(
    val connectedCameraSsid: String? = null,
    val detectedCameraSsids: Set<String> = emptySet(),
    val detectedBssidBySsid: Map<String, String> = emptyMap(),
    val isCurrentWifiSonyCamera: Boolean = false,
    val isCameraGatewayActive: Boolean = false,
    val readiness: LocationWifiReadiness = LocationWifiReadiness.READY
)

/**
 * Manages in-app Wi-Fi connection, BSSID-backed silent reconnection (matching Android's
 * `mUserApprovedAccessPointMap` just like Sony IEM / DJI), multi-layer scan readiness detection,
 * gateway detection without location services, and clean Wi-Fi release on disconnect.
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

    // ── Current SSID, BSSID & Gateway Inspection ─────────────────────────

    fun getCurrentWifiSsid(): String? {
        return try {
            readActiveWifiInfo()?.let { info ->
                cleanSsid(info.ssid)?.let { return it }
            }
            @Suppress("DEPRECATION")
            cleanSsid(wifiManager.connectionInfo?.ssid)
        } catch (e: Exception) {
            Log.d(TAG, "getCurrentWifiSsid failed: ${e.message}")
            null
        }
    }

    fun getCurrentWifiBssid(network: Network? = null): String? {
        return try {
            val fromCaps = readActiveWifiInfo(network)?.bssid
            if (SavedCamera.isValidBssid(fromCaps)) return fromCaps?.lowercase()
            @Suppress("DEPRECATION")
            val fromLegacy = wifiManager.connectionInfo?.bssid
            if (SavedCamera.isValidBssid(fromLegacy)) fromLegacy?.lowercase() else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Checks whether any active Wi-Fi network has Sony's camera AP gateway (`192.168.122.1`).
     * Works even when the system Location Services toggle is OFF and SSID is redacted!
     */
    fun isSonyCameraGatewayActive(): Boolean {
        return try {
            val cm = connectivityManager
            @Suppress("DEPRECATION")
            for (network in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(network) ?: continue
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
                val routes = cm.getLinkProperties(network)?.routes.orEmpty()
                val hasSonyGw = routes.any { route ->
                    (route.gateway as? Inet4Address)?.hostAddress == SONY_CAMERA_GATEWAY_IP
                }
                if (hasSonyGw) return true
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun readActiveWifiInfo(preferredNetwork: Network? = null): WifiInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val cm = connectivityManager
        if (preferredNetwork != null) {
            val info = cm.getNetworkCapabilities(preferredNetwork)?.transportInfo as? WifiInfo
            if (info != null) return info
        }
        @Suppress("DEPRECATION")
        val wifiNet = cm.allNetworks.firstOrNull { net ->
            cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        return wifiNet?.let { cm.getNetworkCapabilities(it)?.transportInfo as? WifiInfo }
    }

    // ── Nearby Camera Hotspot Detection ──────────────────────────────────

    fun scanNearbySavedCameras(
        savedCameras: List<SavedCamera>,
        triggerActiveScan: Boolean = false
    ): NearbyWifiStatus {
        val permSnapshot = PermissionHelper.readSnapshot(appContext)
        val gatewayActive = isSonyCameraGatewayActive()
        val currentSsid = getCurrentWifiSsid()
        val savedSsidSet = savedCameras.map { it.ssid }.toSet()
        val connectedMatch = currentSsid?.takeIf { it in savedSsidSet }
        val isSonyDirect = currentSsid?.startsWith("DIRECT-", ignoreCase = true) == true || gatewayActive

        val detected = mutableSetOf<String>()
        val bssidBySsid = mutableMapOf<String, String>()
        if (connectedMatch != null) {
            detected.add(connectedMatch)
            getCurrentWifiBssid()?.let { bssidBySsid[connectedMatch] = it }
        }

        if (permSnapshot.wifiDiscoveryReady) {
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
                        val bssid = result.BSSID?.lowercase()
                        if (SavedCamera.isValidBssid(bssid) && bssid != null) {
                            bssidBySsid[ssid] = bssid
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Wi-Fi scan unavailable: ${e.message}")
            }
        }

        return NearbyWifiStatus(
            connectedCameraSsid = connectedMatch,
            detectedCameraSsids = detected,
            detectedBssidBySsid = bssidBySsid,
            isCurrentWifiSonyCamera = isSonyDirect || connectedMatch != null,
            isCameraGatewayActive = gatewayActive,
            readiness = permSnapshot.locationReadiness
        )
    }

    // ── Direct Connect with BSSID-Backed Silent Reconnection ─────────────

    /**
     * Connects to [camera] directly from inside the app.
     *
     * On Android 10+ (API 29+), passes both exact `SSID` and `BSSID` whenever known so Android 11+
     * matches its cached `mUserApprovedAccessPointMap` entry and connects **silently without any
     * system Wi-Fi dialog** after the initial one-time user approval.
     *
     * If a BSSID-constrained attempt fails (e.g., camera MAC changed or QR `M:` differs from GO
     * BSSID on a specific model), automatically falls back to SSID-only matching.
     */
    suspend fun connectToSavedCamera(
        camera: SavedCamera,
        liveScannedBssid: String? = null,
        timeoutMs: Long = 28_000L,
        onNetworkLost: () -> Unit = {}
    ): Result<WifiLease> {
        // Already on this camera's Wi-Fi (or Sony camera gateway 192.168.122.1)? Bind at once!
        val currentSsid = getCurrentWifiSsid()
        if ((currentSsid != null && currentSsid == camera.ssid) || isSonyCameraGatewayActive()) {
            Log.i(TAG, "Already on camera Wi-Fi (${currentSsid ?: SONY_CAMERA_GATEWAY_IP}), binding existing network")
            val existing = tryBindExistingWifi()
            val observedBssid = getCurrentWifiBssid(existing) ?: liveScannedBssid
            val lease = WifiLease(existing, camera.ssid, isAppManaged = false, observedBssid = observedBssid)
            currentLease = lease
            return Result.success(lease)
        }

        releaseWifi()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return connectLegacyWifi(camera, timeoutMs)
        }

        val candidateBssid = liveScannedBssid?.takeIf { SavedCamera.isValidBssid(it) }
            ?: camera.preferredBssid

        if (candidateBssid != null) {
            Log.i(TAG, "Requesting WifiNetworkSpecifier with exact SSID=${camera.ssid} + BSSID=$candidateBssid")
            val bssidAttempt = connectWithNetworkSpecifier(
                camera = camera,
                bssid = candidateBssid,
                timeoutMs = minOf(timeoutMs, 16_000L),
                onNetworkLost = onNetworkLost
            )
            if (bssidAttempt.isSuccess) return bssidAttempt

            // Only fall back to SSID-only when the failure wasn't an explicit cancellation or timeout
            // after user saw the dialog — specifically helpful if QR `M:` differs from GO BSSID!
            if (liveScannedBssid == null && camera.learnedBssid == null) {
                Log.w(TAG, "QR MAC BSSID attempt failed for ${camera.ssid}, retrying with SSID-only")
                return connectWithNetworkSpecifier(
                    camera = camera,
                    bssid = null,
                    timeoutMs = timeoutMs,
                    onNetworkLost = onNetworkLost
                )
            }
            return bssidAttempt
        }

        Log.i(TAG, "Requesting WifiNetworkSpecifier with SSID=${camera.ssid} (initial connect)")
        return connectWithNetworkSpecifier(
            camera = camera,
            bssid = null,
            timeoutMs = timeoutMs,
            onNetworkLost = onNetworkLost
        )
    }

    private suspend fun connectWithNetworkSpecifier(
        camera: SavedCamera,
        bssid: String?,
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
        if (!bssid.isNullOrBlank()) {
            runCatching { MacAddress.fromString(bssid) }.getOrNull()?.let { mac ->
                specifierBuilder.setBssid(mac)
            }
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
                        val observedBssid = getCurrentWifiBssid(network) ?: bssid
                        Log.i(TAG, "WifiNetworkSpecifier onAvailable (${camera.ssid}) bound=$bound bssid=$observedBssid")
                        val lease = WifiLease(
                            network = network,
                            ssid = camera.ssid,
                            isAppManaged = true,
                            observedBssid = observedBssid
                        )
                        currentLease = lease
                        if (cont.isActive) cont.resume(Result.success(lease))
                    }

                    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            val info = networkCapabilities.transportInfo as? WifiInfo
                            val capBssid = info?.bssid?.lowercase()
                            if (SavedCamera.isValidBssid(capBssid)) {
                                currentLease = currentLease?.copy(observedBssid = capBssid)
                            }
                        }
                    }

                    override fun onUnavailable() {
                        Log.w(TAG, "WifiNetworkSpecifier onUnavailable (${camera.ssid}, bssid=$bssid)")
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
                    val lease = WifiLease(net, camera.ssid, isAppManaged = true, observedBssid = getCurrentWifiBssid(net))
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

    suspend fun bindCurrentWifi(onNetworkLost: () -> Unit = {}): WifiLease {
        tryBindExistingWifi()?.let { net ->
            val lease = WifiLease(net, getCurrentWifiSsid(), isAppManaged = false, observedBssid = getCurrentWifiBssid(net))
            currentLease = lease
            return lease
        }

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

        val lease = WifiLease(
            network = netFromCallback,
            ssid = getCurrentWifiSsid(),
            isAppManaged = false,
            observedBssid = getCurrentWifiBssid(netFromCallback)
        )
        currentLease = lease
        return lease
    }

    private fun tryBindExistingWifi(): Network? {
        val cm = connectivityManager
        return try {
            @Suppress("DEPRECATION")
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
