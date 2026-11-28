package com.carlife.mirror

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbManager
import android.content.BroadcastReceiver
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.carlife.mirror.link.TransportCaps
import com.carlife.mirror.ui.MainActivity

/**
 * Foreground owner of one CarLife transport session.
 *
 * Deliberately small: the transport/session logic itself lives in [CarLifeSession] and the video source
 * lives in the root-side mirror host, so this service only has to keep the process alive, follow the USB
 * accessory lifecycle and expose the few entry points the `link/` package calls into.
 */
class BridgeService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val relayLock = Any()
    private var wakeLock: PowerManager.WakeLock? = null
    private var relay: RelaySession? = null
    private var relayThread: Thread? = null

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_ACCESSORY_DETACHED -> {
                    AppLog.i("USB_ACCESSORY_DETACHED")
                    // A real cable pull: tell the resume policy so the player is paused once, not on every retry,
                    // and release the capture. The session itself closes via its own transport EOF.
                    relay?.onPhysicalDetach()
                    releaseWakeLock()
                    scheduleUsbPoll()
                }
                UsbManager.ACTION_USB_ACCESSORY_ATTACHED -> {
                    AppLog.i("USB_ACCESSORY_ATTACHED (service)")
                    tryStartIfAccessoryPresent()
                }
                ACTION_USB_STATE -> {
                    val connected = intent.getBooleanExtra("connected", false)
                    val configured = intent.getBooleanExtra("configured", false)
                    val accessory = intent.getBooleanExtra("accessory", false)
                    if (connected && configured && accessory) {
                        AppLog.i("USB_STATE accessory configured")
                        tryStartIfAccessoryPresent()
                    }
                }
            }
        }
    }

    private val usbPollTick = object : Runnable {
        override fun run() {
            if (!alive) return
            tryStartIfAccessoryPresent()
            main.postDelayed(this, USB_POLL_MS)
        }
    }

    private fun scheduleUsbPoll() {
        main.removeCallbacks(usbPollTick)
        main.postDelayed(usbPollTick, USB_POLL_MS)
    }

    override fun onCreate() {
        super.onCreate()
        alive = true
        AppLog.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW),
        )
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
            addAction(UsbManager.ACTION_USB_ACCESSORY_ATTACHED)
            addAction(ACTION_USB_STATE)
        }
        registerReceiver(usbReceiver, filter, RECEIVER_EXPORTED)
        RootMaintainer.ensureBaselineAsync(this)
        scheduleUsbPoll()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        acquireWakeLock()
        when (intent?.action) {
            ACTION_WIFI_B_AUTO -> AppLog.i("service: wireless auto-start requested")
            ACTION_WIFI_B_AUTO_OFF -> AppLog.i("service: wireless auto-stop requested")
            else -> AppLog.i("service: start (${intent?.action ?: "no action"})")
        }
        // The accessory may already be attached when we start from boot or from the UI. openAccessory and the
        // protocol handshake both block, so the whole relay runs on its own worker.
        tryStartIfAccessoryPresent(logMissing = true)
        return START_STICKY
    }

    private fun tryStartIfAccessoryPresent(logMissing: Boolean = false) {
        val usb = getSystemService(UsbManager::class.java) ?: return
        if (usb.accessoryList.orEmpty().isEmpty()) {
            if (logMissing) AppLog.i("service: waiting for USB accessory")
            return
        }
        ensureRelay()
    }

    private fun ensureRelay() {
        synchronized(relayLock) {
            if (relayThread?.isAlive == true || relay?.active == true) return
            relayThread = Thread({
                val session = RelaySession(this) { ended ->
                    main.post {
                        synchronized(relayLock) {
                            if (relay === ended) relay = null
                        }
                        scheduleUsbPoll()
                    }
                }
                synchronized(relayLock) { relay = session }
                val ok = runCatching { session.start() }.getOrDefault(false)
                if (!ok) {
                    AppLog.i("service: relay did not start (no accessory or no permission)")
                    synchronized(relayLock) {
                        if (relay === session) relay = null
                    }
                    session.stop("start failed")
                }
            }, "relay-start").apply { isDaemon = true; start() }
        }
    }

    override fun onDestroy() {
        alive = false
        main.removeCallbacks(usbPollTick)
        relay?.stop("service destroyed")
        relay = null
        releaseWakeLock()
        runCatching { unregisterReceiver(usbReceiver) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(this, CHANNEL)
            // Framework glyph, not R.drawable.ic_stat_mirror: SystemUI has to load the small icon
            // itself, and a bad icon kills the foreground service (see NotifIcon).
            .setSmallIcon(NotifIcon.framework())
            .setContentTitle(getString(R.string.app_name))
            .setContentText(CarLifeStateWire.status)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(open)
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "carlife-mirror:session").apply {
            setReferenceCounted(false)
            runCatching { acquire(6 * 60 * 60 * 1000L) }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { runCatching { if (it.isHeld) it.release() } }
        wakeLock = null
    }

    companion object {
        const val ACTION_WIFI_B_AUTO = "com.carlife.mirror.WIFI_B_AUTO"
        const val ACTION_WIFI_B_AUTO_OFF = "com.carlife.mirror.WIFI_B_AUTO_OFF"
        private const val ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE"
        private const val USB_POLL_MS = 1_000L
        private const val CHANNEL = "relay"
        private const val NOTIF_ID = 11
        @Volatile
        var alive: Boolean = false
            private set

        /**
         * A new Wi-Fi subnet was reached: the existing transport may sit on a dead interface. The car
         * network code calls this instead of restarting the service itself.
         */
        @Volatile
        var restartForCarNet: (() -> Unit)? = null

        fun start(context: Context, action: String? = null) {
            val i = Intent(context, BridgeService::class.java)
            if (action != null) i.action = action
            runCatching { context.startForegroundService(i) }
                .onFailure { AppLog.i("service: start refused ${it.javaClass.simpleName}") }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, BridgeService::class.java)) }
        }

        /** True when the session carries USB-like audio (AOA or the tcp6 Wi-Fi fallback). */
        fun usbLike(caps: TransportCaps): Boolean = caps.usbLike
    }
}
