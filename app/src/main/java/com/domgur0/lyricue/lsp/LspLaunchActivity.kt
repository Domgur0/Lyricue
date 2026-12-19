package com.domgur0.lyricue.lsp

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.domgur0.lyricue.core.PlayerHub
import com.domgur0.lyricue.overlay.FloatingLyricsService

/**
 * Tiny invisible activity the LSPosed module launches when Spotify comes forward.
 *
 * Spotify's own process cannot start a foreground service owned by Lyricue, but it
 * can start our exported activity (it is the foreground app at that moment). The
 * activity starts the floating-lyrics service and finishes immediately, so the user
 * only ever opens Spotify.
 */
class LspLaunchActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayerHub.initialize(applicationContext)

        val tokenOk = LspToken.matches(intent?.getStringExtra(LspProtocol.EXTRA_TOKEN))
        val settings = PlayerHub.settings
        val enabled = settings.lspEnabled.value
        val noBackground = settings.noBackground.value
        val overlayEnabled = settings.overlayEnabled.value
        val canOverlay = Settings.canDrawOverlays(this)

        // Only the app-drawn mode (LSP with background, or compat) may start the service.
        if (tokenOk && enabled && !noBackground && overlayEnabled && canOverlay) {
            runCatching {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, FloatingLyricsService::class.java),
                )
            }
        }

        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
