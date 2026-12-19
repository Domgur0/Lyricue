package com.domgur0.lyricue.data.lyrics

import com.domgur0.lyricue.data.model.Lyrics
import com.domgur0.lyricue.data.model.TrackQuery

/** A lyrics backend. Implementations must be side-effect free and safe to call concurrently. */
interface LyricsProvider {
    val name: String

    /** Returns `null` when the provider has no usable synced lyrics for the query. */
    suspend fun fetch(query: TrackQuery): Lyrics?
}
