package com.carlife.mirror.aa

/**
 * Словарь моста CarLife <-> рабочий стол: номера каналов медиа и коды касаний.
 *
 * Раньше эти значения жили в одном файле с protobuf-сборкой сообщений Android Auto. Сборка AA убрана,
 * а номера остались: по ним CarLife-сторона (CarLifeSession) отличает видео, музыку и подсказки, а рабочий
 * стол отдаёт касания в том же виде, в каком их ждёт CarLifeSession. Менять эти числа нельзя - они протокол.
 */
object BridgeCh {
    const val CH_CONTROL = 0
    const val CH_SENSOR = 1
    const val CH_VIDEO = 2
    const val CH_INPUT = 3
    const val CH_AUDIO_SPEECH = 4
    const val CH_AUDIO_SYSTEM = 5
    const val CH_AUDIO_MEDIA = 6
    const val CH_MIC = 7
    const val CH_BLUETOOTH = 8
    const val CH_MEDIA_PLAYBACK = 9
    const val CH_NAVIGATION = 10

    /** Каналы, которые ядро моста пересылает в CarLife как звук. */
    val AUDIO_CHANNELS = intArrayOf(CH_AUDIO_SPEECH, CH_AUDIO_SYSTEM, CH_AUDIO_MEDIA)

    private val NAMES = mapOf(
        CH_CONTROL to "CONTROL", CH_SENSOR to "SENSOR", CH_VIDEO to "VIDEO", CH_INPUT to "INPUT",
        CH_AUDIO_SPEECH to "AUDIO_SPEECH", CH_AUDIO_SYSTEM to "AUDIO_SYSTEM", CH_AUDIO_MEDIA to "AUDIO_MEDIA",
        CH_MIC to "MIC", CH_BLUETOOTH to "BLUETOOTH", CH_MEDIA_PLAYBACK to "MEDIA_PLAYBACK", CH_NAVIGATION to "NAVIGATION",
    )

    fun channelName(chan: Int) = NAMES[chan] ?: "CH$chan"

    // --- касания: те же коды, что у CarLifeSession.TOUCH_TO_AA ---
    const val TOUCH_DOWN = 0
    const val TOUCH_UP = 1
    const val TOUCH_MOVE = 2
    const val TOUCH_CANCEL = 3
    const val TOUCH_POINTER_DOWN = 5
    const val TOUCH_POINTER_UP = 6
}

/** Палец касания: идентификатор указателя и координаты в кадре моста. */
data class TouchPoint(val id: Int, val x: Int, val y: Int)

/** Отменяемая отложенная задача: сглаживание касаний, серийность звука. */
fun interface MicTimerHandle {
    fun cancel()
}

/** Куда падает видео от источника (рабочий стол на Surface или сжатый поток). Чистый Annex-B без заголовков. */
interface AaVideoSink {
    /** Конфигурация кодека: SPS+PPS. */
    fun onCodecConfig(annexB: ByteArray)

    /** Один кадр, ptsUs - время кадра в микросекундах. */
    fun onFrame(annexB: ByteArray, ptsUs: Long)
}
/**
 * Вторая сторона моста: раньше единственной реализацией был сеанс Android Auto, теперь - производитель
 * рабочего стола (DelegatedDexConnector). Ядро моста зовёт его из нити источника.
 */
interface AaPeer {
    /** Касание со всеми активными пальцами; actionIndex - позиция пальца, вызвавшего POINTER_DOWN/UP. */
    fun sendTouch(action: Int, actionIndex: Int, points: List<TouchPoint>)

    /** Один палец с id 0. */
    fun sendTouch(action: Int, x: Int, y: Int) = sendTouch(action, 0, listOf(TouchPoint(0, x, y)))

    fun requestKeyFrame()

    /** Нажатие кнопки (Android KeyEvent keycode). По умолчанию игнорируется. */
    fun sendKey(keycode: Int) {}

    /** Поворот шайбы на delta щелчков (> 0 по часовой). По умолчанию игнорируется. */
    fun sendRotary(delta: Int) {}

    /** Уход с проекции: рабочий стол показывает своё меню. По умолчанию игнорируется. */
    fun sendVideoFocusNative() {}

    /** Ночной режим: запоминается и уходит источнику, когда тот готов. По умолчанию игнорируется. */
    fun sendNightMode(night: Boolean) {}
}
