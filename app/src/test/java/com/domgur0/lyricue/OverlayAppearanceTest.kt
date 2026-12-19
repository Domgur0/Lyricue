package com.domgur0.lyricue

import com.domgur0.lyricue.lsp.OverlayAppearance
import com.domgur0.lyricue.lsp.ScrollTiming
import com.domgur0.lyricue.lsp.OverlayVisibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM tests for the appearance codec and overlay visibility rules. */
class OverlayAppearanceTest {

    @Test
    fun factoryNormalizesOutOfRangeValues() {
        val normalized = OverlayAppearance.of(fontSize = 99, lines = 9, opacity = 2f)
        assertEquals(32, normalized.fontSize)
        assertEquals(3, normalized.lines)
        assertEquals(1f, normalized.opacity, 0.0001f)
    }

    @Test
    fun factoryFallsBackToDefaults() {
        val defaults = OverlayAppearance.of()
        assertEquals(22, defaults.fontSize)
        assertEquals(2, defaults.lines)
        assertTrue(defaults.noBackground)
        assertFalse(defaults.flyme)
    }

    // ── Visibility ───────────────────────────────────────────────────────────

    @Test
    fun scrollFinishesBeforeTheLineEnds() {
        // 10 s line: at 8 s the scroll is already complete.
        assertEquals(1f, ScrollTiming.progress(8_000L, 0L, 10_000L), 0.001f)
        assertEquals(0.625f, ScrollTiming.progress(5_000L, 0L, 10_000L), 0.001f)
        assertEquals(0f, ScrollTiming.progress(-1_000L, 0L, 10_000L), 0.001f)
        assertEquals(0f, ScrollTiming.progress(5_000L, 5_000L, 5_000L), 0.001f)
    }

    @Test
    fun overlayOnlyShowsWhenEnabledAndAppIsNotShowing() {
        assertTrue(OverlayVisibility.canShow(true, false, false))
        assertFalse(OverlayVisibility.canShow(false, false, false))
        assertFalse(OverlayVisibility.canShow(true, true, false))
        assertFalse(OverlayVisibility.canShow(true, false, true))
    }

    @Test
    fun pausedOverlayHidesAfterGrace() {
        assertFalse(OverlayVisibility.pausedTooLong(2, 1_000L, 4_000L))
        assertTrue(OverlayVisibility.pausedTooLong(2, 1_000L, 7_000L))
        assertFalse(OverlayVisibility.pausedTooLong(3, 1_000L, 99_000L))
    }

    @Test
    fun staleStateDropsOverlay() {
        assertFalse(OverlayVisibility.stale(1_000L, 5_000L))
        assertTrue(OverlayVisibility.stale(1_000L, 20_000L))
    }
}
