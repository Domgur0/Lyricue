package com.domgur0.lyricue.data.lyrics.providers

import com.domgur0.lyricue.core.Http
import com.domgur0.lyricue.data.lyrics.LrcParser
import com.domgur0.lyricue.data.lyrics.LyricsProvider
import com.domgur0.lyricue.data.lyrics.TextMatch
import com.domgur0.lyricue.data.model.Lyrics
import com.domgur0.lyricue.data.model.TrackQuery
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * NetEase Cloud Music — the best coverage for Chinese releases, and the only
 * provider here that also returns an aligned translation track (`tlyric`).
 *
 * Only the public web endpoints are used: a search call followed by the lyric
 * call. Failures degrade silently to the next provider.
 */
class NeteaseProvider : LyricsProvider {

    override val name: String = "网易云音乐"

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(query: TrackQuery): Lyrics? {
        val songs = search("${query.title} ${query.artist}") ?: return null
        if (songs.isEmpty()) return null

        val best = songs.maxByOrNull { song ->
            TextMatch.score(
                title = query.title,
                artist = query.artist,
                candidateTitle = song.name,
                candidateArtist = song.artist,
                durationMs = query.durationMs,
                candidateDurationMs = song.durationMs,
            )
        } ?: return null

        // Reject obviously wrong matches instead of showing a stranger's lyrics.
        val score = TextMatch.score(
            title = query.title,
            artist = query.artist,
            candidateTitle = best.name,
            candidateArtist = best.artist,
            durationMs = query.durationMs,
            candidateDurationMs = best.durationMs,
        )
        if (score < 0.62) return null

        return lyrics(best.id)
    }

    private suspend fun search(keyword: String): List<Song>? {
        val body = Http.postForm(
            url = "https://music.163.com/api/search/get",
            form = mapOf(
                "s" to keyword,
                "type" to "1",
                "offset" to "0",
                "limit" to "10",
                "total" to "true",
            ),
            headers = HEADERS,
        ) ?: return null

        val result = runCatching {
            json.parseToJsonElement(body).jsonObject["result"]?.jsonObject
        }.getOrNull() ?: return null

        val songs = result["songs"]?.jsonArray ?: return emptyList()
        return songs.mapNotNull { element ->
            runCatching {
                val node = element.jsonObject
                Song(
                    id = node["id"]?.jsonPrimitive?.longOrNull ?: return@runCatching null,
                    name = node.string("name"),
                    artist = node["artists"]?.jsonArray
                        ?.mapNotNull { it.jsonObject.string("name").ifBlank { null } }
                        ?.joinToString(", ")
                        .orEmpty(),
                    durationMs = node["duration"]?.jsonPrimitive?.longOrNull ?: 0L,
                )
            }.getOrNull()
        }
    }

    private suspend fun lyrics(songId: Long): Lyrics? {
        val body = Http.get(
            url = "https://music.163.com/api/song/lyric?id=$songId&lv=-1&kv=-1&tv=-1&rv=-1",
            headers = HEADERS,
        ) ?: return null

        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val lrc = root["lrc"]?.jsonObject?.string("lyric").orEmpty()
        if (lrc.isBlank()) return null

        val translation = root["tlyric"]?.jsonObject?.string("lyric").orEmpty()
        // `rv=-1` asks for the romanization track (pinyin for Chinese, romaji for Japanese).
        val romanization = root["romalrc"]?.jsonObject?.string("lyric").orEmpty()
        val lines = LrcParser.parse(
            raw = lrc,
            translationRaw = translation.ifBlank { null },
            romanizationRaw = romanization.ifBlank { null },
        )
        if (lines.isEmpty()) return null
        return Lyrics(lines = lines, provider = name, synced = true)
    }

    private fun JsonObject.string(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private data class Song(
        val id: Long,
        val name: String,
        val artist: String,
        val durationMs: Long,
    )

    private companion object {
        val HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0 Safari/537.36",
            "Referer" to "https://music.163.com/",
            "Cookie" to "os=pc; appver=2.9.7",
            "Accept" to "application/json, text/plain, */*",
        )
    }
}
