package com.carlife.mirror.root

import com.carlife.mirror.protocol.AppLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Root-путь активации (su) вместо беспроводной отладки. Всё, что раньше делал adbd (uid 2000), делает su (uid 0):
 * тот же app_process-лаунчер с тем же токеном, тот же shell-хост VirtualDevice (внутри сбрасывает привилегии до 2000),
 * тот же uinput-хост. Никогда не вызывается с главного потока и не вызывается в тиках экрана: одна кнопка = один su.
 */
internal object RootShell {
    /** Время на команду активации: пользователь может подтверждать запрос su + 4 с быстрая проверка запуска. */
    const val ACTIVATE_TIMEOUT_MS = 75_000L
    private const val PROBE_TIMEOUT_MS = 15_000L
    private const val OUTPUT_LIMIT = 64 * 1024
    private val SU_CANDIDATES = listOf(
        "su",
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/debug_ramdisk/su",
        "/su/bin/su",
        "/apex/com.android.runtime/bin/su",
    )
    @Volatile private var cachedAvailable: Boolean? = null

    class Result(val exitCode: Int, val output: String)

    /** 最近一次已知的 su 可用性（不发起子进程，可在 UI tick 安全调用）。 */
    fun lastKnownAvailable(): Boolean = cachedAvailable == true

    /**
     * su есть и даёт uid 0. Не проверяем File("su").exists(): KernelSU / APatch скрывают бинарник из одних
     * процессов и показывают другим - проверяем только фактический `id -u` через сам su.
     */
    fun available(): Boolean = runCatching {
        val r = exec("id -u", PROBE_TIMEOUT_MS)
        val ok = r.exitCode == 0 && r.output.trim() == "0"
        if (!ok && cachedAvailable != false) AppLog.i("ROOT su 不可用: ${describe(r)}", false)
        cachedAvailable = ok
        ok
    }.onFailure {
        if (cachedAvailable != false) AppLog.i("ROOT su 探测异常: ${it.javaClass.simpleName}: ${it.message}", false)
        cachedAvailable = false
    }.getOrDefault(false)

    /** Явная проверка кнопкой в настройках: возвращает exit и вывод (id -u; id). */
    fun probe(): Result = runCatching {
        exec("id -u && id", PROBE_TIMEOUT_MS).also { r ->
            cachedAvailable = (r.exitCode == 0 && r.output.lineSequence().firstOrNull()?.trim() == "0")
        }
    }.getOrElse {
        cachedAvailable = false
        Result(-1, "${it.javaClass.simpleName}: ${it.message}")
    }

    /**
     * Одна команда через `su -c`. Менеджер su (Magisk / KernelSU / APatch) спрашивает разрешение один раз
     * на приложение и дальше помнит его; поэтому вся активация идёт ОДНИМ скриптом, а не серией вызовов.
     */
    fun run(command: String, timeoutMs: Long = ACTIVATE_TIMEOUT_MS): Result = runCatching {
        exec(command, timeoutMs).also { r ->
            if (r.exitCode == 0) cachedAvailable = true
        }
    }.getOrElse {
        cachedAvailable = false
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
        if (process == null) throw lastIo ?: IOException("su binary not found")
        val bytes = ByteArrayOutputStream()
        val reader = Thread({
            try { process.inputStream.use { it.copyTo(bytes) } } catch (_: Exception) { }
        }, "headswap-su-reader").apply { isDaemon = true; start() }
        try { process.outputStream.close() } catch (_: Exception) { }
        val finished = try { process.waitFor(timeoutMs, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { false }
        if (!finished) {
            process.destroyForcibly()
            throw IllegalStateException("su: 超时未响应 (${timeoutMs} ms)")
        }
        reader.join(1_000)
        val text = bytes.toString("UTF-8")
        if (text.length > OUTPUT_LIMIT) AppLog.i("ROOT su: 输出截断 (${text.length} chars)", false)
        return Result(process.exitValue(), text.take(OUTPUT_LIMIT))
    }

    /** Строка для лога: exit и первые строки ответа, без токенов. */
    fun describe(result: Result): String = "exit=${result.exitCode} " + result.output.lineSequence().take(3).joinToString(" | ").take(300)
}
