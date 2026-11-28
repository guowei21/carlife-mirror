package com.carlife.mirror

import android.content.Context
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.IBinder
import android.os.Process

/**
 * Silent AOA accessory authorization for a privileged `/system/priv-app` build.
 *
 * When the phone runs headless (or when the head unit enumerates while the screen is locked),
 * waiting for a user to tap the system USB consent dialog exceeds the head unit's ~3 s handshake
 * timeout. Holding `MANAGE_USB` lets us call `IUsbManager.grantAccessoryPermission` directly.
 */
internal object UsbConsent {

    fun ensurePermission(context: Context, usb: UsbManager, accessory: UsbAccessory): Boolean {
        if (usb.hasPermission(accessory)) return true
        runCatching {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, Context.USB_SERVICE) as IBinder? ?: return@runCatching
            val mgr = Class.forName("android.hardware.usb.IUsbManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder) ?: return@runCatching
            val uid = Process.myUid()
            val userId = uid / 100000
            mgr.javaClass.getMethod(
                "grantAccessoryPermission",
                UsbAccessory::class.java,
                Int::class.javaPrimitiveType,
            ).invoke(mgr, accessory, uid)
            runCatching {
                mgr.javaClass.getMethod(
                    "setAccessoryPackage",
                    UsbAccessory::class.java,
                    String::class.java,
                    Int::class.javaPrimitiveType,
                ).invoke(mgr, accessory, context.packageName, userId)
            }
        }.onFailure {
            val root = generateSequence(it) { t -> t.cause }.last()
            AppLog.i("USB silent grant skipped: ${root.javaClass.simpleName}: ${root.message}")
        }
        val granted = usb.hasPermission(accessory)
        if (granted) AppLog.i("USB silent permission granted for ${accessory.model}")
        return granted
    }
}
