package app.ferry.transfer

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
import android.os.SystemClock
import app.ferry.MainActivity
import app.ferry.R

/**
 * Keeps the process alive and the Wi‑Fi radio at full speed while a move runs,
 * even with the screen off. The work itself lives in [TransferEngine].
 */
class TransferService : Service() {

    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = notification(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID, n)
        }
        acquireLocks()
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "ferry:transfer").apply { setReferenceCounted(false); acquire() }
        }
        if (wakeLock == null) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ferry:transfer").apply {
                setReferenceCounted(false); acquire(3 * 60 * 60 * 1000L)
            }
        }
    }

    override fun onDestroy() {
        runCatching { wifiLock?.release() }
        runCatching { wakeLock?.release() }
        super.onDestroy()
    }

    companion object {
        private const val ID = 42
        private const val CHANNEL = "transfer"
        @Volatile private var running = false
        @Volatile private var lastUpdate = 0L
        @Volatile private var title = "Moving your chats"
        /** Waiting for the other phone: no progress bar, no percentage. */
        @Volatile private var waiting = false
        @Volatile private var percent = 0

        fun start(context: Context, title: String, waiting: Boolean = false) {
            this.title = title
            this.waiting = waiting
            percent = 0
            if (running) { refresh(context); return }
            ensureChannel(context)
            running = runCatching { context.startForegroundService(Intent(context, TransferService::class.java)) }.isSuccess
        }

        /** Same service, new words: e.g. from "Waiting for your old phone" to "Receiving your chats". */
        fun retitle(context: Context, title: String) {
            this.title = title
            waiting = false
            percent = 0
            refresh(context)
        }

        fun stop(context: Context) {
            if (!running) return
            running = false
            context.stopService(Intent(context, TransferService::class.java))
        }

        fun update(context: Context, percent: Int) {
            if (!running) return
            this.percent = percent
            waiting = false
            val now = SystemClock.elapsedRealtime()
            if (now - lastUpdate < 1000) return
            lastUpdate = now
            refresh(context)
        }

        private fun refresh(context: Context) {
            if (!running) return
            context.getSystemService(NotificationManager::class.java).notify(ID, notification(context))
        }

        private fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Moving chats", NotificationManager.IMPORTANCE_LOW))
            }
        }

        private fun notification(context: Context): Notification {
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val b = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(title)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
            if (waiting) {
                b.setContentText("Keep Ferry open on both phones")
            } else {
                b.setContentText("$percent% · keep both phones close").setProgress(100, percent, false)
            }
            return b.build()
        }
    }
}
