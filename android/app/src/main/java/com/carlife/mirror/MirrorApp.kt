package com.carlife.mirror

import android.app.Application
import android.os.Process

/**
 * Process entry point.
 *
 * The token/template machinery of the previous generation is gone: this app is activated from a root
 * shell (`MirrorAccessInstrumentation`) and mirrored through a root-side SurfaceControl host, so nothing
 * here has to bootstrap an ADB pairing session or write credentials to disk.
 */
class MirrorApp : Application() {

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        val process = Application.getProcessName()
        AppLog.i("APP start pid=${Process.myPid()} process=$process sdk=${android.os.Build.VERSION.SDK_INT}")
        if (process == packageName) {
            // Keep the relay identity alive between trips; cheap and idempotent.
            RootMaintainer.ensureBaselineAsync(this)
        }
    }
}
