package com.carlife.mirror

import android.graphics.drawable.Icon

/**
 * Status-bar icon for the foreground notifications.
 *
 * The small icon is resolved by **SystemUI**, against the posting package. On this MIUI / Android 16
 * build SystemUI cannot open the magic-mounted priv-app APK early in boot:
 *
 * ```
 * E/ResourcesManager: failed to add asset path '/system/priv-app/CarLifeMirror/CarLifeMirror.apk'
 * E/Icon: PackageManager$NameNotFoundException: Unable to open /system/priv-app/CarLifeMirror/CarLifeMirror.apk
 * ```
 *
 * `NotificationManagerService` then reports `Couldn't create icon StatusBarIcon(icon=Icon(typ=RESOURCE
 * pkg=com.carlife.mirror id=0x7f020001))` and kills the app with
 * `RemoteServiceException$BadForegroundServiceNotificationException` - a boot-time crash loop, not a
 * cosmetic issue.
 *
 * The `android` package is always loadable by SystemUI, so the foreground notifications use a
 * framework glyph. That is deliberate: the icon must never be the reason the relay dies.
 */
internal object NotifIcon {

    /** Three-dot "more" glyph from `android`, resolvable by every system process. */
    private const val FRAMEWORK_ICON = android.R.drawable.stat_notify_more

    /** Framework-provided status-bar icon: always loadable, immune to the priv-app asset problem. */
    fun framework(): Icon = Icon.createWithResource("android", FRAMEWORK_ICON)
}
