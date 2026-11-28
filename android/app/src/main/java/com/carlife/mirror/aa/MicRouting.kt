package com.carlife.mirror.aa

/**
 * Голосовой канал моста: откуда брать звук для VR CarLife.
 *
 * Сборка Android Auto убрана, поэтому исчез и микрофон самого телефона (Android-разрешение RECORD_AUDIO
 * больше не запрашивается). Осталась одна дорога - запись на стороне магнитолы: телефон просит у ГУ
 * MIC_RECORD_RECOG_START и получает PCM в [AaBridgeCore.onCarlifeMicData]. Рабочий стол микрофон не
 * использует вовсе: режим жёстко CAR, а телефонный источник выключен.
 */

/** Откуда берётся звук для голосовой сессии. */
enum class MicMode(val key: String) {
    /** Только микрофон ГУ (запрос записи по CarLife). */
    CAR("car"),

    /** Микрофон телефона: оставлен ради совместимости сохранённых настроек, источник всегда null. */
    PHONE("phone"),

    /** Сначала ГУ, при молчании - телефон; телефонного источника нет, значит остаётся ГУ. */
    AUTO("auto");

    companion object {
        fun parse(key: String?): MicMode = values().firstOrNull { it.key == key } ?: AUTO
    }
}

/** Формат голосового канала CarLife: PCM 16 кГц 16 бит моно. */
object AaMicFormat {
    const val SAMPLE_RATE = 16000
    const val BITS = 16
    const val CHANNELS = 1
    const val BYTES_PER_SEC = SAMPLE_RATE * 2

    /** Длительность n байт PCM в микросекундах. */
    fun usForBytes(n: Int): Long = n * 1_000_000L / BYTES_PER_SEC
}

/** Микрофон телефона: интерфейс оставлен, реализации в сборке нет. */
interface PhoneMic {
    fun start(sink: (ByteArray) -> Unit): Boolean

    fun stop()
}

/** Вторая сторона просит у ГУ микрофон. Реализует ядро моста; отказ уходит вызывающему. */
interface AaMicSink {
    /** true = принято, PCM пойдёт через [AaPeer]. false = отказ. */
    fun onMicOpen(): Boolean

    fun onMicClose(why: String)
}

/**
 * Маршрутизация голоса: кто и откуда даёт звук.
 *  - open: режим CAR просит запись у ГУ (CarLife MIC_RECORD_RECOG_START);
 *  - данные ГУ (VR 0x58001) уходят в [toAa];
 *  - close или потеря CarLife: остановить запись на ГУ (MIC_RECORD_END).
 * Без Android: всё внешнее приходит лямбдами. Лог: префикс MIC.
 */
class AaMicRouter(
    private val log: (String, Boolean) -> Unit,
    private val mode: () -> MicMode,
    /** Есть живая CarLife-сессия (после START), у ГУ можно просить запись. */
    private val huLinkUp: () -> Boolean,
    /** Запрос записи у ГУ: true = старт, false = стоп. false в ответе = отправить не удалось. */
    private val huRecord: (start: Boolean) -> Boolean,
    private val phone: () -> PhoneMic?,
    /** PCM -> второй стороне моста. */
    private val toAa: (pcm: ByteArray, capturedAtUs: Long) -> Unit,
    private val schedule: (delayMs: Long, task: Runnable) -> MicTimerHandle,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val nowUs: () -> Long = { System.nanoTime() / 1_000 },
    private val huTimeoutMs: Long = HU_TIMEOUT_MS,
) {
    enum class State { IDLE, HU_WAIT, HU, PHONE }

    private val lock = Any()
    private var state = State.IDLE
    private var openMode = MicMode.AUTO
    private var gen = 0
    private var timer: MicTimerHandle? = null
    private var openedAt = 0L
    private var huReqAt = 0L
    private var huBytes = 0L
    private var huPackets = 0L
    private var huLastLogAt = 0L
    private var huLastLogBytes = 0L
    private var phoneBytes = 0L
    private var phoneStarted = false
    private var fellBack = false
    private var huSilentLogged = false

    val current: State get() = synchronized(lock) { state }
    val bytesFromHu: Long get() = synchronized(lock) { huBytes }
    val bytesFromPhone: Long get() = synchronized(lock) { phoneBytes }

    /** Открыть голосовую сессию. false = отказ (нет CarLife-сессии или запрос не ушёл). */
    fun open(): Boolean {
        synchronized(lock) {
            if (state != State.IDLE) {
                log("MIC open при уже открытом (${state}): закрываю прошлый", true)
                stopLocked("повторный open")
            }
            val m = mode()
            openMode = m
            gen++
            openedAt = nowMs()
            huBytes = 0
            huPackets = 0
            huLastLogAt = 0
            huLastLogBytes = 0
            phoneBytes = 0
            phoneStarted = false
            fellBack = false
            huSilentLogged = false
            val link = huLinkUp()
            log("MIC open: режим=${m.key}, CarLife ${if (link) "жив" else "не готов"}", true)
            if (!link) {
                log("MIC отказ: CarLife-сессии нет", true)
                return false
            }
            if (!requestHuLocked()) {
                log("MIC отказ: запрос записи к ГУ не ушёл", true)
                return false
            }
            return true
        }
    }

    fun close(why: String) {
        synchronized(lock) {
            if (state == State.IDLE) return
            stopLocked(why)
        }
    }

    /** CarLife-сессия закрыта: запись на ГУ пропала. */
    fun onCarlifeLost() {
        synchronized(lock) {
            if (state != State.HU_WAIT && state != State.HU) return
            log("MIC: CarLife закрыт во время записи с ГУ (получено $huBytes Б)", true)
            timer?.cancel()
            timer = null
            state = State.IDLE
        }
    }

    /** PCM от ГУ (VR 0x58001, тело сообщения). */
    fun onHuData(pcm: ByteArray) {
        val captured: Long
        synchronized(lock) {
            when (state) {
                State.HU_WAIT -> {
                    state = State.HU
                    timer?.cancel()
                    timer = null
                    huLastLogAt = nowMs()
                    log("MIC: ГУ прислал первые данные: ${pcm.size} Б спустя ${nowMs() - huReqAt} мс после запроса", true)
                }
                State.HU -> {}
                else -> return
            }
            huPackets++
            huBytes += pcm.size
            val t = nowMs()
            if (t - huLastLogAt >= 1000) {
                val dt = (t - huLastLogAt) / 1000.0
                log(
                    "MIC: с ГУ $huBytes Б (+%.0f Б/с, ждём ${AaMicFormat.BYTES_PER_SEC}), пакетов $huPackets, " +
                        "последний ${pcm.size} Б".format((huBytes - huLastLogBytes) / dt),
                    true,
                )
                huLastLogAt = t
                huLastLogBytes = huBytes
            }
            captured = nowUs() - AaMicFormat.usForBytes(pcm.size)
        }
        toAa(pcm, captured)
    }

    private fun requestHuLocked(): Boolean {
        if (!huRecord(true)) return false
        state = State.HU_WAIT
        huReqAt = nowMs()
        val g = gen
        log("MIC: запросила запись у ГУ (MIC_RECORD_RECOG_START), жду данные ${huTimeoutMs} мс", true)
        timer = schedule(huTimeoutMs, Runnable { onHuTimeout(g) })
        return true
    }

    private fun onHuTimeout(g: Int) {
        synchronized(lock) {
            if (g != gen || state != State.HU_WAIT) return
            if (!huSilentLogged) {
                huSilentLogged = true
                log("MIC: ГУ молчит ${huTimeoutMs} мс, жду дальше", true)
            }
        }
    }

    private fun stopLocked(why: String) {
        val was = state
        timer?.cancel()
        timer = null
        gen++
        if (was == State.HU_WAIT || was == State.HU) {
            log("MIC: останавливаю запись на ГУ (MIC_RECORD_END)", true)
            huRecord(false)
        }
        if (phoneStarted) {
            runCatching { phone()?.stop() }
            phoneStarted = false
        }
        state = State.IDLE
        log(
            "MIC close ($why): был $was, с ГУ ${huBytes} Б ($huPackets пакетов), " +
                "длительность ${nowMs() - openedAt} мс${if (fellBack) ", был fallback" else ""}",
            true,
        )
    }

    companion object {
        const val HU_TIMEOUT_MS = 2000L
    }
}
