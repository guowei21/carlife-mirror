package com.carlife.mirror.root

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import com.carlife.mirror.AppLog

/**
 * Adopts the handful of shell-only permissions the relay needs, inside the **main app process**.
 *
 * Started by the KSU module / a root shell as
 * `am instrument --no-hidden-api-checks -w <pkg>/com.carlife.mirror.root.MirrorAccessInstrumentation`.
 * What it adopts:
 * - `MODIFY_AUDIO_ROUTING` + `CAPTURE_AUDIO_OUTPUT`: the AudioPolicy loopback mix that splits navigator
 *   speech onto the TTS channel and keeps media on MEDIA.
 * - `MEDIA_CONTENT_CONTROL`: read the active MediaSession for track/artist/progress on the head unit.
 * - `INJECT_EVENTS`: a fallback input path when the root host is not running (diagnostics only).
 *
 * The adoption is held for as long as this instrumentation runs, so the process simply stays resident
 * as the identity owner. Nothing here creates displays or binds services.
 */
class MirrorAccessInstrumentation : Instrumentation() {

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val ok = runCatching { adopt() }.getOrElse { false }
        AppLog.i("ACCESS instrumentation adopted=$ok pid=${Process.myPid()}")
        finish(if (ok) 0 else 1, Bundle().apply {
            putString("headswap_access", if (ok) "ready" else "failed")
            putBoolean("audio_routing", granted("android.permission.MODIFY_AUDIO_ROUTING"))
            putBoolean("audio_output", granted("android.permission.CAPTURE_AUDIO_OUTPUT"))
            putBoolean("media_control", granted("android.permission.MEDIA_CONTENT_CONTROL"))
            putBoolean("inject", granted("android.permission.INJECT_EVENTS"))
        })
    }

    private fun adopt(): Boolean {
        val automation = getUiAutomation(
            UiAutomation.FLAG_DONT_USE_ACCESSIBILITY or UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES,
        ) ?: return false
        automation.adoptShellPermissionIdentity(
            "android.permission.MODIFY_AUDIO_ROUTING",
            "android.permission.CAPTURE_AUDIO_OUTPUT",
            "android.permission.MEDIA_CONTENT_CONTROL",
            "android.permission.INJECT_EVENTS",
        )
        // Wait until the process actually sees the grants; AMS publishes them asynchronously.
        repeat(20) {
            if (granted("android.permission.MODIFY_AUDIO_ROUTING") && granted("android.permission.CAPTURE_AUDIO_OUTPUT")) return true
            Thread.sleep(100)
        }
        return granted("android.permission.MODIFY_AUDIO_ROUTING") && granted("android.permission.CAPTURE_AUDIO_OUTPUT")
    }

    private fun granted(permission: String): Boolean =
        runCatching { targetContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
}
