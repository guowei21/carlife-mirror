package com.carlife.mirror.input

import com.carlife.mirror.aa.BridgeCh

/**
 * Head unit hard keys -> what the relay should do with them.
 *
 * CarLife already delivers a decoded key code (see AaBridgeCore.HARD_KEY_TO_ANDROID for the full map),
 * so routing is deliberately a pure decision table: no Android imports, unit tested in
 * [CarKeyRouterTest].
 */
object CarKeyRouter {

    /** Key codes the CarLife protocol carries beyond the Android KeyEvent range. */
    const val CAR_KEY_NAVI = 65538
    const val CAR_KEY_MUSIC = 209

    /** Double press window for "back to the head unit's own menu", matching the previous launcher. */
    const val DOUBLE_HOME_MS = 700L

    enum class Action {
        /** Inject straight into display 0: media transport, BACK, DPAD, call keys. */
        INJECT,

        /** Single HOME: go to the phone's current default launcher. */
        HOME,

        /** Second HOME inside [DOUBLE_HOME_MS]: ask the head unit to show its own desktop. */
        HU_DESKTOP,

        /** Open the navigator package chosen in settings. */
        OPEN_NAVI,

        /** Open the music package chosen in settings. */
        OPEN_MUSIC,

        /** Voice key: launch the assistant and report MODULE_VR to the head unit. */
        VOICE,

        /** No mapping: log and drop. */
        DROP,
    }

    data class Decision(val action: Action, val keycode: Int = 0, val notes: String = "")

    /**
     * @param keycode CarLife hard key code (the raw protocol value, not the Android KeyEvent).
     * @param androidKey Android KeyEvent the protocol maps it to, or 0.
     * @param lastHomeMs uptime of the previous HOME press, 0 when none.
     * @param nowMs current uptime.
     * @param doubleHomeEnabled setting from the UI.
     */
    fun decide(
        keycode: Int,
        androidKey: Int,
        lastHomeMs: Long,
        nowMs: Long,
        doubleHomeEnabled: Boolean,
    ): Decision {
        // Vendor codes have no Android equivalent and must be intercepted here.
        when (keycode) {
            CAR_KEY_NAVI -> return Decision(Action.OPEN_NAVI, 0, "NAVI")
            CAR_KEY_MUSIC -> return Decision(Action.OPEN_MUSIC, 0, "MUSIC")
        }
        if (androidKey == BridgeChAndroid.KEYCODE_HOME) {
            if (doubleHomeEnabled && lastHomeMs > 0L && nowMs - lastHomeMs in 0..DOUBLE_HOME_MS) {
                return Decision(Action.HU_DESKTOP, androidKey, "HOME x2")
            }
            return Decision(Action.HOME, androidKey, "HOME")
        }
        if (androidKey == BridgeChAndroid.KEYCODE_SEARCH) return Decision(Action.VOICE, androidKey, "VR")
        if (androidKey == 0) return Decision(Action.DROP, 0, "keycode=$keycode has no Android twin")
        return Decision(Action.INJECT, androidKey, "")
    }

    /**
     * Wheel rotation -> the key pair used to move focus. TAB/Shift+TAB walks every focusable control in
     * reading order, which is what the accessibility ring needs; DPAD is the fallback for apps that
     * implement their own D-pad handling.
     */
    fun rotaryKeys(delta: Int, useTabs: Boolean): IntArray {
        if (delta == 0) return IntArray(0)
        val steps = kotlin.math.abs(delta).coerceAtMost(8)
        val out = ArrayList<Int>(steps)
        if (useTabs) {
            repeat(steps) {
                if (delta > 0) out += BridgeChAndroid.KEYCODE_TAB
                else { out += BridgeChAndroid.KEYCODE_SHIFT_LEFT; out += BridgeChAndroid.KEYCODE_TAB }
            }
        } else {
            repeat(steps) { out += if (delta > 0) BridgeChAndroid.KEYCODE_DPAD_DOWN else BridgeChAndroid.KEYCODE_DPAD_UP }
        }
        return out.toIntArray()
    }

    /** D-pad tilt from the head unit -> Android dpad key. */
    fun dpadKey(direction: Int): Int = when (direction) {
        0 -> BridgeChAndroid.KEYCODE_DPAD_UP
        1 -> BridgeChAndroid.KEYCODE_DPAD_DOWN
        2 -> BridgeChAndroid.KEYCODE_DPAD_LEFT
        else -> BridgeChAndroid.KEYCODE_DPAD_RIGHT
    }
}

/** Android KeyEvent constants, duplicated so the routing table stays free of android imports. */
object BridgeChAndroid {
    const val KEYCODE_HOME = 3
    const val KEYCODE_BACK = 4
    const val KEYCODE_DPAD_UP = 19
    const val KEYCODE_DPAD_DOWN = 20
    const val KEYCODE_DPAD_LEFT = 21
    const val KEYCODE_DPAD_RIGHT = 22
    const val KEYCODE_DPAD_CENTER = 23
    const val KEYCODE_TAB = 61
    const val KEYCODE_ENTER = 66
    const val KEYCODE_SHIFT_LEFT = 59
    const val KEYCODE_SEARCH = 84
    const val KEYCODE_ASSIST = 219
    const val KEYCODE_WAKEUP = 224
    const val KEYCODE_MEDIA_PLAY_PAUSE = 85
    const val KEYCODE_MEDIA_NEXT = 87
    const val KEYCODE_MEDIA_PREVIOUS = 88
    const val KEYCODE_APP_SWITCH = 187

    /** Touch action codes shared with the CarLife touch channel. */
    const val TOUCH_DOWN = BridgeCh.TOUCH_DOWN
}
