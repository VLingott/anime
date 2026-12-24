package dev.anime.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.anime.download.DownloadState
import dev.anime.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private const val CHANNEL = "downloads"
private const val NOTIFICATION = 7
private const val ACTION_PAUSE = "dev.anime.app.PAUSE_DOWNLOADS"

/** Keeps the process and radios alive while the download queue has work. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var observing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppCore.init(applicationContext)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = AppCore.downloads
        ServiceCompat.startForeground(
            this,
            NOTIFICATION,
            notification("Preparing downloads", 0, 0),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (intent?.action == ACTION_PAUSE) {
            manager.setSettings(manager.settings.value.copy(paused = true))
        }
        acquireLocks()
        if (!observing) {
            observing = true
            scope.launch {
                combine(manager.items, manager.settings, manager.waitingForNetwork) { items, settings, waiting ->
                    Triple(items, settings.paused, waiting)
                }.collect { (items, paused, waiting) ->
                    val pending = items.filter {
                        it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING
                    }
                    // Waiting for an unmetered network must not hold the radios awake indefinitely.
                    if (pending.isEmpty() || paused || waiting) {
                        stop()
                        return@collect
                    }
                    val current = pending.firstOrNull { it.state == DownloadState.RUNNING } ?: pending.first()
                    getSystemService(NotificationManager::class.java).notify(
                        NOTIFICATION,
                        notification(
                            "${current.title} · S${current.season} E${current.episode}" +
                                if (pending.size > 1) " (+${pending.size - 1})" else "",
                            current.done,
                            current.total,
                        ),
                    )
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String, done: Int, total: Int): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading")
            .setContentText(text)
            .setProgress(total, done, total == 0)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .addAction(
                0,
                "Pause",
                PendingIntent.getService(
                    this,
                    1,
                    Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()

    private fun acquireLocks() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "anime:downloads")
                .apply { acquire(6 * 60 * 60_000L) }
            @Suppress("DEPRECATION")
            val lock = applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "anime:downloads")
            wifiLock = lock.apply { acquire() }
        }.onFailure { AppLog.w("download", "Could not hold download locks", it) }
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Android 15 caps dataSync services; the queue resumes on the next app launch. */
    override fun onTimeout(startId: Int, fgsType: Int) = stop()

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            // Background starts are refused by the system; the next foreground resume retries.
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
            }.onFailure { AppLog.w("download", "Could not start the download service", it) }
        }
    }
}
