package com.domgur0.lyricue.platform

import android.content.ComponentName
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Compatibility mode source of truth.
 *
 * Listens for notifications (which is how Android grants access to other apps'
 * media sessions) and keeps the currently active [MediaController]s around so the
 * polling loop can read metadata and playback position without Spotify.
 */
class MediaSessionListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        refreshSessions()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        // Permission was revoked: never serve sessions we can no longer refresh.
        sessions = emptyList()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshSessions()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshSessions()
    }

    private fun refreshSessions() {
        val manager = getSystemService(MediaSessionManager::class.java) ?: return
        val component = ComponentName(this, MediaSessionListenerService::class.java)
        val controllers = runCatching { manager.getActiveSessions(component) }
            .onFailure { Log.w(TAG, "getActiveSessions failed: ${it.message}") }
            .getOrNull()
            .orEmpty()

        sessions = controllers.mapNotNull { controller ->
            runCatching { controller.packageName }.getOrNull()
                ?.takeIf { it != packageName && it != "com.android.systemui" }
                ?.let { pkg -> runCatching { SessionInfo(pkg, controller) }.getOrNull() }
        }
    }

    data class SessionInfo(
        val packageName: String,
        val controller: MediaController,
    )

    companion object {
        private const val TAG = "Lyricue/MediaSession"

        @Volatile
        var sessions: List<SessionInfo> = emptyList()
            private set
    }
}
