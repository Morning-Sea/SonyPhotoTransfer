package com.morningsea.sonytransfer.util

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Multi-layer readiness state for nearby camera Wi-Fi discovery.
 *
 * Checking app permission alone is insufficient on Android 10–12+: Wi-Fi scan results are also
 * gated by precise (non-approximate) location permission, the system Location Services master
 * switch, and the system Wi-Fi radio switch.
 */
enum class LocationWifiReadiness {
    READY,
    NEED_PERMISSION,
    NEED_PRECISE_PERMISSION,
    NEED_LOCATION_SERVICE,
    NEED_WIFI_ENABLED
}

/**
 * Live snapshot of runtime permissions and OS service toggles required by the app.
 */
data class PermissionSnapshot(
    val locationReadiness: LocationWifiReadiness,
    val storageGranted: Boolean,
    val notificationsGranted: Boolean,
    val batteryOptimizationIgnored: Boolean
) {
    val wifiDiscoveryReady: Boolean
        get() = locationReadiness == LocationWifiReadiness.READY

    /** True when any permission or system toggle affecting auto-discovery, dedup, or background transfer is missing */
    val hasMissingRecommended: Boolean
        get() = !wifiDiscoveryReady || !storageGranted || !batteryOptimizationIgnored || !notificationsGranted
}

object PermissionHelper {

    fun wifiLocationPermissions(): Array<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
    }.toTypedArray()

    fun storagePermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        )
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P -> arrayOf(
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
            Manifest.permission.READ_EXTERNAL_STORAGE
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun notificationPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyArray()
        }

    fun isLocationServiceEnabled(context: Context): Boolean {
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lm?.isLocationEnabled == true
            } else {
                @Suppress("DEPRECATION")
                Settings.Secure.getInt(
                    context.contentResolver,
                    Settings.Secure.LOCATION_MODE,
                    Settings.Secure.LOCATION_MODE_OFF
                ) != Settings.Secure.LOCATION_MODE_OFF
            }
        } catch (_: Exception) {
            false
        }
    }

    fun isWifiEnabled(context: Context): Boolean {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.isWifiEnabled == true
        } catch (_: Exception) {
            true
        }
    }

    fun readSnapshot(context: Context): PermissionSnapshot {
        val fineGranted = isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarseGranted = isGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        val nearbyGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            isGranted(context, Manifest.permission.NEARBY_WIFI_DEVICES)

        val locationReadiness = when {
            !fineGranted && coarseGranted -> LocationWifiReadiness.NEED_PRECISE_PERMISSION
            !fineGranted || !nearbyGranted -> LocationWifiReadiness.NEED_PERMISSION
            !isLocationServiceEnabled(context) -> LocationWifiReadiness.NEED_LOCATION_SERVICE
            !isWifiEnabled(context) -> LocationWifiReadiness.NEED_WIFI_ENABLED
            else -> LocationWifiReadiness.READY
        }

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryOk = pm?.isIgnoringBatteryOptimizations(context.packageName) == true

        return PermissionSnapshot(
            locationReadiness = locationReadiness,
            storageGranted = storagePermissions().all { isGranted(context, it) },
            notificationsGranted = notificationPermissions().all { isGranted(context, it) },
            batteryOptimizationIgnored = batteryOk
        )
    }

    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** Triggers the system ignore-battery-optimization dialog directly */
    @SuppressLint("BatteryLife")
    fun buildBatteryOptimizationIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }

    fun buildLocationSettingsIntent(): Intent =
        Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)

    fun buildWifiSettingsIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }

    fun buildAppDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
}
