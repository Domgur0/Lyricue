package com.domgur0.lyricue.data.lyrics.providers

import com.domgur0.lyricue.core.Http
import com.domgur0.lyricue.data.lyrics.LrcParser
import com.domgur0.lyricue.data.lyrics.LyricsProvider
import com.domgur0.lyricue.data.model.Lyrics
import com.domgur0.lyricue.data.model.TrackQuery

/**
 * AMLL TTML DB — the community catalogue Melisma uses for Apple Music-style,
 * word-timed Japanese/Chinese lyrics. Its service is keyed by platform id, so this
 * provider only fires when the track carries a Spotify id.
 */
class AmllProvider : LyricsProvider {

    override val name: String = "AMLL (Melisma)"

    override suspend fun fetch(query: TrackQuery): Lyrics? {
        val id = query.spotifyId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val raw = Http.get("$BASE/spotify/$id?format=lrc")
            ?.takeIf { it.contains('[') } ?: return null
        val lines = LrcParser.parse(raw)
        if (lines.isEmpty()) return null
        return Lyrics(lines, name, synced = lines.any { it.timeMs > 0 })
    }

    private companion object {
        const val BASE = "https://amll-ttml-db.stevexmh.net"
    }
}
