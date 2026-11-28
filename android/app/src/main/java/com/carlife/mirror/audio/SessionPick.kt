package com.carlife.mirror.audio

/**
 * Picks the MediaSession the head unit should hear about. Pure logic so the choice is the same on every
 * Android version and can be unit tested.
 */
internal object SessionPick {

    /**
     * The session to show: the preferred player while it is playing, otherwise whatever is playing,
     * otherwise the preferred player, otherwise the first session.
     *
     * [chosenOnly] restricts the answer to the preferred package and the players that were once chosen on
     * the phone ([chip]); the previous launcher used it so its music card never jumped to another app.
     */
    fun <T> pick(
        sessions: List<T>,
        pkgOf: (T) -> String,
        playing: (T) -> Boolean,
        preferred: String?,
        chosenOnly: Boolean = false,
        chip: Set<String> = emptySet(),
    ): T? {
        if (chosenOnly) {
            val own = sessions.filter { pkgOf(it) == preferred }
            return own.firstOrNull(playing)
                ?: sessions.firstOrNull { playing(it) && pkgOf(it) in chip }
                ?: own.firstOrNull()
        }
        val live = sessions.filter(playing)
        return live.firstOrNull { pkgOf(it) == preferred }
            ?: live.firstOrNull()
            ?: sessions.firstOrNull { pkgOf(it) == preferred }
            ?: sessions.firstOrNull()
    }
}
