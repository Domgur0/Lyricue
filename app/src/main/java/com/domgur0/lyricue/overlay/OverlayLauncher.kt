package com.domgur0.lyricue.overlay

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.domgur0.lyricue.core.PlayerHub

/**
 * Starts/stops the app-drawn floating window. Compatibility mode always uses this
 * path (it must work on every device, rooted or not); LSP mode lets SystemUI draw.
 */
object OverlayLauncher {

    fun start(context: Context): Boolean {
        val intent = Intent(context, FloatingLyricsService::class.java)
        return runCatching { ContextCompat.startForegroundService(context, intent) }.isSuccess
    }

    fun stop(context: Context) {
        runCatching { context.stopService(Intent(context, FloatingLyricsService::class.java)) }
    }

    /** Guarantees the app window in compat mode: enabled + started. */
    fun ensureCompatOverlay(context: Context): Boolean {
        val settings = PlayerHub.settings
        // LSP + no-background: SystemUI owns the overlay; the app must not start its own.
        if (settings.lspEnabled.value && settings.noBackground.value) return false
        // First run after install: show it once. After that the user's switch wins.
        if (!settings.overlayConfigured.value) {
            settings.setOverlayEnabled(true)
            settings.markOverlayConfigured()
        }
        if (!settings.overlayEnabled.value) return false
        return start(context)
    }
}
