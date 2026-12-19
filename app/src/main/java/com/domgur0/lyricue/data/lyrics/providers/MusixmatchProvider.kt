package com.domgur0.lyricue.data.lyrics.providers

import com.domgur0.lyricue.core.Http
import com.domgur0.lyricue.data.lyrics.LrcParser
import com.domgur0.lyricue.data.lyrics.LyricsProvider
import com.domgur0.lyricue.data.lyrics.TextMatch
import com.domgur0.lyricue.data.model.Lyrics
import com.domgur0.lyricue.data.model.TrackQuery
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Musixmatch, through the public desktop web API.
 *
 * The API hands out a short-lived guest token per IP ([token.get]); the token then
 * authorises a fuzzy search and the subtitle (LRC) endpoint. No account or API key
 * of the user is needed, which is why this provider is safe to ship enabled.
 */
class MusixmatchProvider : LyricsProvider {

    override val name: String = "Musixmatch"

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var token: String? = null

    @Volatile
    private var tokenAt = 0L

    override suspend fun fetch(query: TrackQuery): Lyrics? {
        if (query.title.isBlank()) return null
        val userToken = userToken() ?: return null
        val track = search(query, userToken) ?: return null
        val trackId = track["track_id"]?.jsonPrimitive?.longOrNull ?: return null
        if (trackId <= 0L) return null

        val subtitleUrl = buildString {
            append(BASE).append("/track.subtitle.get?app_id=").append(APP_ID)
            append("&track_id=").append(trackId)
            append("&subtitle_format=lrc&format=json")
            append("&usertoken=").append(encode(userToken))
        }
        val subtitle = runCatching { json.parseToJsonElement(Http.get(subtitleUrl) ?: return null) }
            .getOrNull()?.jsonObject ?: return null
        val body = subtitle.messageBody() ?: return null
        val lrc = body["subtitle"]?.jsonObject?.get("subtitle_body")?.jsonPrimitive?.contentOrNull
            ?: return null
        val lines = LrcParser.parse(lrc)
        if (lines.isEmpty()) return null
        return Lyrics(lines, name, synced = lines.any { it.timeMs > 0 })
    }

    private suspend fun userToken(): String? {
        val now = System.currentTimeMillis()
        token?.let { if (now - tokenAt < 8 * 60_000L) return it }
        val url = "$BASE/token.get?app_id=$APP_ID&user_language=en"
        val raw = Http.get(url, HEADERS) ?: return null
        val node = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val body = node.messageBody() ?: return null
        val value = body["user_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return null
        token = value
        tokenAt = now
        return value
    }

    private suspend fun search(query: TrackQuery, userToken: String): JsonObject? {
        val text = buildString {
            append(query.title)
            if (query.artist.isNotBlank()) append(' ').append(query.artist)
        }
        val url = buildString {
            append(BASE).append("/macro.search?app_id=").append(APP_ID)
            append("&q=").append(encode(text))
            append("&page_size=5&page=1&s_track_rating=desc&format=json")
            append("&usertoken=").append(encode(userToken))
        }
        val raw = Http.get(url, HEADERS) ?: return null
        val node = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val list = node.messageBody()?.get("track_list")?.let { element ->
            (element as? JsonArray) ?: element.jsonObject["track_list"] as? JsonArray
        } ?: return null

        val candidates = list.mapNotNull { entry ->
            entry.jsonObject["track"]?.jsonObject
        }
        if (candidates.isEmpty()) return null
        return candidates.firstOrNull { track ->
            val title = track["track_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            TextMatch.similarity(query.title, title) >= 0.6
        } ?: candidates.first()
    }

    private fun JsonObject.messageBody(): JsonObject? =
        this["message"]?.jsonObject?.get("body")?.jsonObject

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private companion object {
        const val BASE = "https://apic-desktop.musixmatch.com/ws/1.1"
        const val APP_ID = "web-desktop-app-v1.0"
        val HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36",
            "Accept" to "application/json",
            "Cookie" to "x-mxm-token-guid=" + java.util.UUID.randomUUID(),
        )
    }
}
