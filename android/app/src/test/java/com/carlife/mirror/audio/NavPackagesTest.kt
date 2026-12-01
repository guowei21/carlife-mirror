package com.carlife.mirror.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavPackagesTest {
    @Test fun chineseListHasAmap() {
        assertTrue(NavPackages.known(arabic = false, chinese = true).contains(NavPackages.AMAP))
    }

    @Test fun arabicListHasNoYandex() {
        assertTrue(!NavPackages.known(arabic = true).contains(NavPackages.YANDEX_NAVI))
    }

    @Test fun allCoversEveryList() {
        for (pkg in NavPackages.KNOWN + NavPackages.KNOWN_AR + NavPackages.KNOWN_ZH) {
            assertTrue("$pkg 不在 ALL 里", NavPackages.isNav(pkg))
        }
    }

    @Test fun nonNavPackageIsRejected() {
        assertTrue(!NavPackages.isNav("com.example.music"))
    }
}

class MusicLogicTest {
    @Test fun likeActionIsFound() {
        val action = MusicLogic.findLike(listOf(MusicLogic.Action("unlike", "取消收藏")))
        assertEquals("unlike", action?.id)
    }

    @Test fun dislikeIsNotLike() {
        assertTrue(!MusicLogic.isLike(MusicLogic.Action("dislike", "不喜欢")))
    }

    @Test fun progressIsClamped() {
        val p = MusicLogic.progress(10_000, 0, 1f, playing = true, duration = 10_000, now = 20_000)
        assertEquals(1f, p!!, 0.001f)
    }

    @Test fun progressIsNullWithoutDuration() {
        assertNull(MusicLogic.progress(10, 0, 1f, playing = true, duration = 0, now = 10))
    }

    @Test fun preferredSessionWins() {
        val sessions = listOf("a", "b")
        val picked = MusicLogic.pickSession(sessions, { it }, { it == "b" }, preferred = "b")
        assertEquals("b", picked)
    }
}