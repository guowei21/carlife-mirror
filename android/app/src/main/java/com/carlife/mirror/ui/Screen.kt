package com.carlife.mirror.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import com.carlife.mirror.MainActivity

/** 极简屏幕栈：原生 View，500 ms 心跳刷新，返回键可被屏幕吞掉。 */
abstract class Screen(val host: MainActivity) {
    val ctx: Context get() = host
    abstract val view: View

    open fun onShow() {}
    open fun onHide() {}
    /** 每 500 ms 一次，用于刷新状态灯。 */
    open fun tick() {}
    /** true = 已处理返回键。 */
    open fun onBack(): Boolean = false
    open fun onPermissionResult() {}

    fun scrollTo(y: Int) {
        fun find(v: View): ScrollView? {
            if (v is ScrollView) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        find(view)?.let { sv -> sv.post { sv.scrollTo(0, y) } }
    }
}

val Context.isNight: Boolean
    get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

/** 界面设置（主题）。文件名 `ui` 沿用旧值，用户已存的主题选择不会丢。 */
class UiPrefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)

    var theme: String
        get() = sp.getString("theme", "system") ?: "system"
        set(v) = sp.edit().putString("theme", v).apply()
}