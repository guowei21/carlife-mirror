package com.carlife.mirror

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.carlife.mirror.aa.AaPrefs
import com.carlife.mirror.link.diag.NetProbe
import com.carlife.mirror.protocol.AppLocale
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.protocol.AppTheme
import com.carlife.mirror.ui.Actions
import com.carlife.mirror.ui.HomeScreen
import com.carlife.mirror.ui.KeyPage
import com.carlife.mirror.ui.LogPage
import com.carlife.mirror.ui.Screen
import com.carlife.mirror.ui.ScreenPage
import com.carlife.mirror.ui.UiPrefs

/**
 * 唯一 Activity：原生 View 四屏（状态/屏幕/按键/日志）+ `--es cmd` 指令入口。
 *
 * 与原版相比只保留主屏镜像需要的东西：没有引导流程、没有自更新、没有自带桌面的调试台。
 */
class MainActivity : Activity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppTheme.wrap(AppLocale.wrap(base)))
    }

    private lateinit var root: FrameLayout
    private var current: Screen? = null
    private var resumed = false
    private var backHooked = false
    private val backCallback = OnBackInvokedCallback {
        if (current?.onBack() != true) finish()
    }
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            current?.tick()
            handler.postDelayed(this, 500)
        }
    }

    private val permReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_PERMISSION) return
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            AppLog.i("配件授权结果 granted=$granted")
            if (granted) Actions.startBridge(this@MainActivity)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (AppTheme.medium) setTheme(R.style.Theme_Headswap_Medium)
        super.onCreate(savedInstanceState)
        AppLog.init(this)
        runCatching { AaPrefs(this).migrateTo30() }
        root = FrameLayout(this)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { v, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            }
            ins
        }
        setContentView(root)
        registerReceiver(permReceiver, IntentFilter(ACTION_PERMISSION), Context.RECEIVER_NOT_EXPORTED)
        AppLog.i("MainActivity 启动 action=${intent?.action} SDK=${Build.VERSION.SDK_INT} ${Build.MANUFACTURER} ${Build.MODEL}")

        showHome()
        handleIntent(intent, "启动")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AppLog.i("MainActivity onNewIntent action=${intent.action}")
        handleIntent(intent, "新 intent")
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        isForeground = true
        current?.onShow()
        handler.post(refresh)
    }

    override fun onPause() {
        resumed = false
        isForeground = false
        handler.removeCallbacks(refresh)
        current?.onHide()
        super.onPause()
    }

    override fun onDestroy() {
        if (backHooked && Build.VERSION.SDK_INT >= 33) {
            runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback) }
            backHooked = false
        }
        runCatching { unregisterReceiver(permReceiver) }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (current?.onBack() == true) return
        super.onBackPressed()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        current?.onPermissionResult()
        if (requestCode == REQ_LOCAL_NETWORK) AppLog.i("ACCESS_LOCAL_NETWORK: ${NetProbe.localNetworkGranted(this)}")
    }

    // --- 四屏导航 ---

    private fun show(screen: Screen) {
        current?.onHide()
        current = screen
        updateBackHook(screen !is HomeScreen)
        root.removeAllViews()
        root.addView(screen.view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (resumed) screen.onShow()
    }

    private fun updateBackHook(intercept: Boolean) {
        if (Build.VERSION.SDK_INT < 33 || backHooked == intercept) return
        runCatching {
            if (intercept) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
            else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback)
            backHooked = intercept
        }
    }
    fun showHome() = show(HomeScreen(this))
    fun showScreen() = show(ScreenPage(this))
    fun showKeys() = show(KeyPage(this))
    fun showLog() = show(LogPage(this))

    // --- 指令 ---

    private fun handleIntent(intent: Intent?, reason: String) {
        val cmd = intent?.getStringExtra(EXTRA_CMD)
        if (intent != null && cmd != null) {
            intent.removeExtra(EXTRA_CMD)
            if (!BuildConfig.DEBUG && cmd !in RELEASE_CMDS) {
                AppLog.i("release 构建拒绝指令: $cmd")
                return
            }
            AppLog.i("指令: $cmd")
            when (cmd) {
                "net_probe" -> NetProbe.run(this, intent.getIntExtra("seconds", 20), intent.getStringExtra("to"))
                "start" -> Actions.startBridge(this)
                "stop" -> Actions.stopBridge(this)
                "scan" -> Actions.scan(this, "cmd")
                "host" -> Actions.startHost(this)
                "wake" -> Actions.wake(this)
                "selfcheck" -> Actions.selfCheck(this)
                "transcode_test" -> Actions.transcodeTest(this, intent.getStringExtra("opts") ?: "")
                "screen_home" -> showHome()
                "screen_display" -> showScreen()
                "screen_keys" -> showKeys()
                "screen_log" -> showLog()
                "theme" -> {
                    AppTheme.set(this, intent.getStringExtra("mode") ?: AppTheme.SYSTEM)
                    recreate()
                }
                else -> AppLog.i("未知指令 '$cmd'（scan/start/stop/host/wake/selfcheck/transcode_test/screen_*/theme）")
            }
            if (intent.hasExtra("scroll_y")) current?.scrollTo(intent.getIntExtra("scroll_y", 0))
            return
        }
        if (intent?.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED) {
            val acc = accessoryFromIntent(intent)
            AppLog.i("== USB_ACCESSORY_ATTACHED ${if (acc != null) describe(acc) else "（无配件）"}")
        }
        Actions.scan(this, reason)
    }

    @Suppress("DEPRECATION")
    private fun accessoryFromIntent(intent: Intent): UsbAccessory? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
        else intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY)

    companion object {
        const val ACTION_PERMISSION = "com.carlife.mirror.USB_PERMISSION"
        const val EXTRA_CMD = "cmd"
        private const val REQ_LOCAL_NETWORK = 37
        private val RELEASE_CMDS = setOf("start", "stop")

        @Volatile
        var isForeground: Boolean = false
            private set

        /** 配件全字段一行（序列号无权限时抛 SecurityException）。 */
        fun describe(a: UsbAccessory): String {
            val serial = try { "\"${a.serial}\"" } catch (_: SecurityException) { "（无权限）" }
            return "manufacturer=\"${a.manufacturer}\" model=\"${a.model}\" description=\"${a.description}\" " +
                "version=\"${a.version}\" uri=\"${a.uri}\" serial=$serial"
        }
    }
}