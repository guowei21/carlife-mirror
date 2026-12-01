package com.carlife.mirror.root

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.carlife.mirror.protocol.AppLocale
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.MainActivity
import com.carlife.mirror.R
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Тихий foreground-сервис внутрипрограммного удержания (connectedDevice):
 * не даёт системе выгрузить активированный процесс между поездками, при Root-доступе снимает Doze/AppOps
 * ограничения с Headswap и Buding UI, а при STICKY-перезапуске после LMK сам запускает Root-активацию.
 */
class KeepaliveService : Service() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.wrap(base))
    }

    private val main = Handler(Looper.getMainLooper())
    private val whitelistApplied = AtomicBoolean(false)
    private var lastText = ""

    private val refreshTick = object : Runnable {
        override fun run() {
            if (!running || !DexPrefs(this@KeepaliveService).backgroundKeepalive) return
            val nm = getSystemService(NotificationManager::class.java)
            val text = statusText()
            if (text != lastText) {
                lastText = text
                nm.notify(NOTIF_ID, buildNotification(text))
            }
            main.postDelayed(this, REFRESH_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL,
            getString(R.string.pa_keepalive_notif_channel),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        nm.createNotificationChannel(ch)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = statusText()
        lastText = text
        startForeground(NOTIF_ID, buildNotification(text), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)

        if (intent?.action == ACTION_STOP) {
            DexPrefs(this).apply {
                backgroundKeepalive = false
                keepaliveConfigured = true
            }
            AppLog.i("KEEPALIVE: остановлено пользователем")
            stopNow()
            return START_NOT_STICKY
        }

        val prefs = DexPrefs(this)
        if (!prefs.backgroundKeepalive) {
            stopNow()
            return START_NOT_STICKY
        }

        running = true
        if (whitelistApplied.compareAndSet(false, true) && (prefs.rootActivation || DelegatedDesktopAccess.activatedViaRoot)) {
            RootAutoActivator.applyWhitelistAsync(this)
        }
        if (intent == null || !DelegatedDesktopAccess.isReady(this)) {
            if (prefs.rootActivation) {
                // A sticky restart (intent == null) means the process was reclaimed while activated:
                // scheduleAppStart() is one-shot per process and already spent by HeadswapApp.onCreate,
                // so it would return here and nothing would be re-activated.
                if (intent == null) RootAutoActivator.dispatchDirectlyAsync(this, "keepalive-restart")
                else RootAutoActivator.scheduleAppStart(this) { MainActivity.isForeground }
            }
        }
        main.removeCallbacks(refreshTick)
        main.postDelayed(refreshTick, REFRESH_MS)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacks(refreshTick)
        super.onDestroy()
    }

    private fun stopNow() {
        running = false
        main.removeCallbacks(refreshTick)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun statusText(): String = when {
        DelegatedDesktopAccess.isReady(this) && DelegatedDesktopAccess.ksuModuleActive ->
            getString(R.string.pa_keepalive_notif_ready_ksu)
        DelegatedDesktopAccess.isReady(this) ->
            getString(R.string.pa_keepalive_notif_ready)
        DexPrefs(this).rootActivation ->
            getString(R.string.pa_keepalive_notif_wait_root)
        else ->
            getString(R.string.pa_keepalive_notif_idle)
    }

    private fun buildNotification(text: String): Notification {
        val loc = AppLocale.wrap(this)
        val open = PendingIntent.getActivity(
            this,
            51,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            52,
            Intent(this, KeepaliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(loc.getString(R.string.pa_keepalive_notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stop),
                    loc.getString(R.string.pa_keepalive_notif_stop),
                    stop,
                ).build(),
            )
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    companion object {
        const val ACTION_STOP = "com.carlife.mirror.KEEPALIVE_STOP"
        private const val CHANNEL = "keepalive"
        private const val NOTIF_ID = 51
        private const val REFRESH_MS = 15_000L

        @Volatile
        var running: Boolean = false
            private set

        fun sync(context: Context) {
            val app = context.applicationContext ?: context
            if (DexPrefs(app).backgroundKeepalive) {
                if (!running) {
                    runCatching {
                        app.startForegroundService(Intent(app, KeepaliveService::class.java))
                    }.onFailure {
                        AppLog.i("KEEPALIVE start skipped: ${it.javaClass.simpleName}", false)
                    }
                }
            } else if (running) {
                runCatching {
                    app.startService(Intent(app, KeepaliveService::class.java).setAction(ACTION_STOP))
                }
            }
        }
    }
}
