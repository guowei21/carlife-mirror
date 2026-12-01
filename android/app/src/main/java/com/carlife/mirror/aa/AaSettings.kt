package com.carlife.mirror.aa

import android.content.Context
import android.content.SharedPreferences
import com.carlife.mirror.protocol.AppLog
import java.util.concurrent.atomic.AtomicLong

/** Настройки моста (отдельный файл prefs). */
class AaPrefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("aa", Context.MODE_PRIVATE)

    /** Звук AA -> CarLife по USB; по умолчанию вкл. */
    var usbAudio: Boolean
        get() = sp.getBoolean("usbAudio", true)
        set(v) = sp.edit().putBoolean("usbAudio", v).apply()

    /** Частота музыки в CarLife (имя MusicRate, по умолчанию Авто). Мост читает на каждый MEDIA INIT. */
    var musicRate: MusicRate
        get() = MusicRate.parse(sp.getString("musicRate", MusicRate.DEFAULT.name))
        set(v) = sp.edit().putString("musicRate", v.name).apply()

    /** Размер пакета музыки в CarLife (имя MediaChunk, по умолчанию Авто; эксперимент, не входит в пресеты авто). Мост читает на каждый буфер. */
    var mediaChunk: MediaChunk
        get() = MediaChunk.parse(sp.getString("mediaChunk", MediaChunk.DEFAULT.name))
        set(v) = sp.edit().putString("mediaChunk", v.name).apply()

    /** Размер пакета речи в CarLife (имя VoiceChunk, по умолчанию Авто; эксперимент, не входит в пресеты авто). Мост читает на каждый пакет. */
    var voiceChunk: VoiceChunk
        get() = VoiceChunk.parse(sp.getString("voiceChunk", VoiceChunk.DEFAULT.name))
        set(v) = sp.edit().putString("voiceChunk", v.name).apply()

    /** Пре-ролл тишины перед подсказкой TTS (имя TtsPreroll, по умолчанию Авто; эксперимент, не входит в пресеты авто). Мост читает на каждый TTS INIT. */
    var ttsPreroll: TtsPreroll
        get() = TtsPreroll.parse(sp.getString("ttsPreroll", TtsPreroll.DEFAULT.name))
        set(v) = sp.edit().putString("ttsPreroll", v.name).apply()

    /** Канал подсказок навигации в CarLife (имя NavChannel, по умолчанию VR в сборке h1318; эксперимент, не входит в пресеты авто). Мост читает на каждый пакет речи. */
    var navChannel: NavChannel
        get() = NavChannel.parse(sp.getString("navChannel", NavChannel.DEFAULT.name))
        set(v) = sp.edit().putString("navChannel", v.name).apply()

    /** Прореживание MOVE тача (имя TouchDecimation, по умолчанию Выкл; эксперимент, не входит в пресеты авто). Мост читает на каждое событие. */
    var touchDecimation: TouchDecimation
        get() = TouchDecimation.parse(sp.getString("touchDecimation", TouchDecimation.DEFAULT.name))
        set(v) = sp.edit().putString("touchDecimation", v.name).apply()

    /** Фильтр повторного DOWN без UP (имя DupDownFilter, по умолчанию Авто = только Honda). Сессия читает на каждое касание. */
    var dupDownFilter: DupDownFilter
        get() = DupDownFilter.parse(sp.getString("dupDownFilter", DupDownFilter.DEFAULT.name))
        set(v) = sp.edit().putString("dupDownFilter", v.name).apply()

    /**
     * Режим моста (ключ BridgeMode, по умолчанию Android Auto): сырое сохранённое значение, на Android ниже 13 оно
     * может быть DESKTOP - применяемый режим даёт [BridgeMode.effective]. Читается один раз на подключение.
     */
    var bridgeMode: BridgeMode
        get() = BridgeMode.parse(sp.getString("bridgeMode", BridgeMode.DEFAULT.key))
        set(v) = sp.edit().putString("bridgeMode", v.key).apply()

    /**
     * Свой IDR раз в 2 с в прямом проброске (IdrSplice, ADR 0005), раздел для разработчиков. По умолчанию включён;
     * выключают на ГУ, которые сами возвращают картинку после камеры (VW). Ключ новый: старый idrSplice был выключен по умолчанию.
     */
    var ownIdr: Boolean
        get() = sp.getBoolean("ownIdr", true)
        set(v) = sp.edit().putBoolean("ownIdr", v).apply()

    /** Видео моста: passthrough H.264 AA как есть (по умолчанию с 3.0) или перекодирование. */
    var transcode: Boolean
        get() = sp.getBoolean("transcode", false)
        set(v) = sp.edit().putBoolean("transcode", v).apply()

    /**
     * Одноразовая миграция на 3.0: прямой проброс и частота «Авто» для всех, кто обновился.
     * Зовётся из MainActivity и BridgeService (приложение могло запуститься от USB), идемпотентна.
     * Пресет «Мой автомобиль» не трогаем: он остаётся подписью, настройки пользователь меняет сам.
     */
    fun migrateTo30() {
        if (sp.getBoolean("video30Migrated", false)) return
        sp.edit()
            .putBoolean("transcode", false)
            .putString("fpsSetting", FpsSetting.AUTO.name)
            .putBoolean("video30Migrated", true)
            .apply()
        AppLog.i("миграция 3.0: прямой проброс, частота кадров Авто")
    }

    /** Разрешение видео (имя VideoMode, по умолчанию 1280×720). Читается один раз на подключение. */
    var videoMode: VideoMode
        get() = VideoMode.parse(sp.getString("videoMode", VideoMode.DEFAULT.name))
        set(v) = sp.edit().putString("videoMode", v.name).apply()

    /** Своё разрешение (раздел для разработчиков): вместо [videoMode], только с перекодированием. Читается один раз на подключение. */
    var customRes: Boolean
        get() = sp.getBoolean("customRes", false)
        set(v) = sp.edit().putBoolean("customRes", v).apply()

    var customW: Int
        get() = sp.getInt("customW", DEFAULT_CUSTOM_W)
        set(v) = sp.edit().putInt("customW", v).apply()

    var customH: Int
        get() = sp.getInt("customH", DEFAULT_CUSTOM_H)
        set(v) = sp.edit().putInt("customH", v).apply()

    /** Размер, который ГУ просила в VIDEO_ENCODER_INIT в последней сессии; 0 = ещё не было. */
    var lastHuW: Int
        get() = sp.getInt("lastHuW", 0)
        set(v) = sp.edit().putInt("lastHuW", v).apply()

    var lastHuH: Int
        get() = sp.getInt("lastHuH", 0)
        set(v) = sp.edit().putInt("lastHuH", v).apply()

    /** Сохранить размер, запрошенный ГУ (нули и мусор не пишем). */
    fun saveHuSize(w: Int, h: Int) {
        if (w > 0 && h > 0) sp.edit().putInt("lastHuW", w).putInt("lastHuH", h).apply()
    }

    /** Итоговая геометрия видео: своё разрешение (если включено и валидно) или [videoMode]. Перекодирование учитывается через effective(). */
    val videoGeometry: VideoGeometry
        get() = CustomVideoMode.resolve(customRes, customW, customH, videoMode)

    /** Ручной DPI интерфейса AA (AaDensity), 0 = авто (density режима). Читается один раз на подключение. */
    var aaDensity: Int
        get() = AaDensity.parse(sp.getInt("aaDensity", AaDensity.AUTO))
        set(v) = sp.edit().putInt("aaDensity", AaDensity.parse(v)).apply()

    /** Частота кадров (имя FpsSetting, по умолчанию Авто). Читается один раз на подключение. */
    var fpsSetting: FpsSetting
        get() = FpsSetting.parse(sp.getString("fpsSetting", FpsSetting.DEFAULT.name))
        set(v) = sp.edit().putString("fpsSetting", v.name).apply()

    /** Марка автомобиля для SDR вместо «Google» (CAR_MAKES); null = по умолчанию. Читается на подключение. */
    var carMake: String?
        get() = sp.getString("carMake", null)?.takeIf { it in CAR_MAKES }
        set(v) = sp.edit().apply { if (v == null) remove("carMake") else putString("carMake", v) }.apply()

    /** Машина из раздела «Мой автомобиль» (имя CarPreset); null = не выбрана. Сам выбор только подпись, настройки пишет [applyCar]. */
    var carPreset: CarPreset?
        get() = CarPreset.parse(sp.getString("carPreset", null))
        set(v) = sp.edit().apply { if (v == null) remove("carPreset") else putString("carPreset", v.name) }.apply()

    /** Текущие значения настроек, которые выставляет выбор машины. */
    val carSettings: CarSettings
        get() = CarSettings(transcode, videoMode, aaDensity, fpsSetting, musicRate)

    /** Выбрать машину и записать её рекомендованные настройки. */
    fun applyCar(p: CarPreset) {
        val s = p.settings
        sp.edit()
            .putString("carPreset", p.name)
            .putBoolean("transcode", s.transcode)
            .putString("videoMode", s.videoMode.name)
            .putInt("aaDensity", s.aaDensity)
            .putString("fpsSetting", s.fps.name)
            .putString("musicRate", s.musicRate.name)
            .apply()
    }

    /** Источник звука для микрофона AA: машина / телефон / авто (ГУ, при молчании 2 с - телефон). */
    var micMode: MicMode
        get() = MicMode.parse(sp.getString("micMode", MicMode.AUTO.key))
        set(v) = sp.edit().putString("micMode", v.key).apply()

    /** Вместе с запросом записи у ГУ слать MODULE_STATUS VR=1/0 (как Baidu). */
    var micVrStatus: Boolean
        get() = sp.getBoolean("micVrStatus", true)
        set(v) = sp.edit().putBoolean("micVrStatus", v).apply()

    /** Рабочий стол: громкость двумя пальцами у правого края. На Honda Vezel 20832125 включена всегда. */
    var volumeSwipe: Boolean
        get() = sp.getBoolean("volumeSwipe", false)
        set(v) = sp.edit().putBoolean("volumeSwipe", v).apply()

    /** Сообщать ГУ о звонках (TelephonyManager -> MODULE_STATUS PHONE + TELE_STATE); по умолчанию выкл. Читается на подключение. */
    var callsToHu: Boolean
        get() = sp.getBoolean("callsToHu", false)
        set(v) = sp.edit().putBoolean("callsToHu", v).apply()

    /** Трек, обложка и прогресс из AA -> MEDIA_INFO / MEDIA_PROGRESS_BAR. Читается на подключение. */
    var metaMusic: Boolean
        get() = sp.getBoolean("metaMusic", true)
        set(v) = sp.edit().putBoolean("metaMusic", v).apply()

    /** Обложка трека в MEDIA_INFO не больше 16 КБ вместо 30 КБ (приборка Honda CR-V 2026, SEMIDRIVE X9, h219/h606). По умолчанию выкл. Читается на подключение. */
    var metaArt16k: Boolean
        get() = sp.getBoolean("metaArt16k", false)
        set(v) = sp.edit().putBoolean("metaArt16k", v).apply()

    /** Подсказки поворотов из AA -> NAVI_NEXT_TURN_INFO (если ГУ подписалась). Читается на подключение. */
    var metaNavi: Boolean
        get() = sp.getBoolean("metaNavi", true)
        set(v) = sp.edit().putBoolean("metaNavi", v).apply()

    /** Поле 6 NAVI_NEXT_TURN_INFO: bytes-иконка (как 8.6.7). */
    var naviIcon: Boolean
        get() = sp.getBoolean("naviIcon", true)
        set(v) = sp.edit().putBoolean("naviIcon", v).apply()

    /** Поле 6 NAVI_NEXT_TURN_INFO: int32 time (как apollo-DuerOS). */
    var naviTime: Boolean
        get() = sp.getBoolean("naviTime", true)
        set(v) = sp.edit().putBoolean("naviTime", v).apply()

    val naviField6: NaviField6 get() = NaviField6.of(naviIcon, naviTime)

    /** MEDIA_PROGRESS_BAR в секундах вместо мс (если ГУ покажет прогресс в 1000 раз больше). */
    var progressSeconds: Boolean
        get() = sp.getBoolean("progressSeconds", false)
        set(v) = sp.edit().putBoolean("progressSeconds", v).apply()

    /** Время видеопакета CarLife в мс вместо секунд (раздел для разработчиков, по умолчанию выкл). Читается на подключение. */
    var videoTimeMs: Boolean
        get() = sp.getBoolean("videoTimeMs", false)
        set(v) = sp.edit().putBoolean("videoTimeMs", v).apply()

    /** Предупреждение про видео в движении в разделе «Приложения для магнитолы» уже показано (один раз). */
    var appsWarningShown: Boolean
        get() = sp.getBoolean("appsWarningShown", false)
        set(v) = sp.edit().putBoolean("appsWarningShown", v).apply()

    /** Пресет эквалайзера (EqPreset.key); полосы и preamp хранятся отдельно, пресет — только подпись. */
    var eqPreset: EqPreset
        get() = EqPreset.parse(sp.getString("eqPreset", EqPreset.FLAT.key))
        set(v) = sp.edit().putString("eqPreset", v.key).apply()

    /** Полосы (CSV, дБ) и preamp; запись сразу применяется к мосту через EqLive. */
    var eq: EqSettings
        get() = EqSettings(EqSettings.parseBands(sp.getString("eqBands", null)), sp.getInt("eqPreamp", 0)).normalized()
        set(v) {
            val n = v.normalized()
            sp.edit().putString("eqBands", n.bandsCsv()).putInt("eqPreamp", n.preamp).apply()
            EqLive.settings = n
        }

    /** Последние значения «Своего»: возврат к нему после пробы пресетов. */
    var eqCustom: EqSettings
        get() = EqSettings(EqSettings.parseBands(sp.getString("eqCustomBands", null)), sp.getInt("eqCustomPreamp", 0)).normalized()
        set(v) {
            val n = v.normalized()
            sp.edit().putString("eqCustomBands", n.bandsCsv()).putInt("eqCustomPreamp", n.preamp).apply()
        }

    companion object {
        const val DEFAULT_CUSTOM_W = 1920
        const val DEFAULT_CUSTOM_H = 720
    }
}

/** Марки для настройки «Марка автомобиля» (канонические английские написания). */
val CAR_MAKES = listOf(
    "Honda", "Mazda", "Toyota", "Nissan", "Hyundai", "Kia", "Volkswagen", "Skoda", "Ford",
    "Chevrolet", "Mitsubishi", "Subaru", "Lexus", "Changan", "Haval", "Chery", "Geely",
)

/** Состояние моста для экрана и диагностики; пишет сервис, читает activity (один процесс). */
object AaState {
    @Volatile var status: String = "не запущено"
    @Volatile var running: Boolean = false
    val frames = AtomicLong(0)
    @Volatile var bytes: Long = 0
    @Volatile var codecConfigs: Long = 0
    @Volatile var bridgeSent: Long = 0
    @Volatile var bridgeDropped: Long = 0
    @Volatile var audioBytes: Long = 0

    /** Ошибка настройки, из-за которой мост не стартует; null = всё в порядке. */
    @Volatile var setupError: String? = null

    fun reset() {
        frames.set(0)
        bytes = 0
        codecConfigs = 0
        bridgeSent = 0
        bridgeDropped = 0
        audioBytes = 0
    }

    fun summary(): String =
        "МОСТ: $status\nкадров: ${frames.get()} (config $codecConfigs, ${bytes / 1024} КиБ)\n" +
            "в CarLife отправлено $bridgeSent, отброшено $bridgeDropped, звук ${audioBytes / 1024} КиБ"
}
