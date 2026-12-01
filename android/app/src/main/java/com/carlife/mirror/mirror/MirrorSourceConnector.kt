package com.carlife.mirror.mirror

import android.content.Context
import android.os.Binder
import android.os.SystemClock
import android.view.KeyEvent
import com.carlife.mirror.R
import com.carlife.mirror.aa.AaBridgeCore
import com.carlife.mirror.aa.AaLifecycle
import com.carlife.mirror.aa.AaPeer
import com.carlife.mirror.aa.AaState
import com.carlife.mirror.aa.DesktopNavigation
import com.carlife.mirror.aa.DesktopSurfaceListener
import com.carlife.mirror.aa.SurfaceVideoInput
import com.carlife.mirror.aa.TerminalSource
import com.carlife.mirror.aa.TouchPoint
import com.carlife.mirror.audio.DesktopMediaControl
import com.carlife.mirror.input.CarKeyRouter
import com.carlife.mirror.input.MainTouchRouter
import com.carlife.mirror.protocol.AppLocale
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.root.DexState
import com.carlife.mirror.root.MirrorPrefs
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 桌面/镜像源连接器：把 **主屏镜像** 接到视频管线上，取代原来的 `DelegatedDexConnector`
 * （后者在 `:delegated` 里造副屏 + 跑自带桌面）。
 *
 * 与管线的接口完全沿用旧契约，所以 `AaBridgeCore` / `BridgeHost` 一行都不用改：
 * - [AaBridgeCore.enableDesktopSurface] 拿到编码器输入面 → `onSurfaceAvailable`
 * - 这里把该 Surface 交给 root 宿主做 `SurfaceControl` 主屏镜像
 * - 车机的触摸/按键经 [AaPeer] 回到这里 → 转给宿主（uinput / input keyevent）
 *
 * 生命周期：一次 CarLife 会话一个连接器；USB 抖动由 `BridgeHost` 的 grace 兜住。
 */
internal class MirrorSourceConnector(
    context: Context,
    private val core: AaBridgeCore,
    private val onFailed: (String) -> Unit = {},
) : AaLifecycle, AaPeer, DesktopSurfaceListener, DesktopNavigation, TerminalSource {

    private val app = context.applicationContext
    private val started = AtomicBoolean()
    private val stopping = AtomicBoolean()
    private val failed = AtomicBoolean()
    private val finished = CountDownLatch(1)
    private val watchdog = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "mirror-watch").apply { isDaemon = true }
    }
    private val lifetime = Binder()
    private val touch = MainTouchRouter { action, actionIndex, ids, xs, ys ->
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            com.carlife.mirror.knob.KnobAccessibilityService.instance?.dismissAsync()
        }
        MirrorHostLink.injectTouch(action, actionIndex, ids, xs, ys)
    }

    @Volatile private var mirrorId = -1
    @Volatile private var generation = 0L
    @Volatile private var firstFrame = false
    @Volatile private var established = false
    @Volatile private var hostRequired = false
    @Volatile private var appliedGeometry: String? = null

    override val isTerminated: Boolean get() = stopping.get() || failed.get() || (hostRequired && !MirrorHostLink.connected)
    override fun start() {
        if (!started.compareAndSet(false, true) || stopping.get()) return
        DexState.error = null
        DexState.running = false
        core.onAaConnecting()
        core.peer = this
        core.enableDesktopSurface(this)
        core.desktopMedia = DesktopMediaControl(app)
        CarKeyRouter.attach(app, { code -> MirrorHostLink.sendKey(code) }, { on -> core.desktopVoiceStatus(on) })
        status(text(R.string.mirror_ph_starting))
        watchdog.scheduleWithFixedDelay({
            if (stopping.get()) return@scheduleWithFixedDelay
            try {
                core.tick()
                core.desktopVideoError?.let { fail(it) }
                if (hostRequired && !MirrorHostLink.connected) fail(text(R.string.mirror_err_host_lost))
            } catch (e: Exception) {
                fail(e.message ?: text(R.string.mirror_err_generic))
            }
        }, 500, 500, TimeUnit.MILLISECONDS)
    }

    override fun onSurfaceAvailable(gen: Long, input: SurfaceVideoInput) {
        if (stopping.get()) return
        generation = gen
        firstFrame = false
        try {
            check(MirrorHostLauncher.ensureStarted(app, HOST_WAIT_MS)) { text(R.string.mirror_err_host_unavailable) }
            check(!stopping.get()) { text(R.string.mirror_err_stopped) }
            hostRequired = true
            // 分辨率/横屏比抓屏更早生效，车机才看到满屏而不是带黑边的竖屏。
            applyDisplayIfNeeded(input.width, input.height)
            val id = MirrorHostLink.createMirror(input.surface, lifetime, input.width, input.height)
            check(id >= 0) { MirrorHostLink.lastError().ifEmpty { text(R.string.mirror_err_display) } }
            mirrorId = id
            if (!core.desktopSurfaceReady(gen)) {
                MirrorHostLink.releaseMirror(id)
                mirrorId = -1
                return
            }
            status(text(R.string.mirror_ph_ready, input.width, input.height))
            AppLog.i("MIRROR 主屏镜像 generation=$gen ${input.width}x${input.height} id=$id", false)
        } catch (e: Exception) {
            if (stopping.get()) return
            AppLog.e("MIRROR 建镜像失败", e)
            val reason = e.cause?.message ?: e.message ?: text(R.string.mirror_err_display)
            core.desktopSurfaceFailed(gen, reason)
            fail(reason)
        }
    }

    override fun onSurfaceClosing(gen: Long) {
        if (gen != generation) return
        touch.cancel()
        MirrorHostLink.releaseMirror(mirrorId)
        mirrorId = -1
        firstFrame = false
        if (!stopping.get()) status(text(R.string.mirror_ph_wait_usb))
    }

    override fun onFirstFrame(gen: Long) {
        if (stopping.get() || gen != generation) return
        firstFrame = true
        established = true
        DexState.running = true
        status("${text(R.string.mirror_ready)} · ${core.videoMode.outLabel}", false)
    }

    override fun sendTouch(action: Int, actionIndex: Int, points: List<TouchPoint>) {
        if (mirrorId < 0 || points.isEmpty()) return
        val mode = core.videoMode
        touch.feed(action, actionIndex, points, mode.outW, mode.outH, SystemClock.elapsedRealtime())
    }

    /** 车机按键：HOME 单击/双击、NAVI/MUSIC 拉起 App、语音键都在这里分派。 */
    override fun sendKey(keycode: Int) {
        CarKeyRouter.handle(keycode, SystemClock.elapsedRealtime())
    }

    /** 旋钮：焦点框连着就交给它，否则按上/下方向键走。 */
    override fun sendRotary(delta: Int) {
        val knob = com.carlife.mirror.knob.KnobAccessibilityService.instance
        if (knob != null && MirrorPrefs(app).knobEnabled && knob.rotate(delta)) return
        val key = if (delta > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
        repeat(kotlin.math.abs(delta).coerceAtMost(8)) { MirrorHostLink.sendKey(key) }
    }

    override fun requestKeyFrame() { /* 编码器自己按需请求 IDR。 */ }

    override fun showDesktop(): Boolean {
        if (mirrorId < 0 || !firstFrame) return false
        MirrorHostLink.sendKey(KeyEvent.KEYCODE_HOME)
        return true
    }

    private fun applyDisplayIfNeeded(width: Int, height: Int) {
        val prefs = MirrorPrefs(app)
        if (!prefs.autoResize) return
        val want = "${width}x$height"
        if (appliedGeometry == want) return
        appliedGeometry = want
        val density = core.videoMode.densityFor(core.densityOverride)
        DisplayTweaker.applyForCar(app, width, height, density, prefs.userRotation, prefs.keepAwake)
    }

    private fun fail(message: String) {
        if (stopping.get() || !failed.compareAndSet(false, true)) return
        DexState.error = message
        AppLog.i("MIRROR: $message")
        runCatching { onFailed(message) }
        stop {}
    }

    override fun stop(onDone: () -> Unit) {
        val first = stopping.compareAndSet(false, true)
        if (first) {
            watchdog.shutdownNow()
            touch.cancel()
            CarKeyRouter.detach()
            core.stopDesktopSurface {
                MirrorHostLink.releaseMirror(mirrorId)
                mirrorId = -1
                if (core.peer === this) core.peer = null
                core.onAaEnded(established)
                restoreDisplay()
                DexState.running = false
                DexState.error = null
                finished.countDown()
            }
        }
        Thread({
            try {
                finished.await()
                onDone()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }, "mirror-stop").apply { isDaemon = true }.start()
    }

    private fun restoreDisplay() {
        val prefs = MirrorPrefs(app)
        appliedGeometry = null
        if (prefs.autoResize && prefs.restoreOnDisconnect) DisplayTweaker.restore(app)
    }

    private fun text(id: Int, vararg args: Any): String = AppLocale.wrap(app).getString(id, *args)

    private fun status(value: String, placeholder: Boolean = true) {
        DexState.status = value
        AaState.status = value
        if (placeholder) core.showStatus(value)
        AppLog.i("MIRROR: $value")
    }

    companion object {
        private const val HOST_WAIT_MS = 15_000L
    }
}
