package com.domgur0.lyricue.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.domgur0.lyricue.MainActivity
import com.domgur0.lyricue.core.PlayerHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * One background service for both "external display" integrations.
 *
 * Flyme only needs a notification on every line change; SuperLyric needs a Binder
 * call. Keeping them together means the app runs at most one extra foreground
 * service, no matter which (or both) the user enables.
 */
class LyricsPublisherService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var flyme: FlymeTicker
    private val superLyric = SuperLyricPublisher()

    /**
     * Passive MediaSession: the Meizu provider module derives the Lyricon player
     * state from MediaSession.setPlaybackState, so a session must exist even though
     * this app does not own the system media card (kept inactive on purpose).
     */
    private var mediaSession: android.media.session.MediaSession? = null
    private var lastLineIndex = -2

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        PlayerHub.initialize(applicationContext)
        createChannel()
        startForegroundCompat(buildNotification())

        flyme = FlymeTicker(this).also { it.ensureChannel() }
        if (PlayerHub.settings.superLyricEnabled.value) {
            superLyric.connect()
        }

        PlayerHub.addConsumer(CONSUMER_KEY)
        setUpMediaSession()
        observeLyrics()
        // The Meizu module may attach late (e.g. after another player primed it).
        // Re-post the current line every 2 s so it is picked up without waiting
        // for the next lyric line or another app.
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(2_000)
                if (!PlayerHub.settings.flymeEnabled.value) continue
                val state = PlayerHub.state.value
                val track = state.track ?: continue
                if (!track.isPlaying) continue
                flyme.publish(state.activeLineText, track.title, force = true)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        PlayerHub.removeConsumer(CONSUMER_KEY)
        flyme.clear()
        superLyric.disconnect()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    private fun setUpMediaSession() {
        val session = android.media.session.MediaSession(this, "LyricuePublisher")
        session.isActive = true
        mediaSession = session
    }

    private fun publishMediaState(track: com.domgur0.lyricue.data.model.Track?, positionMs: Long) {
        val session = mediaSession ?: return
        session.setMetadata(
            android.media.MediaMetadata.Builder()
                .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, track?.title ?: "")
                .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, track?.artist ?: "")
                .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, track?.durationMs ?: 0L)
                .build(),
        )
        val state = android.media.session.PlaybackState.Builder()
            .setState(
                if (track?.isPlaying == true) android.media.session.PlaybackState.STATE_PLAYING else android.media.session.PlaybackState.STATE_PAUSED,
                positionMs,
                track?.speed?.takeIf { it > 0f } ?: 1f,
            )
            .build()
        session.setPlaybackState(state)
    }

    private fun observeLyrics() {
        val settings = PlayerHub.settings
        scope.launch {
            PlayerHub.state.collect { state ->
                val track = state.track
                publishMediaState(track, state.positionMs)
                if (track == null || !track.isPlaying) {
                    if (lastLineIndex != -2) {
                        lastLineIndex = -2
                        flyme.publish(null, null)
                        if (settings.superLyricEnabled.value) {
                            superLyric.sendStop(track?.title ?: "", track?.artist ?: "")
                        }
                    }
                    return@collect
                }

                if (settings.flymeEnabled.value) {
                    flyme.publish(state.activeLineText, track.title)
                }

                if (settings.superLyricEnabled.value) {
                    if (!superLyric.connect()) return@collect
                    val index = state.activeLineIndex
                    if (index >= 0) {
                        val line = state.lyrics.lines.getOrNull(index) ?: return@collect
                        val end = state.lyrics.lines.getOrNull(index + 1)?.timeMs ?: track.durationMs
                        superLyric.send(
                            lineIndex = index,
                            text = line.text,
                            startMs = line.timeMs,
                            endMs = end,
                            title = track.title,
                            artist = track.artist,
                        )
                        lastLineIndex = index
                    }
                }
            }
        }
    }

    // ── Foreground plumbing ──────────────────────────────────────────────────

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "歌词推送", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "向状态栏 / SuperLyric 推送歌词时显示" },
        )
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("歌词推送中")
            .setContentText("Flyme 状态栏 / SuperLyric")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "lyricify_overlay"
        private const val NOTIFICATION_ID = 1005
        private const val CONSUMER_KEY = "publisher"
        const val ACTION_STOP = "com.domgur0.lyricue.ACTION_STOP_PUBLISHER"
    }
}
