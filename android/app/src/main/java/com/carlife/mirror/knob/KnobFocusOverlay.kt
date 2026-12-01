package com.carlife.mirror.knob

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.WindowManager

/**
 * 焦点高亮框：挂在无障碍服务自己的 `TYPE_ACCESSIBILITY_OVERLAY` 窗口上。
 *
 * 为什么不用普通悬浮窗：无障碍覆盖层不需要 `SYSTEM_ALERT_WINDOW`，且天然不拦截输入
 * （`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE`），不会把车机的触摸吃掉。
 */
internal class KnobFocusOverlay(private val ctx: Context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.parseColor("#F2B33D")
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#33F2B33D")
    }

    private val view = object : View(ctx) {
        var rect: Rect? = null
        override fun onDraw(canvas: Canvas) {
            val r = rect ?: return
            val f = RectF(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())
            val radius = 12f
            canvas.drawRoundRect(f, radius, radius, fill)
            canvas.drawRoundRect(f, radius, radius, paint)
        }
    }

    private var added = false

    fun show(rect: Rect) {
        view.rect = rect
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT,
        ).apply {
            title = "CarLifeKnobOverlay"
        }
        val wm = ctx.getSystemService(WindowManager::class.java)
        if (!added) {
            runCatching { wm.addView(view, params) }
                .onSuccess { added = true }
                .onFailure { com.carlife.mirror.protocol.AppLog.e("KNOB 叠加层添加失败", it) }
        }
        view.invalidate()
    }

    fun hide() {
        if (!added) return
        runCatching { ctx.getSystemService(WindowManager::class.java).removeView(view) }
            .onFailure { com.carlife.mirror.protocol.AppLog.e("KNOB 叠加层移除失败", it) }
        added = false
        view.rect = null
    }
}