package com.morningsea.sonytransfer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.morningsea.sonytransfer.MainActivity
import com.morningsea.sonytransfer.R

private const val TAG = "DownloadSvc"

/**
 * Lightweight Foreground Service that keeps large camera transfers (e.g., 2GB 4K videos)
 * alive when the screen locks or the user switches apps on aggressive ROMs like ColorOS / HyperOS.
 *
 * Strictly holds a [PowerManager.PARTIAL_WAKE_LOCK] and high-performance [WifiManager.WifiLock]
 * only while a transfer batch is active, releasing both immediately upon completion or pause.
 */
class DownloadForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val showDone = intent.getBooleanExtra(EXTRA_SHOW_DONE, false)
                val doneSaved = intent.getIntExtra(EXTRA_DONE_SAVED, 0)
                val doneTotal = intent.getIntExtra(EXTRA_DONE_TOTAL, 0)
                releaseLocks()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                if (showDone && doneTotal > 0) {
                    postCompletionNotification(doneSaved, doneTotal)
                }
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_UPDATE -> {
                acquireLocksIfNeeded()
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                val subtitle = intent.getStringExtra(EXTRA_SUBTITLE).orEmpty()
                val progressPct = intent.getIntExtra(EXTRA_PROGRESS_PCT, -1)
                val notification = buildProgressNotification(title, subtitle, progressPct)

                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                }
                try {
                    ServiceCompat.startForeground(this, NOTIF_ID_ACTIVE, notification, fgsType)
                } catch (e: Exception) {
                    Log.w(TAG, "startForeground failed: ${e.message}")
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    private fun acquireLocksIfNeeded() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "SonyTransfer::TransferWakeLock"
                ).apply { setReferenceCounted(false) }
            }
            if (wakeLock?.isHeld != true) {
                // Safety cap of 2 hours so wakeLock can never leak indefinitely
                wakeLock?.acquire(2L * 60L * 60L * 1000L)
            }
        } catch (e: Exception) {
            Log.w(TAG, "WakeLock acquire failed: ${e.message}")
        }

        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(lockMode, "SonyTransfer::TransferWifiLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld != true) {
                wifiLock?.acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "WifiLock acquire failed: ${e.message}")
        }
    }

    private fun releaseLocks() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) {}
        wakeLock = null
        wifiLock = null
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_transfer_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_transfer_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun contentPendingIntent(): PendingIntent {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildProgressNotification(
        title: String,
        subtitle: String,
        progressPct: Int
    ): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title.ifBlank { getString(R.string.app_name) })
            .setContentText(subtitle)
            .setContentIntent(contentPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)

        if (progressPct in 0..100) {
            builder.setProgress(100, progressPct, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun postCompletionNotification(saved: Int, total: Int) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notif = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(getString(R.string.notif_transfer_done_title))
                .setContentText(getString(R.string.notif_transfer_done_body, saved, total))
                .setContentIntent(contentPendingIntent())
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_ID_DONE, notif)
        } catch (_: Exception) {}
    }

    companion object {
        private const val CHANNEL_ID = "sony_transfer_progress"
        private const val NOTIF_ID_ACTIVE = 1001
        private const val NOTIF_ID_DONE = 1002

        private const val ACTION_UPDATE = "com.morningsea.sonytransfer.action.TRANSFER_UPDATE"
        private const val ACTION_STOP = "com.morningsea.sonytransfer.action.TRANSFER_STOP"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SUBTITLE = "subtitle"
        private const val EXTRA_PROGRESS_PCT = "progress_pct"
        private const val EXTRA_SHOW_DONE = "show_done"
        private const val EXTRA_DONE_SAVED = "done_saved"
        private const val EXTRA_DONE_TOTAL = "done_total"

        fun updateProgress(
            context: Context,
            title: String,
            subtitle: String,
            progressPct: Int
        ) {
            try {
                val intent = Intent(context, DownloadForegroundService::class.java).apply {
                    action = ACTION_UPDATE
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_SUBTITLE, subtitle)
                    putExtra(EXTRA_PROGRESS_PCT, progressPct)
                }
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to start/update foreground service: ${e.message}")
            }
        }

        fun stop(
            context: Context,
            showCompletionNotice: Boolean = false,
            savedCount: Int = 0,
            totalCount: Int = 0
        ) {
            try {
                val intent = Intent(context, DownloadForegroundService::class.java).apply {
                    action = ACTION_STOP
                    putExtra(EXTRA_SHOW_DONE, showCompletionNotice)
                    putExtra(EXTRA_DONE_SAVED, savedCount)
                    putExtra(EXTRA_DONE_TOTAL, totalCount)
                }
                context.startService(intent)
            } catch (_: Exception) {}
        }
    }
}
