package com.carlife.mirror.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.carlife.mirror.AppLog
import com.carlife.mirror.BridgeService
import com.carlife.mirror.CarLifeStateWire
import com.carlife.mirror.R
import com.carlife.mirror.RootMaintainer
import com.carlife.mirror.root.RootShell

/**
 * Four plain pages, no Compose and no material library: status, screen, wheel, diagnostics.
 *
 * Built programmatically on purpose. The relay has to be usable from a phone whose panel may already be
 * removed (screenshots over adb, head unit mirror), so the UI stays a single scrollable column of native
 * widgets with zero custom drawing.
 */
class MainActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: MirrorPrefs
    private lateinit var content: LinearLayout
    private lateinit var statusText: TextView

    private var page = 0

    private val refresh = object : Runnable {
        override fun run() {
            refreshStatus()
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLog.init(this)
        prefs = MirrorPrefs(this)
        captureNaturalPanel()
        buildUi()
        present(0)
    }

    override fun onResume() {
        super.onResume()
        main.post(refresh)
    }

    override fun onPause() {
        main.removeCallbacks(refresh)
        super.onPause()
    }

    // --- layout ---

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F14"))
        }

        statusText = TextView(this).apply {
            setTextColor(Color.parseColor("#F2F5F7"))
            textSize = 15f
            setPadding(dp(16), dp(14), dp(16), dp(10))
            text = getString(R.string.app_name)
        }
        root.addView(statusText)

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), 0, dp(8), dp(6))
        }
        val titles = listOf("状态", "屏幕", "旋钮", "诊断")
        tabs.addView(tabButton(titles[0]) { present(0) }, weight())
        tabs.addView(tabButton(titles[1]) { present(1) }, weight())
        tabs.addView(tabButton(titles[2]) { present(2) }, weight())
        tabs.addView(tabButton(titles[3]) { present(3) }, weight())
        root.addView(tabs)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(root)
    }

    private fun present(index: Int) {
        page = index
        content.removeAllViews()
        when (index) {
            0 -> pageStatus()
            1 -> pageScreen()
            2 -> pageWheel()
            else -> pageDiag()
        }
    }

    // --- pages ---

    private fun pageStatus() {
        section("中转状态")
        row("CarLife", { CarLifeStateWire.status })
        row("镜像", { CarLifeStateWire.mirrorStatus })
        row("音频", { CarLifeStateWire.audioStatus })
        row("旋钮", { CarLifeStateWire.knobStatus })
        row("Root", { if (RootShell.available()) "可用" else "不可用" })

        section("操作")
        button("启动中转") { BridgeService.start(this) }
        button("停止中转") { BridgeService.stop(this) }
        button("应用 Root 基线") {
            Thread({ RootMaintainer.ensureBaselineSync(this) }, "ui-root-baseline").start()
        }
    }

    private fun pageScreen() {
        section("主屏适配")
        toggle("连车机时自动改分辨率并锁横屏", prefs.autoFitPanel) { prefs.autoFitPanel = it }
        toggle("断开车机后还原原始分辨率", prefs.restoreOnDisconnect) { prefs.restoreOnDisconnect = it }
        toggle("拆屏常亮（不休眠）", prefs.noSleep) {
            prefs.noSleep = it
            Thread({ RootMaintainer.ensureBaselineSync(this) }, "ui-nosleep").start()
        }
        row("面板旋转", { if (prefs.panelRotation == 3) "270°" else "90°" })
        button("切换面板旋转") {
            prefs.panelRotation = if (prefs.panelRotation == 3) 1 else 3
            present(page)
        }
        row("自然分辨率", { "${prefs.naturalWidth} × ${prefs.naturalHeight}" })
        button("还原主屏") { RootMaintainer.restorePanelAsync(this) }
    }

    private fun pageWheel() {
        section("旋钮焦点框")
        toggle("启用无障碍焦点框", prefs.knobRing) { prefs.knobRing = it }
        toggle("用 TAB 方式移动焦点", prefs.knobUseTabs) { prefs.knobUseTabs = it }
        toggle("双击 HOME 回到车机菜单", prefs.doubleHomeToHeadUnit) { prefs.doubleHomeToHeadUnit = it }
        toggle("右缘双指滑动调音量", prefs.volumeSwipe) { prefs.volumeSwipe = it }
        row("焦点框隐藏时间", { "${prefs.knobHideSeconds} 秒" })
        button("打开无障碍设置") {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        section("快捷键绑定")
        row("NAVI", { prefs.naviPackage ?: "未绑定" })
        row("MUSIC", { prefs.musicPackage ?: "未绑定" })
        button("输入 NAVI 包名") { promptPackage(navi = true) }
        button("输入 MUSIC 包名") { promptPackage(navi = false) }
    }

    private fun pageDiag() {
        section("日志")
        button("分享最近日志") { shareLog() }
        button("清空日志") { AppLog.clearRing(); present(page) }
        section("自检")
        button("测试主屏分辨率切换") {
            Thread({ RootMaintainer.ensureBaselineSync(this) }, "ui-selftest").start()
        }
        section("最近日志")
        val tail = TextView(this).apply {
            setTextColor(Color.parseColor("#9FB0C0"))
            textSize = 12f
            text = AppLog.lastLines().takeLast(60).joinToString("\n").ifEmpty { "（空）" }
            setTextIsSelectable(true)
        }
        content.addView(tail)
    }
    // --- helpers ---

    private fun section(title: String) {
        content.addView(TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#7FD1AE"))
            textSize = 13f
            setPadding(0, dp(16), 0, dp(6))
        })
    }

    private fun row(label: String, value: () -> String) {
        content.addView(TextView(this).apply {
            text = "$label：${value()}"
            setTextColor(Color.parseColor("#DCE5EC"))
            textSize = 15f
            setPadding(0, dp(6), 0, dp(6))
            tag = label
            isSingleLine = false
        })
    }

    private fun toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val sw = Switch(this).apply {
            text = label
            isChecked = checked
            setTextColor(Color.parseColor("#DCE5EC"))
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        content.addView(sw)
    }

    private fun button(label: String, onTap: () -> Unit) {
        content.addView(Button(this).apply {
            text = label
            setOnClickListener { onTap() }
        })
    }

    private fun tabButton(label: String, onTap: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = 13f
        setOnClickListener { onTap() }
    }

    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun refreshStatus() {
        statusText.text = getString(R.string.app_name) + " · " + CarLifeStateWire.status
        for (i in 0 until content.childCount) {
            val v = content.getChildAt(i)
            if (v is TextView && v.tag is String) {
                val label = v.tag as String
                val value = when (label) {
                    "CarLife" -> CarLifeStateWire.status
                    "镜像" -> CarLifeStateWire.mirrorStatus
                    "音频" -> CarLifeStateWire.audioStatus
                    "旋钮" -> CarLifeStateWire.knobStatus
                    else -> null
                }
                if (value != null) v.text = "$label：$value"
            }
        }
    }

    /** Capture the panel size once, before any `wm size` override exists. */
    private fun captureNaturalPanel() {
        if (prefs.naturalWidth > 0 && prefs.naturalHeight > 0) return
        val dm = resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        prefs.naturalWidth = minOf(w, h)
        prefs.naturalHeight = maxOf(w, h)
        AppLog.i("PANEL natural ${prefs.naturalWidth}x${prefs.naturalHeight}")
    }

    private fun promptPackage(navi: Boolean) {
        val input = android.widget.EditText(this).apply {
            setText(if (navi) prefs.naviPackage.orEmpty() else prefs.musicPackage.orEmpty())
            hint = "com.example.app"
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(if (navi) "NAVI 包名" else "MUSIC 包名")
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val value = input.text.toString().trim()
                if (navi) prefs.naviPackage = value else prefs.musicPackage = value
                present(page)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun shareLog() {
        val text = AppLog.lastLines().takeLast(400).joinToString("\n")
        if (text.isEmpty()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching { startActivity(Intent.createChooser(send, "分享日志")) }
    }
}
