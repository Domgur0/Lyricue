package com.domgur0.lyricue.data.lyrics

import com.domgur0.lyricue.data.model.TrackQuery

/**
 * Search variants for a track: Spotify often gives Traditional Chinese titles and
 * romanised artist names, which community databases index in Simplified Chinese.
 */
object QueryVariants {

    fun of(
        query: TrackQuery,
        convert: (String) -> String = ::toSimplified,
    ): List<TrackQuery> {
        val titles = listOf(query.title, convert(query.title)).distinct()
        val artists = listOf(query.artist, convert(query.artist)).distinct()
        val out = LinkedHashSet<TrackQuery>()
        // Same-script first, then only the title converted, then only the artist,
        // then both: keeps the exact-match chance highest.
        for (title in titles) {
            for (artist in artists) {
                out += query.copy(title = title, artist = artist)
            }
        }
        return out.toList()
    }

    /** Android ICU handles Traditional → Simplified; a no-op when unavailable. */
    fun toSimplified(text: String): String = runCatching {
        android.icu.text.Transliterator
            .getInstance("Traditional-Simplified")
            .transliterate(text)
    }.getOrDefault(text)
}
