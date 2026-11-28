package com.carlife.mirror.mirror

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import com.carlife.mirror.AppLog
import com.carlife.mirror.CarLifeStateWire
import com.carlife.mirror.aa.AaLifecycle
import com.carlife.mirror.aa.AaPeer
import com.carlife.mirror.aa.DesktopNavigation
import com.carlife.mirror.aa.DesktopSurfaceListener
import com.carlife.mirror.aa.SurfaceVideoInput
import com.carlife.mirror.aa.TerminalSource
import com.carlife.mirror.aa.TouchPoint
import com.carlife.mirror.input.BridgeChAndroid
import com.carlife.mirror.input.CarKeyRouter
import com.carlife.mirror.input.DisplayRotationMath
import com.carlife.mirror.knob.KnobAccessibilityService
import com.carlife.mirror.knob.KnobFocusNav
import com.carlife.mirror.ui.MirrorPrefs
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The CarLife side of the relay: it receives the encoder's input surface from the bridge core and asks the
 * root-side mirror host to composite display 0 directly into that surface. No polling and no child windows -
 * one surface in, one display mirrored out, one input path back.
 */
internal class MirrorDisplaySource(
    context: Context,
    private val core: com.carlife.mirror.aa.AaBridgeCore,
) : AaLifecycle, AaPeer, DesktopSurfaceListener, DesktopNavigation, TerminalSource {

    private val app = context.applicationContext ?: context
    private val prefs = MirrorPrefs(app)
    private val started = AtomicBoolean()
    private val stopping = AtomicBoolean()
    private val failureSignalled = AtomicBoolean()

    @Volatile
    private var generation = 0L

    @Volatile
    private var frameW = 0

    @Volatile
    private var frameH = 0

    @Volatile
    private var density = 0

    private var lastHomeMs = 0L

    override val isTerminated: Boolean get() = stopping.get() || failureSignalled.get()

    // --- lifecycle ---

    override fun start() {
        if (!started.compareAndSet(false, true) || stopping.get()) return
        core.onAaConnecting()
        core.peer = this
        core.desktopMedia = null
        core.enableDesktopSurface(this)
        AppLog.i("MIRROR source started")
        wireKnobTapInjector()
        MirrorLauncher.ensureStartedAsync(app) { ok ->
            CarLifeStateWire.mirrorStatus = if (ok) "宿主已连接" else "宿主未启动"
            AppLog.i("MIRROR host ready=$ok")
        }
    }

    override fun stop(onDone: () -> Unit) {
        stopping.set(true)
        KnobAccessibilityService.instance?.let { if (it.tapInjector === knobTap) it.tapInjector = null }
        MirrorHostLink.stop()
        runCatching { core.stopDesktopSurface { onDone() } }.onFailure { onDone() }
    }
    // --- video ---

    override fun onSurfaceAvailable(generation: Long, input: SurfaceVideoInput) {
        if (stopping.get()) return
        this.generation = generation
        frameW = input.width
        frameH = input.height
        density = input.density
        val rotation = prefs.panelRotation
        wireKnobTapInjector()
        val surface = input.surface
        AppLog.i("MIRROR surface ${frameW}x$frameH dpi=$density rot=$rotation gen=$generation")

        // Starting the host and fitting the panel take a root round trip; both happen off the caller thread
        // so the bridge's worker is never blocked on `su`.
        Thread({
            if (!MirrorLauncher.ensureStarted(app)) {
                fail("宿主未能启动")
                return@Thread
            }
            if (prefs.autoFitPanel) {
                DisplayTweaker.apply(app, frameW, frameH, density, rotation)
            }
            val code = MirrorHostLink.start(app, surface, frameW, frameH, density, rotation)
            if (code != 0) {
                fail("镜像启动失败 code=$code ${MirrorHostLink.status()}")
                return@Thread
            }
            CarLifeStateWire.mirrorStatus = MirrorHostLink.status()
            if (!core.desktopSurfaceReady(generation)) {
                AppLog.i("MIRROR surface retired before ready (gen=$generation)")
                MirrorHostLink.stop()
            }
        }, "mirror-surface").apply { isDaemon = true; start() }
    }

    override fun onSurfaceClosing(generation: Long) {
        if (this.generation != generation) return
        MirrorHostLink.stop()
        if (prefs.restoreOnDisconnect) DisplayTweaker.restoreAsync(app)
        core.desktopSurfaceProducerClosed(generation)
    }

    override fun onFirstFrame(generation: Long) {
        if (this.generation != generation) return
        CarLifeStateWire.running = true
        CarLifeStateWire.status = "镜像中 ${frameW}x$frameH"
        AppLog.i("MIRROR first frame gen=$generation")
    }

    // --- input ---

    override fun sendTouch(action: Int, actionIndex: Int, points: List<TouchPoint>) {
        if (points.isEmpty() || points.size > 10) return
        if ((action and MotionEvent.ACTION_MASK) == MotionEvent.ACTION_DOWN) {
            KnobAccessibilityService.userTouch()
        }
        val ids = IntArray(points.size) { points[it].id }
        val xs = FloatArray(points.size) { points[it].x.toFloat() }
        val ys = FloatArray(points.size) { points[it].y.toFloat() }
        MirrorHostLink.injectTouch(action, actionIndex, ids, xs, ys)
    }

    override fun requestKeyFrame() {
        // The encoder belongs to CarLife and issues its own IDR; nothing to ask for here.
    }

    override fun sendKey(keycode: Int) {
        if (prefs.knobRing && handleKnobKey(keycode)) return
        val now = android.os.SystemClock.uptimeMillis()
        val decision = CarKeyRouter.decide(
            keycode = keycode,
            androidKey = keycode,
            lastHomeMs = lastHomeMs,
            nowMs = now,
            doubleHomeEnabled = prefs.doubleHomeToHeadUnit,
        )
        when (decision.action) {
            CarKeyRouter.Action.HU_DESKTOP -> {
                lastHomeMs = 0L
                AppLog.i("MIRROR HOME x2 -> head unit desktop")
                runCatching { corePeerGoToDesktop() }
            }
            CarKeyRouter.Action.HOME -> {
                lastHomeMs = now
                injectPair(BridgeChAndroid.KEYCODE_HOME)
            }
            CarKeyRouter.Action.OPEN_NAVI -> openPackage(prefs.naviPackage, "NAVI")
            CarKeyRouter.Action.OPEN_MUSIC -> openPackage(prefs.musicPackage, "MUSIC")
            CarKeyRouter.Action.VOICE -> {
                injectPair(BridgeChAndroid.KEYCODE_ASSIST)
                runCatching { core.desktopVoiceStatus(true) }
            }
            CarKeyRouter.Action.INJECT -> injectPair(decision.keycode)
            CarKeyRouter.Action.DROP -> AppLog.i("MIRROR key dropped: ${decision.notes}")
        }
    }

    override fun sendRotary(delta: Int) {
        if (prefs.knobRing && KnobAccessibilityService.rotate(delta)) return
        for (key in CarKeyRouter.rotaryKeys(delta, prefs.knobUseTabs)) {
            MirrorHostLink.injectKey(KeyEvent.ACTION_DOWN, key)
            MirrorHostLink.injectKey(KeyEvent.ACTION_UP, key)
        }
    }

    private fun handleKnobKey(keycode: Int): Boolean = when (keycode) {
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> KnobAccessibilityService.press()
        KeyEvent.KEYCODE_DPAD_UP -> KnobAccessibilityService.tilt(KnobFocusNav.Direction.UP)
        KeyEvent.KEYCODE_DPAD_DOWN -> KnobAccessibilityService.tilt(KnobFocusNav.Direction.DOWN)
        KeyEvent.KEYCODE_DPAD_LEFT -> KnobAccessibilityService.tilt(KnobFocusNav.Direction.LEFT)
        KeyEvent.KEYCODE_DPAD_RIGHT -> KnobAccessibilityService.tilt(KnobFocusNav.Direction.RIGHT)
        else -> false
    }

    private val knobTap: (Int, Int) -> Unit = { x, y ->
        val fw = frameW
        val fh = frameH
        if (fw > 0 && fh > 0) {
            val dm = app.getSystemService(DisplayManager::class.java)
            val pt = android.graphics.Point()
            @Suppress("DEPRECATION")
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealSize(pt)
            val lw = if (pt.x > 0) pt.x else fw
            val lh = if (pt.y > 0) pt.y else fh
            val (fx, fy) = DisplayRotationMath.fromLogicalDisplay(x, y, fw, fh, lw, lh)
            val ids = intArrayOf(0)
            val xs = floatArrayOf(fx)
            val ys = floatArrayOf(fy)
            MirrorHostLink.injectTouch(MotionEvent.ACTION_DOWN, 0, ids, xs, ys)
            MirrorHostLink.injectTouch(MotionEvent.ACTION_UP, 0, ids, xs, ys)
        }
    }

    private fun wireKnobTapInjector() {
        KnobAccessibilityService.instance?.tapInjector = knobTap
    }

    private fun injectPair(keycode: Int) {
        MirrorHostLink.injectKey(KeyEvent.ACTION_DOWN, keycode)
        MirrorHostLink.injectKey(KeyEvent.ACTION_UP, keycode)
    }

    private fun openPackage(pkg: String?, what: String) {
        if (pkg.isNullOrBlank()) {
            AppLog.i("MIRROR $what pressed but no package bound")
            return
        }
        val intent = app.packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            AppLog.i("MIRROR $what package $pkg has no launcher activity")
            return
        }
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
            .onFailure { AppLog.i("MIRROR $what launch failed: ${it.javaClass.simpleName}") }
    }

    // --- navigation ---

    override fun showDesktop(): Boolean {
        injectPair(BridgeChAndroid.KEYCODE_HOME)
        return true
    }

    // --- failure ---

    /** The bridge core wants the head unit to show its own menu; CarLifeSession owns that message. */
    private var goToDesktopHook: (() -> Unit)? = null

    fun onGoToDesktop(hook: () -> Unit) {
        goToDesktopHook = hook
    }

    private fun corePeerGoToDesktop() {
        goToDesktopHook?.invoke()
    }

    private fun fail(reason: String) {
        if (stopping.get() || !failureSignalled.compareAndSet(false, true)) return
        AppLog.i("MIRROR failed: $reason")
        CarLifeStateWire.mirrorStatus = reason
        core.desktopSurfaceFailed(generation, reason)
    }
}
