package com.carlife.mirror.audio

/**
 * 播放器会话的纯逻辑：点赞动作识别、进度、会话挑选。
 *
 * 原先在自带桌面的 `launcher.PhoneLogic.kt` 里，桌面淘汰后只把仪表盘 / MEDIA_INFO 真正用到的那部分抬出来，
 * 与 UI 无关，可在 JVM 上单测。
 */
object MusicLogic {
    data class Action(val id: String, val name: String)

    private val LIKE = listOf(
        "like", "love", "heart", "favorite", "favourite", "thumb", "нрав", "люб", "избран",
        "أعجبني", "مفضلة", "j'aime", "j’aime", "favori", "coup de cœur", "喜欢", "收藏", "红心",
    )
    private val UNLIKE = listOf(
        "unlike", "unfavorite", "unfavourite", "remove", "убрать", "удалить",
        "إزالة", "حذف", "retirer", "supprimer", "取消",
    )
    private val DISLIKE = listOf(
        "dislike", "дизлайк", "не нрав", "لم يعجبني", "n'aime pas", "n’aime pas", "不喜欢",
    )

    /** 「喜欢」动作，若播放器提供。 */
    fun findLike(actions: List<Action>): Action? = actions.firstOrNull { isLike(it) }

    fun isLike(a: Action): Boolean {
        val s = "${a.id} ${a.name}".lowercase()
        if (DISLIKE.any { it in s }) return false
        return LIKE.any { it in s }
    }

    /** 已点亮（心形已填充）：名字形如 unlike / 「取消收藏」。 */
    fun isLiked(a: Action): Boolean {
        val s = "${a.id} ${a.name}".lowercase()
        return UNLIKE.any { it in s }
    }

    /**
     * 播放进度 0..1：以 [updatedAt] 为基准，播放中按 [speed] 外推。
     * null = 播放器没给时长或位置（此时不画进度条）。
     */
    fun progress(position: Long, updatedAt: Long, speed: Float, playing: Boolean, duration: Long, now: Long): Float? {
        if (duration <= 0 || position < 0) return null
        val pos = if (playing) position + ((now - updatedAt) * speed).toLong() else position
        return (pos.toFloat() / duration).coerceIn(0f, 1f)
    }

    /**
     * 选会话：正在播的（首选播放器优先），否则首选播放器，否则第一个。
     * [chosenOnly] = 只认首选播放器的会话，别人的（哪怕在播）不占位；没有就是 null。
     */
    fun <T> pickSession(
        sessions: List<T>,
        pkgOf: (T) -> String,
        playing: (T) -> Boolean,
        preferred: String?,
        chosenOnly: Boolean = false,
        chip: Set<String> = emptySet(),
    ): T? {
        if (chosenOnly) {
            val own = sessions.filter { pkgOf(it) == preferred }
            return own.firstOrNull(playing) ?: sessions.firstOrNull { playing(it) && pkgOf(it) in chip } ?: own.firstOrNull()
        }
        val live = sessions.filter(playing)
        return live.firstOrNull { pkgOf(it) == preferred } ?: live.firstOrNull()
            ?: sessions.firstOrNull { pkgOf(it) == preferred }
            ?: sessions.firstOrNull()
    }
}
