// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.carlife.mirror.root

import android.content.Context
import com.carlife.mirror.aa.CarPreset
import com.carlife.mirror.aa.DesktopGeometryPolicy
import com.carlife.mirror.aa.FpsSetting

/** AUTO = по пресету машины; LIMITED/FULL - ручной выбор, работает на любой машине. */
enum class VideoRangeMode { AUTO, LIMITED, FULL }

/** Desktop preferences are separate from the AA / bridge settings. */
class DexPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("headswap_dex", Context.MODE_PRIVATE)
    private val aaPrefs = context.getSharedPreferences("aa", Context.MODE_PRIVATE)
    /**
     * Звук рабочего стола по USB/Wi-Fi (ADR 0025): тот же переключатель «Звук через Headswap», что в режиме AA
     * (ключ usbAudio в prefs "aa"). Выключен - звук по Bluetooth. Старый ключ desktop_usb_playback_audio не читаем.
     */
    var usbPlaybackAudio: Boolean
        get() = aaPrefs.getBoolean("usbAudio", true)
        set(value) { aaPrefs.edit().putBoolean("usbAudio", value).apply() }
    /** Only Android Desktop is available here; any other stored value falls back to it. */
    var desktopMode: Int
        get() = prefs.getInt("desktop_mode", DesktopModePolicy.ANDROID_DESKTOP).let {
            if (it == DesktopModePolicy.ANDROID_DESKTOP) it else DesktopModePolicy.ANDROID_DESKTOP
        }
        set(value) {
            DesktopModePolicy.requireMode(value)
            prefs.edit().putInt("desktop_mode", value).apply()
        }
    /** Zero selects proportional DPI (DesktopGeometryPolicy.density: клавиатура не делится пополам). */
    var desktopDensity: Int
        get() = prefs.getInt("desktop_density", 0).let {
            if (it == 0) 0 else it.coerceIn(DesktopGeometryPolicy.MIN_DENSITY, DesktopGeometryPolicy.MAX_DENSITY)
        }
        set(value) { if (value != 0) DesktopGeometryPolicy.requireDensity(value); prefs.edit().putInt("desktop_density", value).apply() }
    /** Сторонний лаунчер «пакет/класс» в дочернем окне над нашей панелью навигации (LauncherActivity всегда на ГУ); null - Headswap. */
    var desktopComponent: String?
        get() = prefs.getString("desktop_component", null)
        set(value) { prefs.edit().putString("desktop_component", value).apply() }
    /** «Хост VirtualDevice на Android 16» (Для разработчиков, h1091): только Samsung на 16, по умолчанию выключен. */
    var vdmHostOnAndroid16: Boolean
        get() = prefs.getBoolean("vdm_host_android16", false)
        set(value) { prefs.edit().putBoolean("vdm_host_android16", value).apply() }

    /**
     * Активация через Root (su) вместо беспроводной отладки: без Wi-Fi, без кода сопряжения, без adbd.
     * Переключатель в «Активации с телефона»; перезапуск shell-хоста (VdmHostRestart) в этом режиме тоже идёт через su.
     */
    var rootActivation: Boolean
        get() = prefs.getBoolean("root_activation", false)
        set(value) { prefs.edit().putBoolean("root_activation", value).commit() }

    /** Первичная авто-проверка su уже выполнялась (чтобы не дёргать su повторно на нерутованном телефоне). */
    var rootAutoChecked: Boolean
        get() = prefs.getBoolean("root_auto_checked", false)
        set(value) { prefs.edit().putBoolean("root_auto_checked", value).commit() }

    /** Внутрипрограммная фоновая служба удержания прав (KeepaliveService) между поездками. */
    var backgroundKeepalive: Boolean
        get() = prefs.getBoolean("background_keepalive", false)
        set(value) { prefs.edit().putBoolean("background_keepalive", value).commit() }

    /** Пользователь уже задал или система единожды инициализировала тумблер фонового удержания. */
    var keepaliveConfigured: Boolean
        get() = prefs.getBoolean("keepalive_configured", false)
        set(value) { prefs.edit().putBoolean("keepalive_configured", value).commit() }

    /** Время последней авто-попытки Root-активации (защита от цикла при отказе su). */
    var lastAutoRootMs: Long
        get() = prefs.getLong("last_auto_root_ms", 0L)
        set(value) { prefs.edit().putLong("last_auto_root_ms", value).commit() }

    /** Метка недавнего подключения CarLife USB, прерванного из-за отсутствия активации: перезапуск сразу поднимет мост. */
    var pendingUsbResumeMs: Long
        get() = prefs.getLong("pending_usb_resume_ms", 0L)
        set(value) { prefs.edit().putLong("pending_usb_resume_ms", value).commit() }
    var desktopFps: FpsSetting
        get() = prefs.getString("desktop_fps", null).let { name -> FpsSetting.entries.firstOrNull { it.name == name } ?: FpsSetting.FPS30 }
        set(value) { prefs.edit().putString("desktop_fps", value.name).apply() }

    /**
     * Final H.264 color range. AUTO follows the selected car preset: the CR-V 2026 head unit
     * alternates between two composition paths that treat full-range streams differently
     * (~1.7 Hz brightness pulsing), so only those presets switch to limited range.
     * A manual LIMITED/FULL choice still applies to any car.
     */
    var videoRangeMode: VideoRangeMode
        get() = VideoRangeMode.entries.firstOrNull { it.name == prefs.getString("video_range_mode", null) }
            ?: VideoRangeMode.AUTO
        set(value) { prefs.edit().putString("video_range_mode", value.name).apply() }

    fun effectiveLimitedRange(car: CarPreset?): Boolean = when (videoRangeMode) {
        VideoRangeMode.AUTO -> car?.settings?.limitedRange == true
        VideoRangeMode.LIMITED -> true
        VideoRangeMode.FULL -> false
    }
}

object DexState {
    @Volatile var status: String = "Рабочий стол не запущен"
    @Volatile var error: String? = null
    @Volatile var running: Boolean = false
    @Volatile var displayId: Int = -1
    /** Сервис моста сейчас работает в режиме Headswap Desktop: уведомление показывает статус рабочего стола, а не AA. */
    @Volatile var desktopSession: Boolean = false
}
