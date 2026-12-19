package com.domgur0.lyricue

import com.domgur0.lyricue.data.lyrics.providers.QqMusicProvider
import com.domgur0.lyricue.data.model.TrackQuery
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Network smoke test for the QQ Music provider.
 *
 * It hits the real endpoints, so it needs connectivity; it exists because the
 * provider's parsing is otherwise impossible to trust without a device.
 */
class QqProviderNetworkTest {

    @Test
    fun fetchesSyncedLyricsForAKnownSong() = runBlocking {
        org.junit.Assume.assumeTrue(
            "Set LYRICUE_LIVE_TESTS=1 to run live network tests",
            System.getenv("LYRICUE_LIVE_TESTS") == "1",
        )
        val lyrics = QqMusicProvider().fetch(
            TrackQuery(title = "晴天", artist = "周杰伦", album = null, durationMs = 269_000),
        )

        assertNotNull("QQ Music should return lyrics for 晴天", lyrics)
        val lines = requireNotNull(lyrics).lines
        assertTrue("expected a real lyric document, got ${lines.size} lines", lines.size > 10)
        assertTrue(lines.first().timeMs >= 0L)
        assertTrue(
            "timestamps must be sorted",
            lines.zipWithNext().all { (a, b) -> a.timeMs <= b.timeMs },
        )
    }
}
