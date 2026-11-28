package com.carlife.mirror.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import com.carlife.mirror.UsbConsent
import com.carlife.mirror.root.RootShell
/**
 * Four plain pages, no Compose and no material library: status, screen, wheel, diagnostics.
 *
 * Threading rule for this file: **nothing that can block runs on the main thread.** `su` waits up to
 * 15 s for the manager prompt, so the Root indicator reads a cached flag refreshed by a worker; the
 * USB consent dialog is asynchronous by nature.
 */
class MainActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: MirrorPrefs
    private lateinit var content: LinearLayout
    private lateinit var statusText: TextView

    private var page = 0

    /** Probed once per resume on a worker; `RootShell.available()` blocks and must never run here. */
    @Volatile
    private var rootAvailable = false
        set(value) { field = value; main.post { refreshStatus() } }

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
        runCatching {
            registerReceiver(usbPermissionReceiver, IntentFilter(ACTION_USB_PERMISSION), Context.RECEIVER_NOT_EXPORTED)
        }
    }

    override fun onResume() {
        super.onResume()
        main.post(refresh)
        // The PC tool attaches while this activity is already up (manifest filter on
        // USB_ACCESSORY_ATTACHED); the system never grants permission on its own, so ask here too.
        maybeRequestUsbPermission()
        probeRootAsync()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Launched from the accessory filter: the accessory is attached right now, consent is the next step.
        maybeRequestUsbPermission()
    }

    override fun onPause() {
        main.removeCallbacks(refresh)
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbPermissionReceiver) }
        super.onDestroy()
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
        row("USB", { usbStatus() })
        row("Root", { if (rootAvailable) "可用" else "不可用" })

        section("操作")
        button("启动中转") { startRelayWithUsbPermission() }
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
        toggle("手机音频送到车机", prefs.usbAudio) { prefs.usbAudio = it }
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
                    "USB" -> usbStatus()
                    "Root" -> if (rootAvailable) "可用" else "不可用"
                    else -> null
                }
                if (value != null) v.text = "$label：$value"
            }
        }
    }

    // --- Root ---

    private fun probeRootAsync() {
        Thread({
            rootAvailable = runCatching { RootShell.available() }.getOrDefault(false)
        }, "ui-root-probe").apply { isDaemon = true; start() }
    }

    // --- USB accessory permission ---

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            val acc = if (android.os.Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY, android.hardware.usb.UsbAccessory::class.java)
            } else {
                @Suppress("DEPRECATION") intent.getParcelableExtra<android.hardware.usb.UsbAccessory>(UsbManager.EXTRA_ACCESSORY)
            }
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            AppLog.i("USB permission result granted=$granted accessory=${acc?.model}")
            if (granted && acc != null) {
                BridgeService.start(this@MainActivity)
            } else {
                CarLifeStateWire.status = "USB 权限被拒绝"
            }
        }
    }

    private fun usbStatus(): String {
        val usb = getSystemService(UsbManager::class.java) ?: return "无 USB 服务"
        val acc = usb.accessoryList.orEmpty().firstOrNull() ?: run {
            usbPermissionAsked = null
            return "未连接车机"
        }
        return if (usb.hasPermission(acc)) "已授权（${acc.model}）" else "等待授权（${acc.model}）"
    }

    /**
     * A user-installed app never holds the AOA permission until the system dialog is accepted; the
     * privileged priv-app path silently grants it via `UsbConsent`, and if that ever fails we fall
     * back to the system prompt. Always call `BridgeService.start` when permitted because the service
     * may already be alive from boot while still idle.
     */
    private fun startRelayWithUsbPermission() {
        val usb = getSystemService(UsbManager::class.java) ?: return
        val acc = usb.accessoryList.orEmpty().firstOrNull()
        if (acc == null) {
            usbPermissionAsked = null
            CarLifeStateWire.status = "未检测到车机（USB 未连接）"
            // Still start the service: it keeps the foreground identity and picks up the next attach.
            BridgeService.start(this)
            return
        }
        if (UsbConsent.ensurePermission(this, usb, acc)) {
            BridgeService.start(this)
            return
        }
        requestUsbPermission(usb, acc)
    }

    /**
     * Called whenever the activity comes to the foreground or is launched by the accessory filter.
     * Grants silently when privileged; otherwise shows the consent dialog once per attached accessory.
     */
    private fun maybeRequestUsbPermission() {
        val usb = getSystemService(UsbManager::class.java) ?: return
        val acc = usb.accessoryList.orEmpty().firstOrNull() ?: run {
            usbPermissionAsked = null
            return
        }
        if (UsbConsent.ensurePermission(this, usb, acc)) {
            BridgeService.start(this)
            return
        }
        requestUsbPermission(usb, acc)
    }

    private fun requestUsbPermission(usb: UsbManager, acc: android.hardware.usb.UsbAccessory) {
        if (usbPermissionAsked == acc) return
        usbPermissionAsked = acc
        val intent = PendingIntent.getBroadcast(
            this, 0,
            Intent(ACTION_USB_PERMISSION).setPackage(packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        runCatching { usb.requestPermission(acc, intent) }
            .onSuccess { AppLog.i("USB permission requested for ${acc.model}") }
            .onFailure { AppLog.i("USB requestPermission failed: ${it.javaClass.simpleName}") }
        CarLifeStateWire.status = "等待 USB 授权…"
    }
    /** One dialog per accessory object; a re-attach produces a new object and may ask again. */
    private var usbPermissionAsked: android.hardware.usb.UsbAccessory? = null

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

    companion object {
        private const val ACTION_USB_PERMISSION = "com.carlife.mirror.USB_PERMISSION"
    }
}
