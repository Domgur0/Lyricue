package com.domgur0.lyricue.data.spotify

import com.domgur0.lyricue.core.Http
import com.domgur0.lyricue.data.model.PlaybackSourceKind
import com.domgur0.lyricue.data.model.Track
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** The small slice of the Spotify Web API this app needs. */
class SpotifyApi(private val auth: SpotifyAuth) {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun currentlyPlaying(): Track? {
        val body = authorizedGet("/me/player/currently-playing") ?: return null
        if (body.isBlank()) return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val item = root["item"]?.jsonObject ?: return null

        val artists = item["artists"]?.jsonArray
            ?.mapNotNull { it.jsonObject.string("name")?.takeIf(String::isNotBlank) }
            ?.joinToString(", ")
            .orEmpty()

        val artwork = item["album"]?.jsonObject?.get("images")?.jsonArray
            ?.mapNotNull { image ->
                val node = runCatching { image.jsonObject }.getOrNull() ?: return@mapNotNull null
                val url = node.string("url") ?: return@mapNotNull null
                url to (node["width"]?.jsonPrimitive?.intOrNull ?: 0)
            }
            ?.maxByOrNull { it.second }
            ?.first

        return Track(
            id = item.string("id"),
            title = item.string("name").orEmpty(),
            artist = artists,
            album = item["album"]?.jsonObject?.string("name"),
            artworkUrl = artwork,
            durationMs = item["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0L,
            positionMs = root["progress_ms"]?.jsonPrimitive?.longOrNull ?: 0L,
            isPlaying = root["is_playing"]?.jsonPrimitive?.contentOrNull == "true",
            source = PlaybackSourceKind.Spotify,
        )
    }

    suspend fun pause(): Boolean = authorizedSend("PUT", "/me/player/pause") != null

    suspend fun resume(): Boolean = authorizedSend("PUT", "/me/player/play") != null

    suspend fun next(): Boolean = authorizedSend("POST", "/me/player/next") != null

    suspend fun previous(): Boolean = authorizedSend("POST", "/me/player/previous") != null

    suspend fun seek(positionMs: Long): Boolean =
        authorizedSend("PUT", "/me/player/seek?position_ms=$positionMs") != null

    private suspend fun authorizedGet(path: String): String? {
        val token = auth.accessToken() ?: return null
        return Http.get(BASE_URL + path, mapOf("Authorization" to "Bearer $token"))
    }

    private suspend fun authorizedSend(method: String, path: String): String? {
        val token = auth.accessToken() ?: return null
        return Http.send(method, BASE_URL + path, mapOf("Authorization" to "Bearer $token"))
    }

    private fun JsonObject.string(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private companion object {
        const val BASE_URL = "https://api.spotify.com/v1"
    }
}
