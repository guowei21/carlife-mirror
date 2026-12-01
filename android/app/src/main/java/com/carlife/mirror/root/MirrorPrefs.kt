package com.carlife.mirror.root

import android.content.Context
import android.content.SharedPreferences

/**
 * 主屏镜像方案自己的设置存储（文件名 `mirror.xml`）。
 *
 * 为什么要单独一份：`aa`（视频/音频）与 `headswap_dex`（旧桌面）两份 prefs 会被 ksu 模块的
 * `common.sh` 按字面读键值（`usbAudio` / `vdm_host_android16`），这里不动它们，避免断链。
 * 键名一经发布就是外部契约（shell 脚本、诊断脚本、用户已存设置），只增不改。
 */
class MirrorPrefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 连上车机后自动改主屏分辨率 + 锁横屏。 */
    var autoResize: Boolean
        get() = sp.getBoolean("auto_resize", true)
        set(v) = sp.edit().putBoolean("auto_resize", v).apply()

    /** 断开后还原手机原始分辨率/方向（拆屏专机可以关掉，全天候保持车机分辨率）。 */
    var restoreOnDisconnect: Boolean
        get() = sp.getBoolean("restore_on_disconnect", true)
        set(v) = sp.edit().putBoolean("restore_on_disconnect", v).apply()

    /** 拆屏防休眠套件：stayon + screen_off_timeout + 白名单。 */
    var keepAwake: Boolean
        get() = sp.getBoolean("keep_awake", true)
        set(v) = sp.edit().putBoolean("keep_awake", v).apply()

    /** 横屏方向：1 = 90°（默认，音量键朝上），3 = 270°。 */
    var userRotation: Int
        get() = sp.getInt("user_rotation", 1).let { if (it == 3) 3 else 1 }
        set(v) = sp.edit().putInt("user_rotation", if (v == 3) 3 else 1).apply()

    /** 车机 NAVI 键拉起的包名；null = 未绑定。 */
    var navPackage: String?
        get() = sp.getString("nav_package", null)
        set(v) = sp.edit().putString("nav_package", v).apply()

    /** 车机 MUSIC 键拉起的包名；null = 未绑定。 */
    var musicPackage: String?
        get() = sp.getString("music_package", null)
        set(v) = sp.edit().putString("music_package", v).apply()

    /** 双击 HOME（700 ms 内两次）回退到车机原厂菜单。 */
    var doubleHomeToCarMenu: Boolean
        get() = sp.getBoolean("double_home_car_menu", true)
        set(v) = sp.edit().putBoolean("double_home_car_menu", v).apply()

    /** 无障碍旋钮焦点框。 */
    var knobEnabled: Boolean
        get() = sp.getBoolean("knob_enabled", false)
        set(v) = sp.edit().putBoolean("knob_enabled", v).apply()

    /** 焦点框闲置隐藏时间（毫秒）。 */
    var knobHideMs: Int
        get() = sp.getInt("knob_hide_ms", 8000)
        set(v) = sp.edit().putInt("knob_hide_ms", v.coerceIn(2000, 30000)).apply()

    /** 连到车机就自启服务（USB 插入时由系统拉起，此处只管无线自动模式）。 */
    var autoStart: Boolean
        get() = sp.getBoolean("auto_start", true)
        set(v) = sp.edit().putBoolean("auto_start", v).apply()

    /** 右缘双指上下滑调音量。 */
    var volumeSwipe: Boolean
        get() = sp.getBoolean("volume_swipe", true)
        set(v) = sp.edit().putBoolean("volume_swipe", v).apply()

    /** 记录上次成功的镜像几何，便于诊断页显示。 */
    var lastGeometry: String?
        get() = sp.getString("last_geometry", null)
        set(v) = sp.edit().putString("last_geometry", v).apply()

    companion object {
        const val FILE = "mirror"
        /** 拆屏专机：开机由 ksu 模块读取，决定是否套用防休眠。 */
        const val KEY_KEEP_AWAKE = "keep_awake"
    }
}
