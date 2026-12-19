package com.domgur0.lyricue.data.model

/** Where the currently playing track was read from. */
enum class PlaybackSourceKind { Spotify, MediaSession, Lsp }

/** A snapshot of the track that is playing right now. */
data class Track(
    val id: String?,
    val title: String,
    val artist: String,
    val album: String? = null,
    val artworkUrl: String? = null,
    val artwork: android.graphics.Bitmap? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val source: PlaybackSourceKind = PlaybackSourceKind.Spotify,
    val speed: Float = 1f,
) {
    /** Stable key used for the lyrics cache. */
    val cacheKey: String
        get() = id?.let { "spotify:$it" }
            ?: "search:${title.lowercase()}:${artist.lowercase()}:${durationMs / 1000}"
}

/** One synced lyric line, optionally carrying its translation and romanization. */
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val translation: String? = null,
    val romanization: String? = null,
)

/** A parsed lyrics document. */
data class Lyrics(
    val lines: List<LyricLine>,
    val provider: String,
    val synced: Boolean,
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    companion object {
        val Empty = Lyrics(emptyList(), "", synced = false)
    }
}

/** What the lyrics layer needs to look a song up. */
data class TrackQuery(
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long,
    val spotifyId: String? = null,
)
