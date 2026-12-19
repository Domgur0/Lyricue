package com.domgur0.lyricue.lsp

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
 * Fetches lyrics once per track inside Spotify's process and shares them with both
 * overlays (the in-Spotify one and the SystemUI one). Fetching here instead of in the
 * overlay matters: the module keeps running while Spotify is in the background, so the
 * SystemUI overlay still gets lyrics.
 */
internal object SystemUiLyrics {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var key: String? = null

    @Volatile
    private var inFlight = false

    @Volatile
    private var lastTitle = ""

    @Volatile
    private var lastArtist = ""

    @Volatile
    private var lastLines: List<LyricLine> = emptyList()

    @Volatile
    private var lastSentAt = 0L

    /** Called with the finished lines; used by the in-Spotify overlay. */
    @Volatile
    var onResult: ((title: String, lines: List<LyricLine>) -> Unit)? = null
        set(value) {
            field = value
            // A fetch may have finished before the overlay attached; hand it over now.
            val lines = lastLines
            if (value != null && lines.isNotEmpty()) value(lastTitle, lines)
        }

    fun ensure(title: String, artist: String, album: String, durationMs: Long) {
        if (!OverlayPrefs.lspEnabled) return
        if (title.isBlank()) return
        val newKey = "$title|$artist|${durationMs / 1000}"
        if (newKey == key) return

        key = newKey
        inFlight = true
        lastTitle = title
        lastArtist = artist
        lastLines = emptyList()

        scope.launch {
            val fetched = listOf(NeteaseProvider(), LrclibProvider(), QqMusicProvider())
                .firstNotNullOfOrNull { provider ->
                    com.domgur0.lyricue.data.lyrics.QueryVariants
                        .of(TrackQuery(title, artist, album, durationMs))
                        .firstNotNullOfOrNull { query ->
                            runCatching { provider.fetch(query) }
                                .onFailure { XposedLog.log("${provider.name} failed: $it") }
                                .getOrNull()
                        }
                }
            inFlight = false
            if (key != newKey) return@launch
            if (fetched == null) {
                // Failed: clear the key so the next ensure() retries instead of
                // treating this track as already fetched forever.
                key = null
                return@launch
            }
            val lines = fetched.lines
            lastLines = lines
            lastSentAt = SystemClock.elapsedRealtime()
            LspPublisher.publishLyrics(title, artist, lines)
            main.post { onResult?.invoke(title, lines) }
        }
    }

    /** Current lines for the in-Spotify overlay / status-bar publishers. */
    fun currentLines(): List<LyricLine>? = lastLines.ifEmpty { null }

    /** Re-send cached lyrics to the app (called when it subscribes). */
    fun sendToApp() {
        if (lastLines.isEmpty()) return
        LspPublisher.publishLyrics(lastTitle, lastArtist, lastLines)
    }

    /** SystemUI can restart mid-track; re-send the cached lines every 20 seconds. */
    fun republishIfStale(now: Long) {
        if (lastLines.isEmpty()) return
        if (now - lastSentAt < 20_000) return
        lastSentAt = now
        LspPublisher.publishLyrics(lastTitle, lastArtist, lastLines)
    }
}
