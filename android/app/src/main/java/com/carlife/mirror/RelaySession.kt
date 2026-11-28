package com.carlife.mirror

import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import com.carlife.mirror.aa.AaBridgeCore
import com.carlife.mirror.aa.CallStateSource
import com.carlife.mirror.aa.DesktopResolution
import com.carlife.mirror.aa.DesktopVideoSelection
import com.carlife.mirror.audio.DesktopAudioCapture
import com.carlife.mirror.audio.DesktopMediaMeta
import com.carlife.mirror.audio.DesktopMusicPlayback
import com.carlife.mirror.audio.DesktopAudioState
import com.carlife.mirror.link.StreamTransport
import com.carlife.mirror.link.TransportCaps
import com.carlife.mirror.mirror.MirrorDisplaySource
import com.carlife.mirror.mirror.MirrorLauncher
import com.carlife.mirror.ui.MirrorPrefs
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns one end-to-end relay: USB accessory -> CarLife transport -> bridge core -> mirror source.
 *
 * ```
 * UsbManager.openAccessory()  -> StreamTransport(caps=USB_AOA)
 * AaBridgeCore                -> H264 encoder input surface
 * MirrorDisplaySource         -> root host mirrors display 0 into that surface
 * CarLifeSession              -> protocol, audio, media metadata
 * DesktopAudioCapture         -> AudioPolicy loopback -> CarLife MEDIA/TTS channels
 * DesktopMediaMeta            -> track / artist / progress -> head unit display
 * DesktopMusicPlayback        -> pause on detach, resume on attach
 * ```
 *
 * Threading: [start] and [stop] run on the caller's worker, but the three audio objects insist on the main
 * looper, so every call into them is posted to [main]. Nothing in this class blocks the main thread.
 */
internal class RelaySession(
    private val context: Context,
    private val onEnded: ((RelaySession) -> Unit)? = null,
) {

    private val app = context.applicationContext ?: context
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean()

    private var accessory: ParcelFileDescriptor? = null
    private var scheduler: ScheduledExecutorService? = null
    private var core: AaBridgeCore? = null
    private var source: MirrorDisplaySource? = null
    private var session: CarLifeSession? = null
    private var audio: DesktopAudioCapture? = null

    val active: Boolean get() = running.get()

    /** Open the accessory and start the protocol session. Blocking; call from a worker. */
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true

        val usb = app.getSystemService(UsbManager::class.java)
        val acc = usb?.accessoryList.orEmpty().firstOrNull()
        if (acc == null) {
            AppLog.i("RELAY no USB accessory attached")
            running.set(false)
            return false
        }
        if (!UsbConsent.ensurePermission(app, usb, acc)) {
            AppLog.i("RELAY accessory permission not granted yet (${acc.model})")
            running.set(false)
            return false
        }
        val pfd = runCatching { usb.openAccessory(acc) }.getOrNull()
        if (pfd == null) {
            AppLog.i("RELAY openAccessory failed")
            running.set(false)
            return false
        }
        accessory = pfd
        AppLog.i("RELAY accessory open: ${acc.manufacturer}/${acc.model}")

        val sched = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "relay-scheduler").apply { isDaemon = true }
        }
        scheduler = sched

        val bridgeCore = AaBridgeCore(
            log = { line, ui -> AppLog.i(line, ui) },
            clockUs = { SystemClock.elapsedRealtimeNanos() / 1_000 },
            connectingText = "正在连接车机…",
            waitingText = "等待车机画面…",
            disconnectedText = "车机已断开，等待重连…",
        ).apply {
            transcodeEnabled = true
            mapHomeKey = true
            desktopInputEnabled = true
            // Phone audio goes to the head unit through our own loopback capture, never through the
            // CarLife USB-audio sink (that one is for Android Auto's own stream).
            usbAudioEnabled = false
            navChannelProvider = { com.carlife.mirror.aa.NavChannel.TTS }
        }
        core = bridgeCore

        val displaySource = MirrorDisplaySource(app, bridgeCore)
        source = displaySource

        val transport = StreamTransport.fromPfd(pfd, TransportCaps.USB_AOA, "USB ${acc.model}")
        val cfg = SessionConfig(
            screenOn = app.getSystemService(PowerManager::class.java)?.isInteractive ?: true,
            desktopVideo = DesktopVideoSelection(DesktopResolution.AUTO, 0),
        )

        val carLife = CarLifeSession(
            transport = transport,
            cfg = cfg,
            bridge = bridgeCore,
            thermal = PhoneThermal(app),
            calls = CallStateSource.NONE,
            onHuSize = { w, h -> AppLog.i("RELAY head unit frame ${w}x$h") },
            onClosed = { reason -> onSessionClosed(reason) },
        )
        session = carLife

        // Surface source first: the core must know where to send the encoder surface before the head unit
        // finishes its handshake, otherwise the first INIT would land on a core with no listener.
        displaySource.start()

        // Audio, media metadata and resume policy all live on the main looper.
        main.post {
            if (!running.get()) return@post
            runCatching {
                val capture = DesktopAudioCapture(app)
                audio = capture
                // USB-like link: the capture is allowed to read the loopback mix.
                capture.attach(bridgeCore, isUsb = true) { carLife.canCaptureDesktopAudio() }
                DesktopMediaMeta.start(app, bridgeCore)
                DesktopMusicPlayback.attach(
                    app, this, carLife, captureLink = true,
                    ready = { carLife.hasFreshDesktopVideo() },
                    audioReady = { !MirrorPrefs(app).usbAudio || !bridgeCore.audioViaUsb || DesktopAudioState.running },
                )
            }.onFailure { AppLog.i("RELAY audio attach failed: ${it.javaClass.simpleName}: ${it.message}") }
        }

        CarLifeStateWire.status = "连接中"
        carLife.start()
        AppLog.i("RELAY session started transport=${carLife.transportKind}")
        return true
    }

    /** Tear everything down in reverse order; safe to call from any thread. */
    fun stop(reason: String) {
        if (!running.compareAndSet(true, false)) return
        AppLog.i("RELAY stop: $reason")
        detachAudio()
        runCatching { session?.close(reason) }
        session = null
        runCatching { source?.stop {} }
        source = null
        runCatching { MirrorLauncher.stop() }
        core = null
        scheduler?.shutdownNow()
        scheduler = null
        runCatching { accessory?.close() }
        accessory = null
        CarLifeStateWire.reset()
        CarLifeStateWire.mirrorStatus = "已停止"
        onEnded?.invoke(this)
    }

    /** The cable was pulled: stop capture and tell the resume policy this was a physical detach. */
    fun onPhysicalDetach() {
        AppLog.i("RELAY physical USB detach")
        main.post {
            runCatching { DesktopMusicPlayback.physicalDetach(this@RelaySession) }
            runCatching { audio?.detach() }
        }
    }

    private fun detachAudio() {
        main.post {
            runCatching { DesktopMediaMeta.stop() }
            runCatching { DesktopMusicPlayback.serviceDestroyed(this@RelaySession, physicallyDetached = false) }
            runCatching { audio?.close() }
            audio = null
        }
    }

    private fun onSessionClosed(reason: String) {
        AppLog.i("RELAY CarLife session closed: $reason")
        // The transport is gone; the mirror host has nothing to draw into, so retire it too. The service
        // stays alive and waits for the next accessory attach rather than dying here.
        detachAudio()
        runCatching { source?.stop {} }
        source = null
        CarLifeStateWire.reset()
        CarLifeStateWire.status = "已断开"
        running.set(false)
        runCatching { accessory?.close() }
        accessory = null
        onEnded?.invoke(this)
    }

    companion object {
        /** How long the caller should wait for the first frame before assuming the transport is stuck. */
        const val FIRST_FRAME_BUDGET_MS = 20_000L

        fun awaitFirstFrame(session: RelaySession, budgetMs: Long = FIRST_FRAME_BUDGET_MS): Boolean {
            val scheduler = session.scheduler ?: return false
            val until = SystemClock.uptimeMillis() + budgetMs
            while (SystemClock.uptimeMillis() < until) {
                if (CarLifeStateWire.running) return true
                if (!session.active) return false
                runCatching { scheduler.submit {} }.getOrNull()?.get(200, TimeUnit.MILLISECONDS)
                Thread.sleep(200)
            }
            return CarLifeStateWire.running
        }
    }
}
