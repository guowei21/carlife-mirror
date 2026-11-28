package com.carlife.mirror.diag

import android.content.res.AssetManager
import android.os.Process

/**
 * Whether another process can actually parse our APK.
 *
 * Run from adb to reproduce the SystemUI failure without SystemUI:
 * ```
 * adb shell 'CLASSPATH=/system/priv-app/CarLifeMirror/CarLifeMirror.apk \
 *   app_process / com.carlife.mirror.diag.ResProbe'
 * adb shell su -c 'CLASSPATH=... app_process / com.carlife.mirror.diag.ResProbe'
 * ```
 * `addAssetPath` returns a cookie (non-zero) when the APK is readable and well formed, 0 when the
 * caller cannot open/parse it - which is exactly what `ResourcesManager` reports as
 * "failed to add asset path".
 */
object ResProbe {

    @JvmStatic
    fun main(argv: Array<String>) {
        val path = argv.firstOrNull() ?: DEFAULT_PATH
        val uid = Process.myUid()
        val cookie = runCatching {
            val am = AssetManager::class.java.getConstructor().newInstance()
            AssetManager::class.java.getMethod("addAssetPath", String::class.java).invoke(am, path) as Int
        }.getOrElse { -1 }
        println("RESPROBE uid=$uid path=$path addAssetPath=$cookie")
        val exists = runCatching { java.io.File(path).let { it.exists() to it.length() } }.getOrNull()
        println("RESPROBE file=$exists readable=${runCatching { java.io.File(path).canRead() }.getOrNull()}")
        val entries = runCatching {
            AssetManager::class.java.getConstructor().newInstance().let { am ->
                AssetManager::class.java.getMethod("addAssetPath", String::class.java)
                    .invoke(am, "/system/framework/framework-res.apk")
                AssetManager::class.java.getMethod("list", String::class.java).invoke(am, "") as Array<*>
            }
        }.getOrNull()
        println("RESPROBE frameworkEntries=${entries?.size ?: -1}")
    }

    private const val DEFAULT_PATH = "/system/priv-app/CarLifeMirror/CarLifeMirror.apk"
}
