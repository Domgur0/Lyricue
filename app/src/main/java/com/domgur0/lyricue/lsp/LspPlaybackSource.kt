package com.domgur0.lyricue.lsp

import android.os.SystemClock
import com.domgur0.lyricue.core.PlayerHub
import com.domgur0.lyricue.data.model.PlaybackSourceKind
import com.domgur0.lyricue.data.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Playback state pushed by the LSPosed module (running inside Spotify).
 *
 * Push source: the receiver folds each report into a [PlaybackSnapshot] clock and
 * nudges [PlayerHub]. All position math lives in [PlaybackSnapshot], so the app and
 * the module can never disagree about seek handling or monotonic time.
 */
object LspPlaybackSource {

    private const val STALE_MS = 30_000L
    private const val CONNECTED_MS = 12_000L
    private const val PAUSED_STALE_MS = 120_000L

    @Volatile
    private var clock: PlaybackSnapshot? = null

    @Volatile
    private var artworkUrl: String? = null

    @Volatile
    private var trackId: String? = null

    /** Cover decoded from the module's downscaled JPEG; kept until the track changes. */
    @Volatile
    private var artwork: android.graphics.Bitmap? = null

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile
    var lastReceivedAt: Long = 0L
        private set

    /** Returns false when the payload is unusable (e.g. an empty player session). */
    fun update(json: String, artworkBytes: ByteArray? = null): Boolean {
        val node = runCatching { JSONObject(json) }.getOrNull() ?: return false
        val title = node.optString("title")
        if (title.isBlank()) return false

        val now = SystemClock.elapsedRealtime()
        val artist = node.optString("artist")
        val previous = clock
        val trackChanged = previous == null || previous.title != title || previous.artist != artist
        if (trackChanged) artwork = null

        if (artworkBytes != null && artworkBytes.isNotEmpty()) {
            artwork = runCatching {
                android.graphics.BitmapFactory.decodeByteArray(artworkBytes, 0, artworkBytes.size)
            }.getOrNull() ?: artwork
        }

        val incoming = PlaybackSnapshot(
            title = title,
            artist = artist,
            album = node.optString("album"),
            durationMs = node.optLong("duration", 0L),
            positionMs = node.optLong("position", 0L).coerceAtLeast(0L),
            speed = node.optDouble("speed", 1.0).toFloat().takeIf { it > 0f } ?: 1f,
            isPlaying = node.optInt("state", 0) == 3,
            anchorAt = now,
        )
        artworkUrl = node.optString("artUrl").takeIf { it.isNotBlank() }
        // A new track without an id must clear the previous id, otherwise its cacheKey
        // keeps pointing at the previous song's lyrics.
        if (trackChanged) {
            trackId = node.optString("id").takeIf { it.isNotBlank() }
        } else {
            node.optString("id").takeIf { it.isNotBlank() }?.let { trackId = it }
        }

        clock = previous?.mergedWith(incoming, now) ?: incoming
        lastReceivedAt = now
        _connected.value = true
        PlayerHub.onLspState()
        return true
    }

    /** A fresh snapshot as a [Track], or null when the module went quiet. */
    fun snapshot(): Track? {
        val snapshot = clock ?: return null
        val now = SystemClock.elapsedRealtime()
        val age = now - snapshot.anchorAt
        // Paused state is not "stale": the module keeps a slow heartbeat, so the
        // track/lyrics stay visible while paused.
        val limit = if (snapshot.isPlaying) STALE_MS else PAUSED_STALE_MS
        if (age > limit) {
            _connected.value = false
            return null
        }
        _connected.value = if (snapshot.isPlaying) age <= CONNECTED_MS else age <= PAUSED_STALE_MS
        return Track(
            id = trackId,
            title = snapshot.title,
            artist = snapshot.artist,
            album = snapshot.album,
            artworkUrl = artworkUrl,
            // Prefer the URL (full resolution); fall back to a pushed bitmap.
            artwork = if (artworkUrl.isNullOrBlank()) artwork else null,
            durationMs = snapshot.durationMs,
            positionMs = snapshot.positionAt(now),
            isPlaying = snapshot.isPlaying,
            source = PlaybackSourceKind.Lsp,
            speed = snapshot.speed,
        )
    }

    fun clear() {
        clock = null
        artwork = null
        artworkUrl = null
        _connected.value = false
    }
}
