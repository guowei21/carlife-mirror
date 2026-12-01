package com.carlife.mirror.input

import android.view.MotionEvent
import com.carlife.mirror.aa.TouchPoint
import com.carlife.mirror.protocol.AppLog

/**
 * 主屏触摸路由：把 CarLife 送来的触点序列校验后交给 root 宿主注入（`/dev/uinput`）。
 *
 * 与旧方案的区别：旧方案每个副屏开一个 uinput 设备并登记 displayId；主屏镜像只有一个 display 0，
 * 因此这里不做显示映射，只做三件事：
 * 1. 触点序列合法性校验（[DesktopTouchState]，非法包直接丢，避免 Android 卡在半个手势里）；
 * 2. 非法/超限坐标夹到内容帧内；
 * 3. 一次手势内出现的"重复 DOWN"过滤（部分车机触摸屏固件会重发 DOWN）。
 */
internal class MainTouchRouter(private val sink: (action: Int, actionIndex: Int, ids: IntArray, xs: FloatArray, ys: FloatArray) -> Unit) {
    private var downAt = 0L
    private var touching = false

    /** @return true = 已转交给宿主。 */
    fun feed(action: Int, actionIndex: Int, points: List<TouchPoint>, contentW: Int, contentH: Int, nowMs: Long): Boolean {
        if (points.isEmpty() || points.size > UinputTouchEvents.MAX_SLOTS) return false
        if (contentW <= 1 || contentH <= 1) return false
        val ids = points.map { it.id }.toIntArray()
        val xs = FloatArray(points.size) { points[it].x.coerceIn(0, contentW - 1).toFloat() }
        val ys = FloatArray(points.size) { points[it].y.coerceIn(0, contentH - 1).toFloat() }
        if (runCatching { DesktopTouchState.validate(action, actionIndex, ids, xs, ys) }.isFailure) {
            AppLog.i("TOUCH 丢弃非法触点包 action=$action idx=$actionIndex n=${points.size}", false)
            return false
        }
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                if (touching) {
                    // 上一次手势没有收到 UP：先补一个 CANCEL，否则 Android 会把两次手势粘在一起。
                    sink(MotionEvent.ACTION_CANCEL, 0, ids, xs, ys)
                }
                touching = true
                downAt = nowMs
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touching = false
        }
        if (touching && nowMs - downAt > STALE_GESTURE_MS) {
            AppLog.i("TOUCH 手势超时 ${nowMs - downAt} ms，重置", false)
            touching = false
        }
        sink(action, actionIndex, ids, xs, ys)
        return true
    }

    fun cancel() {
        if (!touching) return
        touching = false
        sink(MotionEvent.ACTION_CANCEL, 0, intArrayOf(0), floatArrayOf(0f), floatArrayOf(0f))
    }

    companion object {
        /** 一次手势最长存活时间：超过视为车机丢包，强制重置，避免触摸"粘住"。 */
        const val STALE_GESTURE_MS = 10_000L
    }
}
