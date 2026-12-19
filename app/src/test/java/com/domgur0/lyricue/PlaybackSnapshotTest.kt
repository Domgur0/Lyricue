package com.domgur0.lyricue

import com.domgur0.lyricue.data.model.LyricLine
import com.domgur0.lyricue.lsp.LyricIndex
import com.domgur0.lyricue.lsp.PlaybackSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure JVM tests for the shared playback clock and lyric index. */
class PlaybackSnapshotTest {

    private fun snapshot(
        positionMs: Long = 10_000L,
        speed: Float = 1f,
        playing: Boolean = true,
        durationMs: Long = 200_000L,
        anchorAt: Long = 1_000L,
        title: String = "song",
    ) = PlaybackSnapshot(
        title = title,
        artist = "artist",
        album = "album",
        durationMs = durationMs,
        positionMs = positionMs,
        speed = speed,
        isPlaying = playing,
        anchorAt = anchorAt,
    )

    @Test
    fun pausedClockDoesNotAdvance() {
        val clock = snapshot(playing = false)
        assertEquals(10_000L, clock.positionAt(1_000L + 60_000L))
    }

    @Test
    fun playingClockAdvancesWithElapsedTime() {
        val clock = snapshot(positionMs = 10_000L, anchorAt = 1_000L)
        assertEquals(12_000L, clock.positionAt(3_000L))
    }

    @Test
    fun playbackSpeedIsApplied() {
        val clock = snapshot(positionMs = 10_000L, speed = 1.5f, anchorAt = 1_000L)
        assertEquals(13_000L, clock.positionAt(3_000L))
    }

    @Test
    fun positionIsClampedToDuration() {
        val clock = snapshot(positionMs = 199_000L, durationMs = 200_000L, anchorAt = 1_000L)
        assertEquals(200_000L, clock.positionAt(10_000L))
    }

    @Test
    fun positionNeverGoesNegative() {
        val clock = snapshot(positionMs = 0L, anchorAt = 1_000L)
        assertEquals(0L, clock.positionAt(500L))
    }

    @Test
    fun smallLaggingReportKeepsOurClock() {
        val clock = snapshot(positionMs = 10_000L, anchorAt = 1_000L)
        val now = 3_000L // our clock says 12_000
        val incoming = snapshot(positionMs = 11_500L, anchorAt = now) // 500ms behind
        val merged = clock.mergedWith(incoming, now)
        assertEquals(12_000L, merged.positionMs)
        assertEquals(now, merged.anchorAt)
    }

    @Test
    fun largeJumpIsTreatedAsSeek() {
        val clock = snapshot(positionMs = 10_000L, anchorAt = 1_000L)
        val now = 3_000L // our clock says 12_000
        val incoming = snapshot(positionMs = 60_000L, anchorAt = now)
        val merged = clock.mergedWith(incoming, now)
        assertEquals(60_000L, merged.positionMs)
    }

    @Test
    fun backwardsSeekIsAccepted() {
        val clock = snapshot(positionMs = 60_000L, anchorAt = 1_000L)
        val now = 3_000L // our clock says 62_000
        val incoming = snapshot(positionMs = 5_000L, anchorAt = now)
        val merged = clock.mergedWith(incoming, now)
        assertEquals(5_000L, merged.positionMs)
    }

    @Test
    fun trackChangeResetsClock() {
        val clock = snapshot(positionMs = 60_000L, anchorAt = 1_000L)
        val incoming = snapshot(positionMs = 0L, anchorAt = 3_000L, title = "another")
        val merged = clock.mergedWith(incoming, 3_000L)
        assertEquals("another", merged.title)
        assertEquals(0L, merged.positionMs)
    }

    @Test
    fun pauseTransitionUsesReportedPosition() {
        val clock = snapshot(positionMs = 10_000L, anchorAt = 1_000L)
        val incoming = snapshot(positionMs = 13_000L, playing = false, anchorAt = 3_000L)
        val merged = clock.mergedWith(incoming, 3_000L)
        assertEquals(13_000L, merged.positionMs)
        assertEquals(13_000L, merged.positionAt(9_999L))
    }

    // ── Lyric index ──────────────────────────────────────────────────────────

    private val lines = listOf(
        LyricLine(0L, "intro"),
        LyricLine(5_000L, "a"),
        LyricLine(10_000L, "b"),
        LyricLine(10_000L, "b2"),
        LyricLine(20_000L, "c"),
    )

    @Test
    fun indexBeforeFirstLineIsMinusOne() {
        assertEquals(-1, LyricIndex.indexAt(lines, -1L))
    }

    @Test
    fun indexReturnsLastLineAtOrBeforePosition() {
        assertEquals(1, LyricIndex.indexAt(lines, 5_000L))
        assertEquals(1, LyricIndex.indexAt(lines, 9_999L))
        assertEquals(3, LyricIndex.indexAt(lines, 10_000L))
        assertEquals(4, LyricIndex.indexAt(lines, 99_000L))
    }

    @Test
    fun emptyLyricsHasNoIndex() {
        assertEquals(-1, LyricIndex.indexAt(emptyList(), 1_000L))
    }
}
