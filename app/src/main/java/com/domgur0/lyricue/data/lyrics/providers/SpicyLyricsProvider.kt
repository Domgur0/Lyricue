package com.domgur0.lyricue.data.lyrics.providers

import com.domgur0.lyricue.core.Http
import com.domgur0.lyricue.core.SettingsStore
import com.domgur0.lyricue.data.lyrics.LyricsProvider
import com.domgur0.lyricue.data.lyrics.TextMatch
import com.domgur0.lyricue.data.model.LyricLine
import com.domgur0.lyricue.data.model.Lyrics
import com.domgur0.lyricue.data.model.TrackQuery
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Spicy Lyrics' catalogue (https://developers.spicylyrics.org).
 *
 * Their API requires a per-app client key (`sl_pk_…`) that a user creates in the
 * catalogue, so this provider stays dormant until a key is configured in settings.
 * Supports line- and syllable-timed bodies; syllable text is joined into one line.
 */
class SpicyLyricsProvider(private val settings: SettingsStore) : LyricsProvider {

    override val name: String = "Spicy Lyrics"

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetch(query: TrackQuery): Lyrics? {
        val key = settings.spicyKey.value.trim()
        if (key.isBlank() || query.title.isBlank()) return null

        val id = search(query, key) ?: return null
        val raw = Http.get("$BASE/v1/lyrics/$id", headers(key)) ?: return null
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val body = root["Body"]?.jsonObject ?: return null
        val lines = when {
            body["Content"] is JsonArray -> timedLines(body["Content"]!!.jsonArray)
            body["Lines"] is JsonArray -> staticLines(body["Lines"]!!.jsonArray)
            else -> emptyList()
        }
        if (lines.isEmpty()) return null
        return Lyrics(lines, name, synced = lines.any { it.timeMs > 0 })
    }

    private suspend fun search(query: TrackQuery, key: String): String? {
        val url = buildString {
            append(BASE).append("/v1/tracks/search?title=").append(encode(query.title))
            if (query.artist.isNotBlank()) append("&artist=").append(encode(query.artist))
            query.album?.takeIf { it.isNotBlank() }?.let { append("&album=").append(encode(it)) }
            if (query.durationMs > 0) append("&duration=").append(query.durationMs / 1000.0)
        }
        val raw = Http.get(url, headers(key)) ?: return null
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val body = root["Body"]?.jsonObject ?: return null
        val results = body["Results"] as? JsonArray ?: return null
        val candidates = results.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
        return candidates.firstOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun timedLines(content: JsonArray): List<LyricLine> {
        val out = ArrayList<LyricLine>(content.size)
        content.forEach { element ->
            val item = element as? JsonObject ?: return@forEach
            if (item["Type"]?.jsonPrimitive?.contentOrNull.equals("Interlude", ignoreCase = true)) {
                return@forEach
            }
            val text = item.text().takeIf { it.isNotBlank() } ?: return@forEach
            val start = item["StartTime"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val translated = item["TranslatedText"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
            out += LyricLine((start * 1000).toLong(), text, translated)
        }
        return out
    }

    private fun staticLines(lines: JsonArray): List<LyricLine> {
        val out = ArrayList<LyricLine>(lines.size)
        lines.forEach { element ->
            val item = element as? JsonObject ?: return@forEach
            val text = item["Text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (text.isBlank()) return@forEach
            val start = item["StartTime"]?.jsonPrimitive?.doubleOrNull
            val translated = item["TranslatedText"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
            out += LyricLine(((start ?: 0.0) * 1000).toLong(), text, translated)
        }
        return out
    }

    /** A syllable line's text lives under Lead.Syllables / Background groups. */
    private fun JsonObject.text(): String {
        (this["Text"]?.jsonPrimitive?.contentOrNull)?.takeIf { it.isNotBlank() }?.let { return it }
        val builder = StringBuilder()
        fun appendSyllables(syllables: JsonArray?) {
            syllables?.forEach { element ->
                val syllable = element as? JsonObject ?: return@forEach
                builder.append(syllable["Text"]?.jsonPrimitive?.contentOrNull.orEmpty())
            }
        }
        appendSyllables(this["Lead"]?.jsonObject?.get("Syllables") as? JsonArray)
        (this["Background"] as? JsonArray)?.forEach { group ->
            appendSyllables((group as? JsonObject)?.get("Syllables") as? JsonArray)
        }
        return builder.toString().trim()
    }

    private fun headers(key: String) = mapOf(
        "Authorization" to "Bearer $key",
        "Accept" to "application/json",
    )

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private companion object {
        const val BASE = "https://api.spicylyrics.org"
    }
}
