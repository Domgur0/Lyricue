package com.domgur0.lyricue.slim

import android.os.SystemClock
import com.domgur0.lyricue.data.lyrics.QueryVariants
import com.domgur0.lyricue.data.lyrics.providers.LrclibProvider
import com.domgur0.lyricue.data.lyrics.providers.NeteaseProvider
import com.domgur0.lyricue.data.lyrics.providers.QqMusicProvider
import com.domgur0.lyricue.data.model.LyricLine
import com.domgur0.lyricue.data.model.TrackQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Fetches synced lyrics for the current track inside the hooked music-app process.
 * Reuses the same provider chain as the main app (NetEase, LRCLIB, QQ) with the
 * traditional/simplified query variants, and drops stale results when the track
 * changes while a request is in flight.
 */
internal object SlimLyrics {

    private const val RETRY_MS = 10_000L
    private const val MAX_ATTEMPTS = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var key: String? = null
    @Volatile private var lastAttemptAt = 0L
    @Volatile private var attempts = 0

    /** Requests lyrics for the track; no-op while the same track is already loaded,
     *  in flight, or has used up its retries. Failed attempts are retried on a
     *  cooldown so a transient network error does not leave the song lyric-less. */
    fun fetch(
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        onResult: (List<LyricLine>) -> Unit,
    ) {
        if (title.isBlank()) return
        val newKey = "$title|$artist|${durationMs / 1000}"
        if (newKey == key) return
        val now = SystemClock.elapsedRealtime()
        if (newKey == attemptedKey) {
            if (attempts >= MAX_ATTEMPTS) return
            if (now - lastAttemptAt < RETRY_MS) return
        } else {
            attemptedKey = newKey
            attempts = 0
        }
        attempts++
        lastAttemptAt = now
        key = newKey

        scope.launch {
            val query = TrackQuery(title, artist, album, durationMs)
            val fetched = listOf(NeteaseProvider(), LrclibProvider(), QqMusicProvider())
                .firstNotNullOfOrNull { provider ->
                    QueryVariants.of(query).firstNotNullOfOrNull { variant ->
                        runCatching { provider.fetch(variant) }
                            .onFailure { SlimPublisher.log("${provider.name} failed: ${it.message}") }
                            .getOrNull()
                    }
                }
            if (key != newKey) return@launch
            if (fetched == null) {
                // Allow a retry on the next publish call, on a cooldown.
                key = null
                return@launch
            }
            val result = fetched.lines
            if (result.isNotEmpty()) onResult(result)
        }
    }

    @Volatile private var attemptedKey = ""
}
