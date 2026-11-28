package com.carlife.mirror.audio

/**
 * 导航 / 音乐包名清单。
 *
 * 原先住在自带桌面里（`launcher.NavigatorPick`），主屏镜像方案不再带桌面，但"哪几个包算导航"
 * 这件事仍然决定音频路由：导航播报要单独拆到 TTS 通道（ch4），媒体留在 MEDIA（ch3）。
 * 所以这里只保留纯包名表，删掉所有与桌面 UI/车型提示相关的成员。
 */
object NavPackages {
    const val YANDEX_NAVI = "ru.yandex.yandexnavi"
    const val YANDEX_MAPS = "ru.yandex.yandexmaps"
    const val GOOGLE_MAPS = "com.google.android.apps.maps"
    const val DGIS = "ru.dublgis.dgismobile"
    const val WAZE = "com.waze"
    /** 高德地图（手机版）。 */
    const val AMAP = "com.autonavi.minimap"
    /** 高德地图车机版（单独装在手机上）。 */
    const val AMAP_AUTO = "com.autonavi.amapauto"
    /** 百度地图、腾讯地图：国内与车机都常见。 */
    const val BAIDU_MAPS = "com.baidu.BaiduMap"
    const val TENCENT_MAPS = "com.tencent.map"

    val KNOWN = listOf(YANDEX_NAVI, YANDEX_MAPS, DGIS, GOOGLE_MAPS, WAZE, "app.organicmaps")
    /** 阿拉伯语/法语界面：只有 Google 地图与 Waze。 */
    val KNOWN_AR = listOf(GOOGLE_MAPS, WAZE)
    /** 中文界面：高德、高德车机版、百度、腾讯。 */
    val KNOWN_ZH = listOf(AMAP, AMAP_AUTO, BAIDU_MAPS, TENCENT_MAPS)

    /** 界面语言决定的可选清单。 */
    fun known(arabic: Boolean, chinese: Boolean = false): List<String> = when {
        chinese -> KNOWN_ZH
        arabic -> KNOWN_AR
        else -> KNOWN
    }

    /** 全部导航包（含中文/阿拉伯语清单），音频路由用它判断"这是不是导航在说话"。 */
    val ALL: List<String> = (KNOWN + KNOWN_AR + KNOWN_ZH).distinct()

    fun isNav(pkg: String): Boolean = pkg in ALL
}
