package com.domgur0.lyricue.data.lyrics.providers

import com.domgur0.lyricue.core.Http
import com.domgur0.lyricue.data.lyrics.LrcParser
import com.domgur0.lyricue.data.lyrics.LyricsProvider
import com.domgur0.lyricue.data.lyrics.TextMatch
import com.domgur0.lyricue.data.model.Lyrics
import com.domgur0.lyricue.data.model.TrackQuery
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * LRCLIB (https://lrclib.net) — a free, keyless, community lyrics database.
 * Preferred because it returns time-synced LRC for almost every popular release.
 */
class LrclibProvider : LyricsProvider {

    override val name: String = "LRCLIB"

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(query: TrackQuery): Lyrics? {
        exactMatch(query)?.let { return it }
        return search(query)
    }

    private suspend fun exactMatch(query: TrackQuery): Lyrics? {
        val url = buildString {
            append("https://lrclib.net/api/get?")
            append("track_name=").append(encode(query.title))
            append("&artist_name=").append(encode(query.artist))
            query.album?.let { append("&album_name=").append(encode(it)) }
            if (query.durationMs > 0) append("&duration=").append(query.durationMs / 1000)
        }
        val body = Http.get(url, HEADERS) ?: return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        return toLyrics(root)
    }

    private suspend fun search(query: TrackQuery): Lyrics? {
        val url = buildString {
            append("https://lrclib.net/api/search?")
            append("track_name=").append(encode(query.title))
            append("&artist_name=").append(encode(query.artist))
        }
        val body = Http.get(url, HEADERS) ?: return null
        val results = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return null

        return results
            .mapNotNull { element -> runCatching { element.jsonObject }.getOrNull() }
            .filter { it["instrumental"]?.jsonPrimitive?.contentOrNull != "true" }
            .maxByOrNull { candidate ->
                TextMatch.score(
                    title = query.title,
                    artist = query.artist,
                    candidateTitle = candidate.string("trackName"),
                    candidateArtist = candidate.string("artistName"),
                    durationMs = query.durationMs,
                    candidateDurationMs = (candidate["duration"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000,
                )
            }
            ?.let { toLyrics(it) }
    }

    private fun toLyrics(node: JsonObject): Lyrics? {
        val synced = node.string("syncedLyrics").takeIf { it.isNotBlank() } ?: return null
        val lines = LrcParser.parse(synced)
        if (lines.isEmpty()) return null
        return Lyrics(lines = lines, provider = name, synced = true)
    }

    private fun JsonObject.string(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private companion object {
        val HEADERS = mapOf(
            "User-Agent" to "Lyricue/2.0 (https://github.com/Domgur0)",
            "Accept" to "application/json",
        )
    }
}
