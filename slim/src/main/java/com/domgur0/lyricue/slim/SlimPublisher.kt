package com.domgur0.lyricue.slim

import android.content.Context
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.domgur0.lyricue.data.model.LyricLine
import com.domgur0.lyricue.lsp.LyricIndex
import com.domgur0.lyricue.lsp.PlaybackSnapshot
import com.domgur0.lyricue.platform.FlymeTicker
import com.domgur0.lyricue.platform.StatusLyricRules
import com.domgur0.lyricue.platform.SuperLyricPublisher
import de.robv.android.xposed.XposedBridge

/**
 * Slim, UI-less publisher: captures playback from the hooked music app and pushes
 * the current lyric line to the Flyme status bar (ticker notification) and
 * SuperLyric (Binder). Nothing here draws a window or starts a Lyricue service.
 */
internal object SlimPublisher {

    private const val HEARTBEAT_MS = 500L

    @Volatile private var title = ""
    @Volatile private var artist = ""
    @Volatile private var album = ""
    @Volatile private var durationMs = 0L
    @Volatile private var playState = PlaybackState.STATE_NONE
    @Volatile private var positionMs = 0L
    @Volatile private var speed = 1f
    @Volatile private var positionUpdatedAt = 0L

    @Volatile private var lines: List<LyricLine> = emptyList()
    private var lastTrackKey = ""
    private var lastIndex = -1

    private var flyme: FlymeTicker? = null
    private var superLyric: SuperLyricPublisher? = null

    private val handler = Handler(Looper.getMainLooper())
    private var heartbeatRunning = false

    private val heartbeat = object : Runnable {
        override fun run() {
            if (playState != PlaybackState.STATE_PLAYING) {
                heartbeatRunning = false
                return
            }
            doPublish()
            handler.postDelayed(this, HEARTBEAT_MS)
        }
    }

    private fun ensureHeartbeat() {
        if (heartbeatRunning) return
        heartbeatRunning = true
        handler.postDelayed(heartbeat, HEARTBEAT_MS)
    }

    fun captureMetadata(metadata: MediaMetadata) {
        val newTitle = metadata.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        if (newTitle.isBlank()) return
        val newArtist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val newAlbum = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val newDuration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val changed = newTitle != title || newArtist != artist || newAlbum != album

        title = newTitle
        artist = newArtist
        album = newAlbum
        durationMs = newDuration

        if (changed) {
            lines = emptyList()
            lastIndex = -1
            SlimLyrics.fetch(newTitle, newArtist, newAlbum, newDuration) { fetched ->
                if (fetched.isNotEmpty() && title == newTitle && artist == newArtist) {
                    lines = fetched
                    handler.post { doPublish() }
                }
            }
        }
        handler.post { doPublish() }
    }

    fun captureState(state: PlaybackState) {
        playState = state.state
        positionMs = state.position
        speed = state.playbackSpeed
        positionUpdatedAt = SystemClock.elapsedRealtime()
        if (state.state == PlaybackState.STATE_PLAYING) {
            ensureHeartbeat()
            // The target app may declare SYSTEM_ALERT_WINDOW without having been
            // granted it; open the system page once so the user can enable it.
            runCatching { android.app.AndroidAppHelper.currentApplication() }
                .getOrNull()
                ?.let { context ->
                    handler.post { SlimPermissionPrompt.maybePrompt(context) }
                }
        } else {
            heartbeatRunning = false
            handler.removeCallbacks(heartbeat)
        }
        handler.post { doPublish() }
    }

    private fun effectivePosition(): Long = PlaybackSnapshot(
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        positionMs = positionMs,
        speed = speed,
        isPlaying = playState == PlaybackState.STATE_PLAYING,
        anchorAt = positionUpdatedAt,
    ).positionAt(SystemClock.elapsedRealtime())

    private fun doPublish() {
        val context = runCatching { android.app.AndroidAppHelper.currentApplication() }
            .getOrNull() ?: return

        val trackKey = title + "\u0000" + artist
        if (trackKey != lastTrackKey) {
            if (lastTrackKey.isNotEmpty()) {
                superLyric?.sendStop(title, artist)
            }
            lastIndex = -1
            lastTrackKey = trackKey
        }

        if (playState != PlaybackState.STATE_PLAYING) {
            flyme?.publish(null, null)
            superLyric?.sendStop(title, artist)
            lastIndex = -1
            return
        }

        if (lines.isEmpty()) {
            // Still loading (or the previous fetch failed): retry on a cooldown.
            SlimLyrics.fetch(title, artist, album, durationMs) { fetched ->
                if (fetched.isNotEmpty() && title == this.title && artist == this.artist) {
                    lines = fetched
                    handler.post { doPublish() }
                }
            }
        }

        val index = LyricIndex.indexAt(lines, effectivePosition())
        val line = lines.getOrNull(index)
        val text = StatusLyricRules.display(title, line?.text) ?: return

        val ticker = flyme ?: FlymeTicker(context).also {
            it.ensureChannel()
            flyme = it
        }
        // Dedupe is by (song, line) inside FlymeTicker, so heartbeats never reset the
        // scroll of a long line, while a new song or a new line is sent at once.
        ticker.publish(text, title)

        if (line != null && index != lastIndex) {
            val publisher = superLyric ?: SuperLyricPublisher().also { superLyric = it }
            if (publisher.connect()) {
                val start = line.timeMs
                val end = lines.getOrNull(index + 1)?.timeMs ?: (start + 5_000L)
                publisher.send(index, line.text, start, end, title, artist)
            }
        }
        lastIndex = index
    }

    fun log(message: String) {
        runCatching { XposedBridge.log("[LyricueSlim] $message") }
    }
}
