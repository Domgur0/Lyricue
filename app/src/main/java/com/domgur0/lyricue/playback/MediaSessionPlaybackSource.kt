package com.domgur0.lyricue.playback

import android.content.Context
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.SystemClock
import com.domgur0.lyricue.data.model.PlaybackSourceKind
import com.domgur0.lyricue.data.model.Track
import com.domgur0.lyricue.platform.MediaSessionListenerService

/**
 * Reads whatever another app is playing through the system media session.
 * Used by compatibility mode, where the source app is not Spotify.
 */
class MediaSessionPlaybackSource(
    private val whitelist: () -> Set<String>,
    private val context: () -> android.content.Context?,
) {

    /** The controller chosen by the last snapshot, used for transport commands. */
    @Volatile
    private var current: android.media.session.MediaController? = null

    fun currentController(): android.media.session.MediaController? = current

    fun snapshot(): Track? {
        val session = sessions()
            .filter { it.packageName != com.domgur0.lyricue.BuildConfig.APPLICATION_ID }
            .filter { it.packageName != "com.android.systemui" }
            .filter { allowed(it.packageName) }
            .firstOrNull { it.controller.metadata != null && it.controller.playbackState != null }
            ?: return null

        val controller = session.controller
        current = controller
        val metadata = controller.metadata ?: return null
        val state = controller.playbackState ?: return null

        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
            ?: return null
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)

        val isPlaying = state.state == PlaybackState.STATE_PLAYING
        val position = if (isPlaying) {
            state.position + (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime)
        } else {
            state.position
        }

        return Track(
            id = com.domgur0.lyricue.lsp.SpotifyId.from(
                metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
            ),
            title = title,
            artist = artist,
            album = album,
            artworkUrl = null,
            artwork = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART),
            durationMs = duration.coerceAtLeast(0L),
            positionMs = position.coerceAtLeast(0L).let { pos ->
                if (duration > 0L) pos.coerceAtMost(duration) else pos
            },
            isPlaying = isPlaying,
            source = PlaybackSourceKind.MediaSession,
        )
    }

    /** Prefer the listener cache; if it is empty (listener just rebound), query directly. */
    private fun sessions(): List<MediaSessionListenerService.SessionInfo> {
        val cached = MediaSessionListenerService.sessions
        if (cached.isNotEmpty()) return cached
        val ctx = context() ?: return emptyList()
        return runCatching {
            val manager = ctx.getSystemService(android.media.session.MediaSessionManager::class.java)
            val component = android.content.ComponentName(
                ctx,
                MediaSessionListenerService::class.java,
            )
            manager.getActiveSessions(component).map {
                MediaSessionListenerService.SessionInfo(it.packageName, it)
            }
        }.getOrDefault(emptyList())
    }

    private fun allowed(packageName: String): Boolean {
        val list = whitelist()
        return list.isEmpty() || packageName in list
    }
}
