package com.carlife.mirror.aa

/**
 * Режим моста: что ГУ получает по CarLife. В этой сборке режим один - DESKTOP: свой рабочий стол на
 * виртуальном экране телефона (нужна активация). Ключ "aa" из старых настроек читается как DESKTOP,
 * чтобы обновление с версии с Android Auto не оставляло пользователя без режима.
 *
 * Режим снимается на подключение (хост и сессия), а не читается на лету.
 */
enum class BridgeMode(val key: String) {
    DESKTOP("desktop");

    companion object {
        val DEFAULT = DESKTOP

        /** Trusted-дисплеи и права активации есть с Android 13; ниже режим DESKTOP недоступен. */
        const val DESKTOP_MIN_SDK = 33

        /** По ключу из prefs; неизвестное/пустое/старое "aa" = DESKTOP. */
        fun parse(key: String?): BridgeMode = DEFAULT

        fun desktopSupported(sdk: Int) = sdk >= DESKTOP_MIN_SDK

        /** Режим, который реально применяется: на Android ниже 13 DESKTOP всё равно единственный, но недоступный. */
        fun effective(stored: BridgeMode, sdk: Int): BridgeMode = stored

        /** Живой хост (grace после обрыва USB) годится новой сессии только того же режима. */
        fun hostReusable(hostMode: BridgeMode, wanted: BridgeMode) = hostMode == wanted
    }
}
