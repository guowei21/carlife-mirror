package com.carlife.mirror

import android.content.Context
import com.carlife.mirror.root.RootShell

/**
 * Idempotent "make the relay identity work" step, run on every process start.
 *
 * Two goals:
 * 1. The phone must never doze into a state where the head unit sees a frozen frame, and the panel may
 *    be physically removed later, so the main display is kept logically on.
 * 2. The accessibility focus ring has to be enabled without the user tapping through Settings.
 *
 * Everything is written as one script per concern so the su prompt appears once, and every step is
 * idempotent: running it twice costs nothing.
 */
internal object RootMaintainer {

    /** Package-name placeholder for the accessibility component. */
    fun knobComponent(context: Context): String =
        "${context.packageName}/com.carlife.mirror.knob.KnobAccessibilityService"

    fun ensureBaselineAsync(context: Context) {
        val app = context.applicationContext ?: context
        Thread({
            runCatching { ensureBaselineSync(app) }
                .onFailure { AppLog.i("ROOT baseline failed: ${it.javaClass.simpleName}: ${it.message}") }
        }, "mirror-root-baseline").apply { isDaemon = true; start() }
    }

    fun ensureBaselineSync(context: Context) {
        if (!RootShell.available()) {
            AppLog.i("ROOT not available: staying in user-mode only")
            return
        }
        val pkg = context.packageName
        val knob = knobComponent(context)
        val script = buildString {
            // Keep the panel logically on. A removed panel must not gate the virtual display either,
            // so the stay-awake flags are set regardless of what the power HAL reports.
            append("svc power stayon true >/dev/null 2>&1 || true; ")
            append("settings put system screen_off_timeout 2147483647 >/dev/null 2>&1 || true; ")
            append("settings put global stay_on_while_plugged_in 7 >/dev/null 2>&1 || true; ")
            // Doze / AppOps / standby: the relay must survive between trips.
            append("dumpsys deviceidle whitelist +").append(pkg).append(" >/dev/null 2>&1 || true; ")
            append("for op in RUN_IN_BACKGROUND RUN_ANY_IN_BACKGROUND START_FOREGROUND WAKE_LOCK; do ")
            append("cmd appops set ").append(pkg).append(" \"\$op\" allow >/dev/null 2>&1 || true; done; ")
            append("am set-standby-bucket ").append(pkg).append(" active >/dev/null 2>&1 || true; ")
            // Enable the knob focus ring by merging into the existing list instead of overwriting it.
            append("cur=\$(settings get secure enabled_accessibility_services 2>/dev/null); ")
            append("case \"\$cur\" in *").append(knob).append("*) ;; ")
            append("*) if [ -z \"\$cur\" ] || [ \"\$cur\" = null ]; then ")
            append("settings put secure enabled_accessibility_services ").append(knob).append(" >/dev/null 2>&1; ")
            append("else settings put secure enabled_accessibility_services \"\$cur:").append(knob)
            append("\" >/dev/null 2>&1; fi ;; esac; ")
            append("settings put secure accessibility_enabled 1 >/dev/null 2>&1 || true; ")
            append("echo OK")
        }
        val r = RootShell.run(script, 25_000L)
        AppLog.i("ROOT baseline: ${RootShell.describe(r)}")
    }

    /** Restore the panel geometry after a session when the user asked for it. */
    fun restorePanelAsync(context: Context) {
        val app = context.applicationContext ?: context
        Thread({
            val r = RootShell.run(
                "wm size reset; wm density reset; settings put system accelerometer_rotation 1; echo OK",
                20_000L,
            )
            AppLog.i("ROOT panel restore: ${RootShell.describe(r)}")
        }, "mirror-root-restore").apply { isDaemon = true; start() }
    }
}
