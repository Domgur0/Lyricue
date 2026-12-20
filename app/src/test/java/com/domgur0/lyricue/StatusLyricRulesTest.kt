package com.domgur0.lyricue

import com.domgur0.lyricue.platform.StatusLyricRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusLyricRulesTest {

    @Test
    fun displayPrefersTheCurrentLine() {
        assertEquals("Hello", StatusLyricRules.display("Song", "Hello"))
    }

    @Test
    fun displayFallsBackToTitleBeforeFirstLineOrWithoutLyrics() {
        assertEquals("Song", StatusLyricRules.display("Song", null))
        assertEquals("Song", StatusLyricRules.display("Song", ""))
        assertEquals("Song", StatusLyricRules.display("Song", "   "))
        assertNull(StatusLyricRules.display("", null))
        assertNull(StatusLyricRules.display("   ", "  "))
    }

    @Test
    fun sameSongSameLineHasSameKey() {
        assertEquals(
            StatusLyricRules.key("Song", "Hello"),
            StatusLyricRules.key("Song", "Hello"),
        )
    }

    @Test
    fun newSongWithSameLineGetsANewKey() {
        assertNotEquals(
            StatusLyricRules.key("Song A", "Hello"),
            StatusLyricRules.key("Song B", "Hello"),
        )
    }

    @Test
    fun sameSongNewLineGetsANewKey() {
        assertNotEquals(
            StatusLyricRules.key("Song", "Hello"),
            StatusLyricRules.key("Song", "World"),
        )
    }
}
