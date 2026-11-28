package com.carlife.mirror.audio

/**
 * Navigation packages whose speech goes to the CarLife TTS/VR channel while the rest of the media mix
 * stays on MEDIA. Selected by uid, not by usage: several navigators (Yandex Nav­i­ga­tor on Redmi Note 15
 * Pro+, stand 20.11) tag their prompts USAGE_MEDIA instead of NAVIGATION_GUIDANCE.
 */
internal object NavPackages {
    const val YANDEX_NAVI = "ru.yandex.yandexnavi"
    const val YANDEX_MAPS = "ru.yandex.yandexmaps"
    const val GOOGLE_MAPS = "com.google.android.apps.maps"
    const val DGIS = "ru.dublgis.dgismobile"
    const val WAZE = "com.waze"
    const val AMAP = "com.autonavi.minimap"
    const val AMAP_AUTO = "com.autonavi.amapauto"

    val KNOWN = listOf(YANDEX_NAVI, YANDEX_MAPS, DGIS, GOOGLE_MAPS, WAZE, "app.organicmaps")
    val KNOWN_ZH = listOf(AMAP, AMAP_AUTO)

    /** Everything that may speak navigation, in one list for the loopback rule. */
    val ALL: List<String> = (KNOWN + KNOWN_ZH).distinct()
}
