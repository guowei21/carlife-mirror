package com.carlife.mirror.knob

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.carlife.mirror.input.DisplayRotationMath
import com.carlife.mirror.mirror.MirrorHostLink
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.root.MirrorPrefs
import android.view.MotionEvent
import android.view.KeyEvent

/**
 * 旋钮焦点框（方案 §3.3.D）：车机旋钮/四向/OK 驱动的无障碍焦点高亮。
 *
 * 由 ksu 模块或激活流程静默开启（`enabled_accessibility_services` 追加本服务，不覆盖别的服务）。
 * 焦点来源是 `rootInActiveWindow` 的可交互叶子节点；OK 优先 `ACTION_CLICK`，节点不响应
 * （地图自绘控件常见）就回退到该节点中心打一次 uinput 触摸。
 *
 * 没有事件监听需求（不关心界面变化），只保留最小能力：`canRetrieveWindowContent`。
 */
class KnobAccessibilityService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var overlay: KnobFocusOverlay? = null
    private var nodes: List<Pair<AccessibilityNodeInfo, KnobFocusNav.Node>> = emptyList()
    private var focus = -1
    private var lastActionAt = 0L
    private val hide = Runnable { dismiss() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        runCatching { overlay = KnobFocusOverlay(this) }
        AppLog.i("KNOB 无障碍服务已连接", true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 任何真实触摸/点击都收起焦点框：用户上手了，框就该让路。
        when (event?.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> dismiss()
            else -> {}
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        dismiss()
        if (instance === this) instance = null
        AppLog.i("KNOB 无障碍服务断开", false)
        super.onDestroy()
    }

    // --- 由 CarKeyRouter / 连接器调用（主线程） ---

    /** 旋转一步；返回 true 表示焦点框接管了这次旋转。 */
    fun rotate(delta: Int): Boolean {
        if (!collect()) return false
        focus = if (focus < 0) {
            if (delta >= 0) 0 else nodes.size - 1
        } else {
            KnobFocusNav.next(nodes.size, focus, delta)
        }
        paint()
        return true
    }

    /** 四向拨杆；dx/dy 取 -1/0/1。 */
    fun move(dx: Int, dy: Int): Boolean {
        if (!collect()) return false
        val to = if (focus < 0) 0 else KnobFocusNav.direction(nodes.map { it.second }, focus, dx, dy)
        if (to < 0) return true
        focus = to
        paint()
        return true
    }

    /** OK：先无障碍点击，不行就 uinput 打点。 */
    fun ok(): Boolean {
        if (!collect() || focus !in nodes.indices) return false
        val (node, rect) = nodes[focus]
        lastActionAt = SystemClock.elapsedRealtime()
        val clicked = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
        if (!clicked) {
            AppLog.i("KNOB 节点不响应 ACTION_CLICK，回退 uinput 打点 ${rect.cx},${rect.cy}", false)
            val cx = (rect.cx).toFloat()
            val cy = (rect.cy).toFloat()
            MirrorHostLink.injectTouch(MotionEvent.ACTION_DOWN, 0, intArrayOf(0), floatArrayOf(cx), floatArrayOf(cy))
            MirrorHostLink.injectTouch(MotionEvent.ACTION_UP, 0, intArrayOf(0), floatArrayOf(cx), floatArrayOf(cy))
        }
        dismiss()
        return true
    }

    /** 返回键：让系统返回并收起焦点框。 */
    fun back(): Boolean {
        dismiss()
        return runCatching { MirrorHostLink.sendKey(KeyEvent.KEYCODE_BACK) }.getOrDefault(false)
    }

    private fun collect(): Boolean {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return false
        val found = ArrayList<Pair<AccessibilityNodeInfo, KnobFocusNav.Node>>()
        walk(root, found, 0)
        if (found.isEmpty()) {
            dismiss()
            return false
        }
        // 保持原有焦点：节点数或位置变了就重新按序找最近的一个
        val ordered = found.sortedWith(compareBy({ it.second.top / KnobFocusNav.ROW_BAND_PX }, { it.second.left }))
        if (ordered.size != nodes.size) focus = -1
        nodes = ordered
        if (focus >= nodes.size) focus = -1
        return true
    }

    private fun walk(node: AccessibilityNodeInfo?, out: MutableList<Pair<AccessibilityNodeInfo, KnobFocusNav.Node>>, depth: Int) {
        if (node == null || depth > 24 || out.size >= MAX_NODES) return
        if (node.isVisibleToUser && (node.isClickable || node.isFocusable)) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() > 8 && r.height() > 8) {
                out += node to KnobFocusNav.Node(r.left, r.top, r.right, r.bottom)
            }
        }
        for (i in 0 until node.childCount) walk(node.getChild(i), out, depth + 1)
    }

    private fun paint() {
        if (focus !in nodes.indices) return
        val rect = nodes[focus].second
        val bounds = Rect(rect.left, rect.top, rect.right, rect.bottom)
        overlay?.show(bounds)
        lastActionAt = SystemClock.elapsedRealtime()
        main.removeCallbacks(hide)
        main.postDelayed(hide, MirrorPrefs(this).knobHideMs.toLong())
    }

    fun dismiss() {
        main.removeCallbacks(hide)
        focus = -1
        overlay?.hide()
    }

    companion object {
        private const val MAX_NODES = 200

        /** 只在这个服务连着时接管旋转/拨杆；否则走方向键。 */
        @Volatile
        var instance: KnobAccessibilityService? = null
            private set

        fun connected(): Boolean = instance != null
    }
}