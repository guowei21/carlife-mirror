package com.carlife.mirror

/**
 * Small observable slice of the relay state that the UI and the foreground notification read.
 *
 * The protocol layer keeps its own detailed counters; this object only carries the one-line status every
 * surface needs, so nothing has to hold a reference to a service.
 */
object CarLifeStateWire {

    @Volatile
    var status: String = "未连接"

    @Volatile
    var running: Boolean = false

    @Volatile
    var lastError: String? = null

    /** Human readable reason the mirror host reported, kept for the diagnostic screen. */
    @Volatile
    var mirrorStatus: String = "未启动"

    @Volatile
    var audioStatus: String = "未启动"

    @Volatile
    var knobStatus: String = "未启用"

    fun reset() {
        status = "未连接"
        running = false
        lastError = null
    }
}
