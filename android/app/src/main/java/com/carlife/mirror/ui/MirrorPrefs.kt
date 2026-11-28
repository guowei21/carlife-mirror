package com.carlife.mirror.ui

import android.content.Context

/**
 * Relay settings. Plain SharedPreferences: no DI, no builders, nothing that can fail to initialise
 * before the first frame.
 */
class MirrorPrefs(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("mirror", Context.MODE_PRIVATE)

    /** Auto-fit the main display to the head unit resolution and lock landscape while connected. */
    var autoFitPanel: Boolean
        get() = sp.getBoolean("auto_fit_panel", true)
        set(v) = sp.edit().putBoolean("auto_fit_panel", v).apply()

    /** Restore the original resolution and rotation when the head unit disconnects. */
    var restoreOnDisconnect: Boolean
        get() = sp.getBoolean("restore_on_disconnect", false)
        set(v) = sp.edit().putBoolean("restore_on_disconnect", v).apply()

    /** Panel rotation used for the landscape frame: 1 = 90 degrees, 3 = 270 degrees. */
    var panelRotation: Int
        get() = sp.getInt("panel_rotation", 1)
        set(v) = sp.edit().putInt("panel_rotation", v.coerceIn(1, 3)).apply()

    /** Keep the main display logically awake (required once the physical panel is removed). */
    var noSleep: Boolean
        get() = sp.getBoolean("no_sleep", true)
        set(v) = sp.edit().putBoolean("no_sleep", v).apply()

    /** Accessibility focus ring for the hardware wheel. */
    var knobRing: Boolean
        get() = sp.getBoolean("knob_ring", true)
        set(v) = sp.edit().putBoolean("knob_ring", v).apply()

    /** Seconds the ring stays visible after the last wheel movement. */
    var knobHideSeconds: Int
        get() = sp.getInt("knob_hide_s", 8)
        set(v) = sp.edit().putInt("knob_hide_s", v.coerceIn(2, 60)).apply()

    /** Wheel steps send TAB/Shift+TAB (true) or DPAD up/down (false). */
    var knobUseTabs: Boolean
        get() = sp.getBoolean("knob_use_tabs", true)
        set(v) = sp.edit().putBoolean("knob_use_tabs", v).apply()

    /** Second HOME inside the double-press window returns to the head unit's own menu. */
    var doubleHomeToHeadUnit: Boolean
        get() = sp.getBoolean("double_home_hu", true)
        set(v) = sp.edit().putBoolean("double_home_hu", v).apply()

    /** Two-finger vertical swipe at the right edge changes media volume. */
    /** Two-finger vertical swipe at the right edge changes media volume. */
    var volumeSwipe: Boolean
        get() = sp.getBoolean("volume_swipe", false)
        set(v) = sp.edit().putBoolean("volume_swipe", v).apply()

    /** Phone audio goes to the head unit through the loopback capture. Same key the audio layer reads. */
    var usbAudio: Boolean
        get() = sp.getBoolean("usb_audio", true)
        set(v) = sp.edit().putBoolean("usb_audio", v).apply()

    /** Package launched by the head unit's NAVI key. */
    var naviPackage: String?
        get() = sp.getString("navi_pkg", null)?.takeIf { it.isNotBlank() }
        set(v) = sp.edit().putString("navi_pkg", v).apply()

    /** Package launched by the head unit's MUSIC key. */
    var musicPackage: String?
        get() = sp.getString("music_pkg", null)?.takeIf { it.isNotBlank() }
        set(v) = sp.edit().putString("music_pkg", v).apply()

    /** Car preset name from `CarPreset`; null means "no preset applied". */
    var carPreset: String?
        get() = sp.getString("car_preset", null)?.takeIf { it.isNotBlank() }
        set(v) = sp.edit().putString("car_preset", v).apply()

    /**
     * Panel geometry in its natural orientation, captured once so the rotation math never has to guess
     * after `wm size` changed the logical frame.
     */
    var naturalWidth: Int
        get() = sp.getInt("natural_w", 0)
        set(v) = sp.edit().putInt("natural_w", v).apply()

    var naturalHeight: Int
        get() = sp.getInt("natural_h", 0)
        set(v) = sp.edit().putInt("natural_h", v).apply()
}
