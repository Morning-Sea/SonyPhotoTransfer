package com.morningsea.sonytransfer.util

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Snapshot of all runtime permissions and OEM background keep-alive status.
 */
data class PermissionSnapshot(
    val wifiLocationGranted: Boolean,
    val cameraGranted: Boolean,
    val storageGranted: Boolean,
    val notificationsGranted: Boolean,
    val batteryOptimizationIgnored: Boolean
) {
    /** True when any permission impacting auto-connect, dedup scan, or background video transfer is missing */
    val hasMissingRecommended: Boolean
        get() = !wifiLocationGranted || !storageGranted || !batteryOptimizationIgnored || !notificationsGranted
}

/**
 * Centralized permission & battery-optimization helper.
 *
 * Particularly important on Chinese OEM ROMs (ColorOS / HyperOS / OriginOS) where the
 * "Allow unrestricted background activity" switch is often hidden in system settings and
 * only surfaces when the app explicitly invokes [Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS].
 */
object PermissionHelper {

    fun wifiLocationPermissions(): Array<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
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

    fun readSnapshot(context: Context): PermissionSnapshot {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryOk = pm?.isIgnoringBatteryOptimizations(context.packageName) == true

        return PermissionSnapshot(
            wifiLocationGranted = wifiLocationPermissions().all { isGranted(context, it) },
            cameraGranted = isGranted(context, Manifest.permission.CAMERA),
            storageGranted = storagePermissions().all { isGranted(context, it) },
            notificationsGranted = notificationPermissions().all { isGranted(context, it) },
            batteryOptimizationIgnored = batteryOk
        )
    }

    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * Triggers the OS-native "Ignore battery optimizations / Allow unrestricted background activity"
     * dialog directly — required on ColorOS and similar ROMs where manual toggles are hidden.
     */
    @SuppressLint("BatteryLife")
    fun buildBatteryOptimizationIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }

    /** Fallback to system App Info screen if the user previously selected "Don't ask again" */
    fun buildAppDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
}
