package com.domgur0.lyricue

import com.domgur0.lyricue.lsp.OverlayNotificationRules
import com.domgur0.lyricue.lsp.OverlayNotificationRules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayNotificationRulesTest {

    @Test
    fun hiddenOrNotShownShowsOnlyShowAction() {
        val spec = OverlayNotificationRules.spec(shown = false, locked = false, hidden = true)
        assertEquals(listOf(Action.SHOW), spec.actions)
        assertEquals("悬浮歌词未显示", spec.title)
    }

    @Test
    fun shownUnlockedOffersLockAndHide() {
        val spec = OverlayNotificationRules.spec(shown = true, locked = false, hidden = false)
        assertEquals(listOf(Action.LOCK, Action.HIDE), spec.actions)
        assertEquals("悬浮歌词显示中", spec.title)
    }

    @Test
    fun shownLockedOffersUnlockAndHide() {
        val spec = OverlayNotificationRules.spec(shown = true, locked = true, hidden = false)
        assertEquals(listOf(Action.UNLOCK, Action.HIDE), spec.actions)
        assertEquals("悬浮歌词已锁定", spec.title)
    }

    @Test
    fun onlyPlaybackOwnerMayNotify() {
        assertTrue(
            OverlayNotificationRules.shouldNotify(
                packageName = "com.spotify.music",
                sourcePackage = "com.spotify.music",
                lspEnabled = true,
                noBackground = true,
                overlayEnabled = true,
            ),
        )
        assertFalse(
            OverlayNotificationRules.shouldNotify(
                packageName = "com.netease.cloudmusic",
                sourcePackage = "com.spotify.music",
                lspEnabled = true,
                noBackground = true,
                overlayEnabled = true,
            ),
        )
        assertFalse(
            OverlayNotificationRules.shouldNotify(
                packageName = "com.spotify.music",
                sourcePackage = "com.spotify.music",
                lspEnabled = true,
                noBackground = false,
                overlayEnabled = true,
            ),
        )
        assertFalse(
            OverlayNotificationRules.shouldNotify(
                packageName = "com.spotify.music",
                sourcePackage = "com.spotify.music",
                lspEnabled = false,
                noBackground = true,
                overlayEnabled = true,
            ),
        )
        // Hidden overlay (overlayEnabled=false) must still keep the notification so
        // its "显示歌词" action can bring the lyrics back.
        assertTrue(
            OverlayNotificationRules.shouldNotify(
                packageName = "com.spotify.music",
                sourcePackage = "com.spotify.music",
                lspEnabled = true,
                noBackground = true,
                overlayEnabled = false,
            ),
        )
    }
}
