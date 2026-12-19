package com.domgur0.lyricue

import com.domgur0.lyricue.data.lyrics.providers.AmllProvider
import com.domgur0.lyricue.data.lyrics.providers.MusixmatchProvider
import com.domgur0.lyricue.data.model.TrackQuery
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live checks for the new providers. They need the network; when it is unavailable
 * they are skipped rather than failing the build.
 */
class NewProvidersNetworkTest {

    private fun online(): Boolean = runCatching {
        java.net.Socket().use { socket ->
            socket.connect(java.net.InetSocketAddress("apic-desktop.musixmatch.com", 443), 3_000)
        }
        true
    }.getOrDefault(false)

    @Test
    fun musixmatchReturnsSyncedLyrics() = runBlocking {
        org.junit.Assume.assumeTrue(
            "Set LYRICUE_LIVE_TESTS=1 to run live network tests",
            System.getenv("LYRICUE_LIVE_TESTS") == "1",
        )
        if (!online()) return@runBlocking
        val lyrics = MusixmatchProvider().fetch(
            TrackQuery("Never Gonna Give You Up", "Rick Astley", null, 213_000L),
        )
        assertTrue("Musixmatch should return lines", lyrics?.lines?.isNotEmpty() == true)
    }

    @Test
    fun amllReturnsLyricsForSpotifyId() = runBlocking {
        org.junit.Assume.assumeTrue(
            "Set LYRICUE_LIVE_TESTS=1 to run live network tests",
            System.getenv("LYRICUE_LIVE_TESTS") == "1",
        )
        if (!online()) return@runBlocking
        val lyrics = AmllProvider().fetch(
            TrackQuery(
                title = "Never Gonna Give You Up",
                artist = "Rick Astley",
                album = null,
                durationMs = 213_000L,
                spotifyId = "4cOdK2wGLETKBW3PvgPWqT",
            ),
        )
        assertTrue("AMLL should return lines", lyrics?.lines?.isNotEmpty() == true)
    }
}
