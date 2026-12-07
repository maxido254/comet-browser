package com.xdm.app

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Keeps downloads running while you use other apps or the screen is off.
 * Shows one ongoing notification with progress, speed, time left and a "Pause all" button.
 */
class DownloadService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifier.ensureChannels(this)
        if (intent?.action == Notifier.ACTION_PAUSE_ALL) DownloadHub.pauseAll()

        val first = Notifier.progress(this, DownloadHub.items.value)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(1, first)
        }

        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "comet:download")
                .apply { acquire(6 * 60 * 60 * 1000L) }
        }
        if (wifiLock == null) {
            @Suppress("DEPRECATION")
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "comet:download")
                ?.apply { setReferenceCounted(false); acquire() }
        }
        if (!watching) {
            watching = true
            scope.launch {
                val nm = getSystemService(NotificationManager::class.java)
                DownloadHub.items.sample(1000).collect { list ->
                    try {
                        nm.notify(1, Notifier.progress(this@DownloadService, list))
                    } catch (_: SecurityException) { }
                }
            }
        }
        // Not sticky: after a crash there is nothing to keep alive, and the user resumes from the app.
        return START_NOT_STICKY
    }

    /** Android 15 limits how long a data-sync service may run. Pause cleanly so nothing is lost. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        DownloadHub.pauseAll()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}
