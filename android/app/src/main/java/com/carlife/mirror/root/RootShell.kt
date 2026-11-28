package com.carlife.mirror.root

import com.carlife.mirror.AppLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The only place that talks to `su`.
 *
 * Everything privileged in this app is expressed as one shell script per action: the su manager asks
 * for consent once per app and then remembers it, so splitting a flow into many `su -c` calls would
 * produce a burst of prompts. Never called from the main thread.
 */
internal object RootShell {

    const val DEFAULT_TIMEOUT_MS = 20_000L

    private const val OUTPUT_LIMIT = 64 * 1024

    /** KernelSU / APatch hide the binary from some processes, so every candidate is tried. */
    private val SU_CANDIDATES = listOf(
        "su",
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/debug_ramdisk/su",
        "/su/bin/su",
        "/apex/com.android.runtime/bin/su",
    )

    class Result(val exitCode: Int, val output: String) {
        val ok: Boolean get() = exitCode == 0
    }

    /** `su` exists and really grants uid 0. A file-existence check is not enough on KSU/APatch. */
    fun available(): Boolean = runCatching {
        val r = exec("id -u", 15_000L)
        r.exitCode == 0 && r.output.trim() == "0"
    }.getOrDefault(false)

    fun run(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Result = runCatching {
        exec(command, timeoutMs)
    }.getOrElse {
        AppLog.i("ROOT su failed: ${it.javaClass.simpleName}: ${it.message}")
        Result(-1, "${it.javaClass.simpleName}: ${it.message}")
    }

    private fun exec(command: String, timeoutMs: Long): Result {
        var process: Process? = null
        var lastIo: IOException? = null
        for (bin in SU_CANDIDATES) {
            try {
                process = ProcessBuilder(bin, "-c", command).redirectErrorStream(true).start()
                break
            } catch (e: IOException) {
                lastIo = e
            }
        }
        val p = process ?: throw lastIo ?: IOException("su binary not found")
        val bytes = ByteArrayOutputStream()
        val reader = Thread({
            runCatching { p.inputStream.use { it.copyTo(bytes) } }
        }, "mirror-su-reader").apply { isDaemon = true; start() }
        runCatching { p.outputStream.close() }
        val finished = runCatching { p.waitFor(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!finished) {
            p.destroyForcibly()
            throw IllegalStateException("su timed out after $timeoutMs ms")
        }
        reader.join(1_000)
        val text = bytes.toString("UTF-8")
        return Result(p.exitValue(), text.take(OUTPUT_LIMIT))
    }

    fun describe(r: Result): String =
        "exit=${r.exitCode} " + r.output.lineSequence().take(3).joinToString(" | ").take(300)
}
