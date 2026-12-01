package com.carlife.mirror.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * 原生控件小工具集：卡片、行、开关、按钮。
 *
 * 不引任何第三方 UI 库，也不引 Compose —— 方案要求"极简原生四屏"，这些就够了。
 * 深色/浅色跟随主题：颜色用 `textColorPrimary` 之类系统属性，不写死。
 */
object Kit {
    fun dp(ctx: Context, value: Int): Int = (value * ctx.resources.displayMetrics.density).toInt()

    fun page(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(ctx, 16), dp(ctx, 16), dp(ctx, 16), dp(ctx, 24))
    }

    fun scroll(ctx: Context, content: View): ScrollView = ScrollView(ctx).apply {
        isFillViewport = true
        addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    fun text(ctx: Context, value: String, sizeSp: Float = 14f, bold: Boolean = false): TextView = TextView(ctx).apply {
        text = value
        textSize = sizeSp
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(ctx, 4), 0, dp(ctx, 4))
    }

    fun title(ctx: Context, value: String): TextView = text(ctx, value, 18f, true).apply {
        setPadding(0, dp(ctx, 12), 0, dp(ctx, 8))
    }

    fun section(ctx: Context, value: String): TextView = text(ctx, value, 13f, true).apply {
        setTextColor(Color.parseColor("#F2B33D"))
        setPadding(0, dp(ctx, 16), 0, dp(ctx, 4))
    }

    /** 一行"标签 : 值"。刷新时改返回值第二项的 text 即可。 */
    fun row(ctx: Context, label: String, value: String): TextView = text(ctx, "$label：$value").apply {
        setPadding(0, dp(ctx, 3), 0, dp(ctx, 3))
    }

    fun button(ctx: Context, caption: String, onClick: () -> Unit): Button = Button(ctx).apply {
        text = caption
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    fun actions(ctx: Context, vararg buttons: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.START
        for (b in buttons) addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    fun toggle(ctx: Context, label: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val caption = text(ctx, label).apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
            val sw = Switch(ctx).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, value -> onChange(value) }
            }
            setOnClickListener { sw.toggle() }
            addView(caption)
            addView(sw)
        }
    /** 单选列表：给"选 App / 选方向"用。 */
    fun chooser(ctx: Context, caption: String, options: List<Pair<String, () -> Unit>>): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(section(ctx, caption))
            for ((name, action) in options) addView(button(ctx, name, action))
        }
}