package com.domgur0.lyricue.data.lyrics

import com.domgur0.lyricue.core.LyricsSource
import com.domgur0.lyricue.core.SettingsStore
import com.domgur0.lyricue.data.lyrics.providers.AmllProvider
import com.domgur0.lyricue.data.lyrics.providers.LrclibProvider
import com.domgur0.lyricue.data.lyrics.providers.MusixmatchProvider
import com.domgur0.lyricue.data.lyrics.providers.NeteaseProvider
import com.domgur0.lyricue.data.lyrics.providers.QqMusicProvider
import com.domgur0.lyricue.data.lyrics.providers.SpicyLyricsProvider
import com.domgur0.lyricue.data.lyrics.providers.SpotifyLyricsProvider
import com.domgur0.lyricue.data.model.Lyrics
import com.domgur0.lyricue.data.model.Track
import com.domgur0.lyricue.data.model.TrackQuery
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Resolves lyrics for a track, trying providers in user-configured order and
 * keeping a small in-memory LRU cache so a 300 ms ticker never hits the network.
 */
class LyricsRepository(private val settings: SettingsStore) {

    private val spotify = SpotifyLyricsProvider(settings)
    private val netease = NeteaseProvider()
    private val qq = QqMusicProvider()
    private val lrclib = LrclibProvider()
    private val musixmatch = MusixmatchProvider()
    private val amll = AmllProvider()
    private val spicy = SpicyLyricsProvider(settings)

    private val mutex = Mutex()
    private val cache = object : LinkedHashMap<String, Lyrics>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lyrics>?): Boolean =
            size > CACHE_SIZE
    }

    suspend fun lyricsFor(track: Track): Lyrics {
        cacheValue(track.cacheKey)?.let { return it }

        val query = TrackQuery(
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            spotifyId = track.id,
        )

        // Try exact first, then Simplified-Chinese variants (Spotify often uses Traditional).
        val chain = providers()
        val result = QueryVariants.of(query).firstNotNullOfOrNull { variant ->
            chain.firstNotNullOfOrNull { provider ->
                runCatching { provider.fetch(variant) }.getOrNull()
            }
        } ?: Lyrics.Empty

        synchronized(cache) { cache[track.cacheKey] = result }
        return result
    }

    fun invalidate(track: Track) {
        synchronized(cache) { cache.remove(track.cacheKey) }
    }

    fun clearCache() {
        synchronized(cache) { cache.clear() }
    }

    private fun cacheValue(key: String): Lyrics? = synchronized(cache) { cache[key] }

    private fun providers(): List<LyricsProvider> = when (settings.lyricsSource.value) {
        LyricsSource.Auto -> {
            val chain = mutableListOf<LyricsProvider>()
            if (settings.spDc.value.isNotBlank()) chain += spotify
            chain += netease
            chain += qq
            chain += lrclib
            chain += musixmatch
            chain += amll
            if (settings.spicyKey.value.isNotBlank()) chain += spicy
            chain
        }

        LyricsSource.Spotify -> listOf(spotify)
        LyricsSource.Netease -> listOf(netease)
        LyricsSource.Qq -> listOf(qq)
        LyricsSource.Lrclib -> listOf(lrclib)
        LyricsSource.Musixmatch -> listOf(musixmatch)
        LyricsSource.Amll -> listOf(amll)
        LyricsSource.Spicy -> listOf(spicy)
    }

    private companion object {
        const val CACHE_SIZE = 24
    }
}
