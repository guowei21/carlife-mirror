package com.carlife.mirror.mirror

import android.content.Context
import android.os.Process
import com.carlife.mirror.AppLog
import com.carlife.mirror.root.RootShell

/**
 * Starts and stops the root mirror host.
 *
 * The host is one long-lived `app_process` per session: it outlives LMK sweeps of the app and dies with
 * the app process it serves (it watches that pid), so a stale host can never keep mirroring into a dead
 * surface. Launching is deliberately one su call - the su manager prompts once per app, not per command.
 */
internal object MirrorLauncher {

    private const val CLASS = "com.carlife.mirror.mirror.MirrorHostMain"
    private const val LOG = "/data/adb/carlife-mirror/host.log"

    /** True when the host already published a binder this session. */
    fun running(): Boolean = MirrorHostLink.connected

    /** Start the host if it is not connected yet. Blocking; call from a worker thread. */
    fun ensureStarted(context: Context): Boolean {
        if (MirrorHostLink.connected) return true
        val app = context.applicationContext ?: context
        val apk = app.applicationInfo.sourceDir
        val pid = Process.myPid()
        val uid = app.applicationInfo.uid
        val pkg = app.packageName
        val cmd = buildString {
            append("if [ \"\$(id -u)\" != \"0\" ]; then echo NO_ROOT; exit 42; fi; ")
            // Only one host at a time: a leftover from a previous session would fight for the display.
            append("pkill -f ").append(CLASS).append(" >/dev/null 2>&1 || true; ")
            append("mkdir -p /data/adb/carlife-mirror 2>/dev/null || true; ")
            append("CLASSPATH='").append(apk).append("' /system/bin/setsid /system/bin/nohup /system/bin/app_process / ")
            append(CLASS)
            append(" --package ").append(pkg)
            append(" --pid ").append(pid)
            append(" --uid ").append(uid)
            append(" </dev/null >>").append(LOG).append(" 2>&1 & ")
            append("echo STARTED")
        }
        val r = RootShell.run(cmd, 20_000L)
        AppLog.i("MIRROR launcher: ${RootShell.describe(r)}")
        if (!r.ok || r.output.contains("NO_ROOT")) return false
        // The host publishes its binder asynchronously; give it a moment before reporting failure.
        repeat(20) {
            if (MirrorHostLink.connected) return true
            Thread.sleep(150)
        }
        AppLog.i("MIRROR launcher: host did not publish within 3 s, see $LOG")
        return MirrorHostLink.connected
    }

    fun ensureStartedAsync(context: Context, onDone: ((Boolean) -> Unit)? = null) {
        val app = context.applicationContext ?: context
        Thread({
            val ok = runCatching { ensureStarted(app) }.getOrDefault(false)
            onDone?.invoke(ok)
        }, "mirror-launcher").apply { isDaemon = true; start() }
    }

    fun stop() {
        MirrorHostLink.stop()
        RootShell.run("pkill -f $CLASS >/dev/null 2>&1 || true; echo OK", 8_000L)
    }
}
