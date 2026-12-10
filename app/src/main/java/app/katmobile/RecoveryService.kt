package app.katmobile

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

/**
 * Runs a key-recovery search ([KeyRecovery]) in the foreground, so a search that takes minutes or
 * hours is not killed when the app goes to the background. The ongoing notification shows the
 * progress and has a Cancel action; a partial wake lock keeps the CPU awake. The search itself runs
 * on the core's own thread — this service polls it and, when it ends, re-decodes the remote's
 * captures and stops.
 */
class RecoveryService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        Hub.initialize(this)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("recovery", "Key recovery", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "CANCEL") {
            KeyRecovery.cancel()
            return START_NOT_STICKY
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(9, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(9, notification())
            }
        } catch (e: Exception) {
            KeyRecovery.running.value = null
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_STICKY
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kat:recovery")
            .apply { runCatching { acquire(6 * 60 * 60 * 1000L) } }
        job = scope.launch {
            val notifier = launch {
                KeyRecovery.running.collectLatest { r ->
                    if (r != null) runCatching { getSystemService(NotificationManager::class.java).notify(9, notification()) }
                }
            }
            runCatching { KeyRecovery.drive() }
            notifier.cancel()
            finish()
        }
        return START_STICKY
    }

    private fun finish() {
        KeyRecovery.running.value = null
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        job?.cancel()
        wake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private fun notification(): Notification {
        val r = KeyRecovery.running.value
        val title = r?.let { "Recovering ${it.label.lowercase()} · ${it.serial}" } ?: "Key recovery"
        val text = r?.let { "${it.percent}% · ${it.engine}" } ?: "Working…"
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 1, Intent(this, RecoveryService::class.java).setAction("CANCEL"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "recovery")
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            .also { if (r != null && r.percent in 0..100) it.setProgress(100, r.percent, false) }
            .build()
    }
}
