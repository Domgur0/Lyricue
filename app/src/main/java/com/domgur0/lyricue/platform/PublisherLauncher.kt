package com.domgur0.lyricue.platform

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.domgur0.lyricue.core.PlayerHub

/** Decides who publishes Flyme / SuperLyric: the app, or the module inside Spotify. */
object PublisherLauncher {

    /**
     * The app sender is used everywhere except LSP + no-background, where the app
     * must stay stopped and the module sends from the music app instead.
     */
    fun appSenderNeeded(): Boolean {
        val settings = PlayerHub.settings
        val wanted = settings.flymeEnabled.value || settings.superLyricEnabled.value
        if (!wanted) return false
        return !(settings.lspEnabled.value && settings.noBackground.value)
    }

    fun sync(context: Context) {
        val intent = Intent(context, LyricsPublisherService::class.java)
        if (appSenderNeeded()) {
            runCatching { ContextCompat.startForegroundService(context, intent) }
        } else {
            runCatching { context.stopService(intent) }
        }
    }
}
