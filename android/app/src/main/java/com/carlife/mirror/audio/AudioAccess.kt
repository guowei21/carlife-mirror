package com.carlife.mirror.audio

import android.content.Context
import android.content.pm.PackageManager

/**
 * Access state for the audio layer.
 *
 * The previous generation answered "is the desktop activated?" through a delegated-bootstrap lease that
 * existed because the whole desktop depended on it. In this build the only privileged thing the audio
 * path needs is the shell-permission adoption done by `MirrorAccessInstrumentation`, so "ready" is simply
 * "the loopback permissions are currently granted to this process".
 */
internal object AudioAccess {
    fun isReady(context: Context): Boolean = runCatching {
        context.checkSelfPermission("android.permission.MODIFY_AUDIO_ROUTING") == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission("android.permission.CAPTURE_AUDIO_OUTPUT") == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
}

/** The single user-facing switch the audio layer needs: whether phone audio goes to the head unit. */
internal class AudioPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("mirror", Context.MODE_PRIVATE)
    val usbPlaybackAudio: Boolean get() = sp.getBoolean("usb_audio", true)
}
