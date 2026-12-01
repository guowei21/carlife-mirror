package com.carlife.mirror.input

import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import com.carlife.mirror.BridgeService
import com.carlife.mirror.knob.KnobAccessibilityService
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.root.MirrorPrefs

/**
 * 物理按键 / 旋钮路由器：把车机送来的键位分派到主屏（display 0）。
 *
 * 分派规则（方案 §3.3.C）：
 * - 普通键（播放暂停 / 切歌 / 接挂电话）→ 宿主注入原键位；
 * - 四向 DPAD / OK / BACK：若 [MirrorPrefs.knobEnabled] 开启且无障碍服务在线，由 [KnobAccessibilityService]
 *   移动/高亮/点击/收起焦点框；否则直接回退到宿主注入原键位；
 * - HOME：单击回系统桌面；[MirrorPrefs.doubleHomeToCarMenu] 打开时 700 ms 内双击 → 车机原厂菜单（CarLife `GO_TO_DESKTOP`）；
 * - NAVI(`65538`) / MUSIC(`209`)：按设置拉起指定包名；
 * - 语音键（`KEYCODE_SEARCH` / `0x21`）：发 `KEYCODE_ASSIST` 并同步 CarLife `MODULE_VR` 状态（500 ms 去抖）。
 */
object CarKeyRouter {
    /** 车机厂商自定义键值（不是 Android keycode）。 */
    const val KEYCODE_NAVI = 65538
    const val KEYCODE_MUSIC = 209
    private const val DOUBLE_HOME_MS = 700L
    private const val VOICE_DEBOUNCE_MS = 500L

    private var ctx: Context? = null
    /** 宿主按键注入：返回 false 表示宿主不在，调用方忽略即可。 */
    @Volatile private var injector: ((Int) -> Boolean)? = null
    /** 语音键回调：true = 语音会话开始（MODULE_VR），false = 结束。 */
    @Volatile private var voiceSink: ((Boolean) -> Unit)? = null
    @Volatile private var lastHomeAt = 0L
    @Volatile private var lastVoiceAt = 0L

    fun attach(context: Context, inject: (Int) -> Boolean, voice: (Boolean) -> Unit) {
        ctx = context.applicationContext
        injector = inject
        voiceSink = voice
    }

    fun detach() {
        ctx = null
        injector = null
        voiceSink = null
    }

    /** @return true = 已处理（或已确认吞掉），false = 宿主不可用。 */
    fun handle(keycode: Int, nowMs: Long): Boolean {
        val context = ctx ?: return false
        val prefs = MirrorPrefs(context)
        val knob = if (prefs.knobEnabled) KnobAccessibilityService.instance else null
        when (keycode) {
            KEYCODE_NAVI -> {
                val pkg = prefs.navPackage
                if (pkg == null) AppLog.i("KEY NAVI: 未绑定导航 App", false) else launch(context, pkg)
                return true
            }
            KEYCODE_MUSIC -> {
                val pkg = prefs.musicPackage
                if (pkg == null) AppLog.i("KEY MUSIC: 未绑定音乐 App", false) else launch(context, pkg)
                return true
            }
            KeyEvent.KEYCODE_SEARCH, 0x21 -> {
                if (nowMs - lastVoiceAt in 0 until VOICE_DEBOUNCE_MS) {
                    AppLog.i("KEY 语音键防抖忽略 (${nowMs - lastVoiceAt} ms)", false)
                    return true
                }
                lastVoiceAt = nowMs
                voiceSink?.invoke(true)
                AppLog.i("KEY 语音键 -> KEYCODE_ASSIST", false)
                return inject(context, KeyEvent.KEYCODE_ASSIST)
            }
            KeyEvent.KEYCODE_HOME -> {
                knob?.dismissAsync()
                val double = prefs.doubleHomeToCarMenu && nowMs - lastHomeAt in 1..DOUBLE_HOME_MS
                lastHomeAt = nowMs
                if (double) {
                    AppLog.i("KEY HOME 双击 -> 车机原厂菜单", true)
                    BridgeService.requestHuDesktop(context)
                    return true
                }
                return inject(context, KeyEvent.KEYCODE_HOME)
            }
            KeyEvent.KEYCODE_DPAD_UP -> if (knob != null && knob.move(0, -1)) return true
            KeyEvent.KEYCODE_DPAD_DOWN -> if (knob != null && knob.move(0, 1)) return true
            KeyEvent.KEYCODE_DPAD_LEFT -> if (knob != null && knob.move(-1, 0)) return true
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (knob != null && knob.move(1, 0)) return true
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (knob != null && knob.ok()) return true
            KeyEvent.KEYCODE_BACK -> if (knob != null && knob.back()) return true
        }
        return inject(context, keycode)
    }

    /** 语音会话结束（车机 `MODULE_STATUS` 的 VR 归零）。 */
    fun voiceEnded() {
        voiceSink?.invoke(false)
    }

    private fun inject(context: Context, keycode: Int): Boolean {
        val sink = injector
        if (sink == null) {
            AppLog.i("KEY $keycode: 宿主未连接，忽略", false)
            return false
        }
        return sink(keycode)
    }
    private fun launch(context: Context, pkg: String) {
        try {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (intent == null) {
                AppLog.i("KEY 拉起 $pkg: 没有启动入口", false)
                return
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            context.startActivity(intent)
            AppLog.i("KEY 拉起 $pkg", true)
        } catch (e: Exception) {
            AppLog.e("KEY 拉起 $pkg 失败", e)
        }
    }
}
