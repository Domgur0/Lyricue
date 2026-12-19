package com.domgur0.lyricue.data.lyrics.providers

import android.util.Log
import com.domgur0.lyricue.core.Http
import com.domgur0.lyricue.core.SettingsStore
import com.domgur0.lyricue.data.lyrics.LyricsProvider
import com.domgur0.lyricue.data.model.LyricLine
import com.domgur0.lyricue.data.model.Lyrics
import com.domgur0.lyricue.data.model.TrackQuery
import com.domgur0.lyricue.data.spotify.SpotifyTotp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Spotify's own lyrics ("color lyrics"), the same data the Spotify client shows.
 *
 * This is not a public API: the web player authenticates with the user's `sp_dc`
 * cookie plus a time-based one-time password derived from a rotating secret that
 * ships in the web player bundle. The secret list is fetched from
 * [spot-secrets-go](https://github.com/xyloflake/spot-secrets-go) and cached, then
 * the resulting token is used against `spclient.wg.spotify.com/color-lyrics/v2`.
 *
 * Everything here is best-effort: when the cookie is missing/expired, the secret
 * list is unreachable, or Spotify changes the endpoint, the provider returns `null`
 * and the normal fallback chain (NetEase → QQ → LRCLIB) takes over.
 */
class SpotifyLyricsProvider(private val settings: SettingsStore) : LyricsProvider {

    override val name: String = "Spotify 官方"

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(query: TrackQuery): Lyrics? {
        val trackId = query.spotifyId?.takeIf { it.isNotBlank() } ?: return null
        val spDc = settings.spDc.value.trim()
        if (spDc.isEmpty()) return null

        val token = SpotifyWebToken.token(spDc) ?: return null
        val body = Http.get(
            url = "https://spclient.wg.spotify.com/color-lyrics/v2/track/$trackId?format=json&market=from_token",
            headers = mapOf(
                "Authorization" to "Bearer $token",
                "App-platform" to "WebPlayer",
                "User-Agent" to USER_AGENT,
            ),
        ) ?: return null

        return parse(body)
    }

    private fun parse(body: String): Lyrics? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val lyrics = root["lyrics"]?.jsonObject ?: return null
        val rawLines = lyrics["lines"]?.jsonArray ?: return null

        val lines = rawLines.mapNotNull { element ->
            val node = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val words = node.string("words")?.trim().orEmpty()
            if (words.isEmpty() || words == "♪") return@mapNotNull null
            val start = node["startTimeMs"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
            LyricLine(timeMs = start, text = words)
        }

        if (lines.isEmpty()) return null
        // An unsynced document gives every line startTimeMs = 0; fall through instead.
        if (lines.all { it.timeMs == 0L }) return null

        return Lyrics(
            lines = lines.sortedBy { it.timeMs },
            provider = name,
            synced = true,
        )
    }

    private fun JsonObject.string(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    }
}

/**
 * Exchanges the `sp_dc` cookie for a web-player access token.
 *
 * The token needs a TOTP generated from a secret that has to be fetched regularly,
 * so both the token and the secret list are cached in memory.
 */
private object SpotifyWebToken {

    private const val TAG = "Lyricue/SpotifyWebToken"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private var token: String? = null
    private var expiresAt = 0L
    private var tokenOwner: String? = null

    private var secret: ByteArray? = null
    private var secretVersion: String = ""
    private var secretFetchedAt = 0L

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun token(spDc: String): String? {
        val cached = token
        if (cached != null && tokenOwner == spDc && System.currentTimeMillis() < expiresAt - 60_000L) {
            return cached
        }

        val now = serverTime() ?: System.currentTimeMillis() / 1000
        val (secretBytes, version) = ensureSecret() ?: return null
        val totp = totp(now, secretBytes)

        val url = buildString {
            append("https://open.spotify.com/api/token?reason=transport&productType=web-player")
            append("&totp=").append(totp)
            append("&totpVer=").append(version)
            append("&ts=").append(System.currentTimeMillis() / 1000)
        }
        val body = Http.get(url, mapOf("User-Agent" to USER_AGENT, "Cookie" to "sp_dc=$spDc"))
            ?: return null

        val node = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        if (node["isAnonymous"]?.jsonPrimitive?.contentOrNull == "true") {
            Log.w(TAG, "sp_dc is invalid or expired")
            return null
        }
        val accessToken = node["accessToken"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return null
        val expiry = node["accessTokenExpirationTimestampMs"]?.jsonPrimitive?.longOrNull
            ?: (System.currentTimeMillis() + 3_600_000L)

        token = accessToken
        expiresAt = expiry
        tokenOwner = spDc
        return accessToken
    }

    private suspend fun serverTime(): Long? {
        val body = Http.get("https://open.spotify.com/api/server-time", mapOf("User-Agent" to USER_AGENT))
            ?: return null
        val node = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val seconds = node["serverTime"]?.jsonPrimitive?.doubleOrNull ?: return null
        return seconds.toLong()
    }

    private suspend fun ensureSecret(): Pair<ByteArray, String>? {
        val cached = secret
        if (cached != null && System.currentTimeMillis() - secretFetchedAt < SECRET_TTL_MS) {
            return cached to secretVersion
        }

        for (url in SECRET_URLS) {
            val body = Http.get(url, mapOf("User-Agent" to USER_AGENT)) ?: continue
            val parsed = parseSecretDict(body) ?: continue
            secret = parsed.first
            secretVersion = parsed.second
            secretFetchedAt = System.currentTimeMillis()
            return parsed
        }
        Log.w(TAG, "Unable to fetch Spotify TOTP secrets")
        return null
    }

    /** Picks the newest entry of the secret dictionary and decodes its key. */
    private fun parseSecretDict(body: String): Pair<ByteArray, String>? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val newest = root.keys
            .mapNotNull { key -> key.toIntOrNull()?.let { it to key } }
            .maxByOrNull { it.first }
            ?: return null
        val numbers = root[newest.second]?.jsonArray ?: return null
        val values = IntArray(numbers.size)
        numbers.forEachIndexed { index, element ->
            values[index] = element.jsonPrimitive.intOrNull ?: return null
        }
        return SpotifyTotp.decodeSecret(values) to newest.second
    }

    private fun totp(serverTimeSeconds: Long, secret: ByteArray): String =
        SpotifyTotp.generate(serverTimeSeconds, secret)

    private const val SECRET_TTL_MS = 6 * 60 * 60 * 1000L

    private val SECRET_URLS = listOf(
        "https://raw.githubusercontent.com/xyloflake/spot-secrets-go/main/secrets/secretDict.json",
        "https://cdn.jsdelivr.net/gh/xyloflake/spot-secrets-go@main/secrets/secretDict.json",
        "https://github.com/xyloflake/spot-secrets-go/raw/main/secrets/secretDict.json",
    )
}
