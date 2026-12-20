package com.domgur0.lyricue.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/**
 * Publishes one lyric line to Meizu Flyme's status-bar ticker.
 *
 * Flyme reads two vendor notification flags: `FLAG_ALWAYS_SHOW_TICKER` keeps the
 * ticker alive until the next update, `FLAG_ONLY_UPDATE_TICKER` refreshes it without
 * redrawing the notification. Both are undocumented public API, so they are applied
 * by numeric value exactly like the upstream reference implementation.
 */
class FlymeTicker(private val context: Context) {

    private var lastKey: String? = null

    private val manager: NotificationManager? =
        context.getSystemService(NotificationManager::class.java)

    fun ensureChannel() {
        val manager = manager ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "状态栏歌词",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "Flyme 状态栏歌词滚动显示" },
        )
    }

    fun publish(lyric: String?, songTitle: String?, force: Boolean = false) {
        val manager = manager ?: return
        val title = songTitle?.takeIf { it.isNotBlank() } ?: lyric
        if (lyric.isNullOrBlank() || title.isNullOrBlank()) {
            lastKey = null
            runCatching { manager.cancel(NOTIFICATION_ID) }
            return
        }
        val key = StatusLyricRules.key(title, lyric)
        if (!force && key == lastKey) return
        lastKey = key
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(title)
            .setTicker(lyric)
            .setShowWhen(false)
            .setOngoing(true)
            .build()
            .apply {
                flags = flags or FLAG_ALWAYS_SHOW_TICKER or FLAG_ONLY_UPDATE_TICKER
            }
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    fun clear() {
        lastKey = null
        runCatching { manager?.cancel(NOTIFICATION_ID) }
    }

    private companion object {
        const val CHANNEL_ID = "lyricify_overlay"
        const val NOTIFICATION_ID = 1006
        const val FLAG_ALWAYS_SHOW_TICKER = 0x1000000
        const val FLAG_ONLY_UPDATE_TICKER = 0x2000000
    }
}
