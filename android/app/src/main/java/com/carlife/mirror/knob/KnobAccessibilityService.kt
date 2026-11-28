package com.carlife.mirror.knob

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RoundRectShape
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.carlife.mirror.AppLog
import com.carlife.mirror.CarLifeStateWire
import com.carlife.mirror.ui.MirrorPrefs

/**
 * Hardware wheel focus ring over any launcher.
 *
 * The previous generation only worked with its own Compose launcher, because the ring was drawn by
 * Compose focus. Here the ring is a real overlay driven by the accessibility tree: every visible
 * clickable node becomes a target, the wheel walks them in reading order, the D-pad tilts jump
 * geometrically, and OK clicks the node - falling back to a root-injected tap for apps whose custom
 * widgets ignore `performAction`.
 *
 * The overlay uses the service's own `TYPE_ACCESSIBILITY_OVERLAY` window, so no "draw over other apps"
 * permission is ever requested.
 */
class KnobAccessibilityService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: MirrorPrefs

    private var overlay: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var overlayAttached = false

    /** Targets in the order the wheel walks them (reading order with a row tolerance). */
    private val targets = ArrayList<KnobFocusNav.Rect>()
    private var nodes = ArrayList<AccessibilityNodeInfo>()
    private var current: KnobFocusNav.Rect? = null
    private var visible = false
    private var lastMoveMs = 0L

    /** Injected by the input path so the ring can fall back to a real tap. */
    @Volatile
    var tapInjector: ((x: Int, y: Int) -> Unit)? = null

    private val hideTick = object : Runnable {
        override fun run() {
            if (!visible) return
            if (SystemClock.uptimeMillis() - lastMoveMs >= prefs.knobHideSeconds * 1000L) hide()
            else main.postDelayed(this, 1000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = MirrorPrefs(this)
        CarLifeStateWire.knobStatus = "已启用"
        AppLog.i("KNOB service connected")
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!visible) return
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> refreshTargets()
        }
    }

    override fun onInterrupt() = hide()

    override fun onUnbind(intent: Intent?): Boolean {
        hide()
        instance = null
        CarLifeStateWire.knobStatus = "未启用"
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        hide()
        instance = null
        super.onDestroy()
    }

    // --- public API (safe from any thread; hops to the main thread) ---

    private fun ensureOnMain(block: () -> Boolean): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        var result = false
        val latch = java.util.concurrent.CountDownLatch(1)
        main.post { result = block(); latch.countDown() }
        runCatching { latch.await(500, java.util.concurrent.TimeUnit.MILLISECONDS) }
        return result
    }

    /** Wheel step: +1 clockwise, -1 counter-clockwise. True when the ring consumed it. */
    fun rotate(delta: Int): Boolean = ensureOnMain {
        if (!prefs.knobRing) return@ensureOnMain false
        if (!visible) { reveal(); return@ensureOnMain true }
        val dir = if (delta > 0) KnobFocusNav.Direction.NEXT else KnobFocusNav.Direction.PREVIOUS
        val next = KnobFocusNav.move(targets, current, dir) ?: return@ensureOnMain false
        current = next
        draw(next)
        true
    }

    /** D-pad tilt. True when the ring consumed it. */
    fun tilt(direction: KnobFocusNav.Direction): Boolean = ensureOnMain {
        if (!prefs.knobRing) return@ensureOnMain false
        if (!visible) { reveal(); return@ensureOnMain true }
        val from = current ?: targets.firstOrNull() ?: return@ensureOnMain false
        val next = KnobFocusNav.move(targets, from, direction) ?: return@ensureOnMain false
        current = next
        draw(next)
        true
    }

    /** OK press: click the highlighted node, or reveal the ring if it is hidden. */
    fun press(): Boolean = ensureOnMain {
        if (!prefs.knobRing) return@ensureOnMain false
        if (!visible) { reveal(); return@ensureOnMain true }
        val rect = current ?: return@ensureOnMain false
        val node = nodeAt(rect)
        val clicked = node?.let { n -> runCatching { n.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false) } ?: false
        if (!clicked) tapInjector?.invoke(rect.cx, rect.cy)
        AppLog.i("KNOB OK on ${node?.className ?: "rect"} clicked=$clicked", false)
        hide()
        true
    }

    /** A physical touch on the head unit screen hides the ring. */
    fun onUserTouch() = ensureOnMain { if (visible) hide(); true }

    // --- internals (main thread only) ---

    private fun reveal() {
        if (!refreshTargets()) return
        current = KnobFocusNav.move(targets, null, KnobFocusNav.Direction.NEXT) ?: return
        visible = true
        draw(current!!)
        main.removeCallbacks(hideTick)
        main.postDelayed(hideTick, 1000)
        AppLog.i("KNOB ring shown: ${targets.size} targets", false)
    }

    /** AccessibilityService has no `windowManager` property (that is Activity-only); fetch it once. */
    private val wm: WindowManager by lazy { getSystemService(WindowManager::class.java) }

    private fun hide() {
        visible = false
        main.removeCallbacks(hideTick)
        if (overlayAttached) {
            overlay?.let { runCatching { wm.removeView(it) } }
            overlayAttached = false
        }
        overlay = null
        overlayParams = null
        targets.clear()
        nodes.forEach { runCatching { it.recycle() } }
        nodes.clear()
        current = null
    }

    /** Re-read the active window. False when there is nothing to focus. */
    private fun refreshTargets(): Boolean {
        targets.clear()
        nodes.forEach { runCatching { it.recycle() } }
        nodes = ArrayList()
        val root = rootInActiveWindow ?: return false
        collect(root, 0)
        // Reading order (row tolerance, then left to right) is the order the wheel walks. Do not re-sort
        // afterwards: a plain cy/cx sort would break the row tolerance KnobFocusNav just applied.
        val ordered = KnobFocusNav.order(targets)
        targets.clear()
        targets.addAll(ordered)
        if (current != null && targets.none { it.sameAs(current!!) }) current = null
        return targets.isNotEmpty()
    }

    private fun collect(node: AccessibilityNodeInfo, depth: Int) {
        if (depth > 40) return
        if (node.isVisibleToUser && (node.isClickable || node.isFocusable)) {
            val r = Rect()
            node.getBoundsInScreen(r)
            val rect = KnobFocusNav.Rect(r.left, r.top, r.right, r.bottom)
            if (KnobFocusNav.usable(rect)) {
                targets += rect
                nodes += AccessibilityNodeInfo.obtain(node)
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, depth + 1)
        }
    }

    private fun nodeAt(rect: KnobFocusNav.Rect): AccessibilityNodeInfo? {
        val r = Rect()
        for (n in nodes) {
            n.getBoundsInScreen(r)
            if (r.left == rect.left && r.top == rect.top && r.right == rect.right && r.bottom == rect.bottom) return n
        }
        return null
    }

    private fun draw(rect: KnobFocusNav.Rect) {
        lastMoveMs = SystemClock.uptimeMillis()
        val v = overlay ?: createOverlay().also { overlay = it }
        val p = overlayParams ?: createParams().also { overlayParams = it }
        p.x = rect.left
        p.y = rect.top
        p.width = rect.width
        p.height = rect.height
        if (!overlayAttached) {
            runCatching { wm.addView(v, p) }
                .onSuccess { overlayAttached = true }
                .onFailure { AppLog.i("KNOB overlay add failed: ${it.javaClass.simpleName}") }
        } else {
            runCatching { wm.updateViewLayout(v, p) }
        }
    }

    private fun createOverlay(): View {
        val shape = RoundRectShape(FloatArray(8) { 24f }, null, null)
        val drawable = ShapeDrawable(shape).apply {
            // Paint has no separate stroke colour: with style = STROKE the outline is drawn in `color`.
            paint.apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 6f
                color = Color.parseColor("#FF7FD1AE")
                isAntiAlias = true
            }
        }
        return View(this).apply { background = drawable }
    }

    private fun createParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        0, 0,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
    }

    companion object {
        @Volatile
        var instance: KnobAccessibilityService? = null
            private set

        fun rotate(delta: Int): Boolean = instance?.rotate(delta) ?: false
        fun tilt(direction: KnobFocusNav.Direction): Boolean = instance?.tilt(direction) ?: false
        fun press(): Boolean = instance?.press() ?: false
        fun userTouch() { instance?.onUserTouch() }

        /** True when the service is enabled in Settings (bound or not). */
        fun enabled(context: Context): Boolean {
            val expected = "${context.packageName}/com.carlife.mirror.knob.KnobAccessibilityService"
            val enabled = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }
}
