package com.domgur0.lyricue.data.lyrics.providers

import android.util.Base64
import com.domgur0.lyricue.core.Http
import com.domgur0.lyricue.data.lyrics.LrcParser
import com.domgur0.lyricue.data.lyrics.LyricsProvider
import com.domgur0.lyricue.data.lyrics.TextMatch
import com.domgur0.lyricue.data.model.Lyrics
import com.domgur0.lyricue.data.model.TrackQuery
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * QQ Music through its legacy web endpoints.
 *
 * Search returns `songmid`; the lyric endpoint then answers LRC plus an aligned
 * translation track. These endpoints are not documented, but they are public and
 * rate-limit friendly, so they are a good Chinese-catalogue fallback after NetEase.
 */
class QqMusicProvider : LyricsProvider {

    override val name: String = "QQ 音乐"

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

        val score = TextMatch.score(
            title = query.title,
            artist = query.artist,
            candidateTitle = best.name,
            candidateArtist = best.artist,
            durationMs = query.durationMs,
            candidateDurationMs = best.durationMs,
        )
        if (score < 0.60) return null

        return lyrics(best.mid)
    }

    private suspend fun search(keyword: String): List<Song>? {
        // The rich search endpoint sometimes rate-limits with HTTP 500; the smart-box
        // endpoint still answers and is enough to resolve a songmid.
        legacySearch(keyword)?.takeIf { it.isNotEmpty() }?.let { return it }
        return smartBoxSearch(keyword)
    }

    private suspend fun legacySearch(keyword: String): List<Song>? {
        val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp" +
            "?w=${URLEncoder.encode(keyword, "UTF-8")}&format=json&n=10&p=1&new_json=1&cr=1&t=0"
        val body = Http.get(url, HEADERS) ?: return null
        val root = parseJson(body) ?: return null
        val list = root["data"]?.jsonObject?.get("song")?.jsonObject?.get("list")?.jsonArray
            ?: return emptyList()

        return list.mapNotNull { element ->
            runCatching {
                val node = element.jsonObject
                val mid = node.string("mid")?.takeIf { it.isNotBlank() } ?: return@runCatching null
                Song(
                    mid = mid,
                    name = node.string("name").orEmpty(),
                    artist = node["singer"]?.jsonArray
                        ?.mapNotNull { it.jsonObject.string("name")?.takeIf(String::isNotBlank) }
                        ?.joinToString(", ")
                        .orEmpty(),
                    durationMs = (node["interval"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000L,
                )
            }.getOrNull()
        }
    }

    /** Fallback search: returns mid/name/singer only, without durations. */
    private suspend fun smartBoxSearch(keyword: String): List<Song>? {
        val url = "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg" +
            "?key=${URLEncoder.encode(keyword, "UTF-8")}&format=json"
        val body = Http.get(url, HEADERS) ?: return null
        val root = parseJson(body) ?: return null
        val list = root["data"]?.jsonObject?.get("song")?.jsonObject?.get("itemlist")?.jsonArray
            ?: return emptyList()

        return list.mapNotNull { element ->
            runCatching {
                val node = element.jsonObject
                val mid = node.string("mid")?.takeIf { it.isNotBlank() } ?: return@runCatching null
                Song(
                    mid = mid,
                    name = node.string("name").orEmpty(),
                    artist = node.string("singer").orEmpty(),
                    durationMs = 0L,
                )
            }.getOrNull()
        }
    }

    private suspend fun lyrics(songMid: String): Lyrics? {
        val url = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg" +
            "?songmid=$songMid&format=json&nobase64=1&g_tk=5381"
        val body = Http.get(url, HEADERS) ?: return null
        val root = parseJson(body) ?: return null

        val rawLyric = decodeIfBase64(root.string("lyric").orEmpty())
        if (rawLyric.isBlank()) return null
        val translation = decodeIfBase64(root.string("trans").orEmpty())

        val lines = LrcParser.parse(rawLyric, translation.ifBlank { null })
        if (lines.isEmpty()) return null
        return Lyrics(lines = lines, provider = name, synced = true)
    }

    /** QQ sometimes returns base64 even with `nobase64=1`; detect and decode it. */
    private fun decodeIfBase64(value: String): String {
        if (value.isBlank()) return ""
        val trimmed = value.trim()
        if (trimmed.startsWith("[")) return trimmed
        return runCatching {
            String(Base64.decode(trimmed, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrDefault(trimmed)
    }

    private fun parseJson(body: String): JsonObject? {
        var text = body.trim()
        // Strip a JSONP wrapper if the endpoint returns one.
        if (!text.startsWith("{") && text.contains("(") && text.endsWith(")")) {
            text = text.substringAfter("(").substringBeforeLast(")")
        }
        return runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
    }

    private fun JsonObject.string(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private data class Song(
        val mid: String,
        val name: String,
        val artist: String,
        val durationMs: Long,
    )

    private companion object {
        val HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
            "Referer" to "https://y.qq.com/portal/player.html",
            "Accept" to "application/json, text/plain, */*",
        )
    }
}
