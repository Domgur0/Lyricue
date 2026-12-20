package com.domgur0.lyricue.lsp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.domgur0.lyricue.core.OverlaySecondary
import com.domgur0.lyricue.core.PlayerHub

/**
 * The module overlay has its own settings panel, so changes made there are mirrored
 * back here: they update the app's real settings (single source of truth) and the app
 * then re-pushes the appearance to the module.
 */
class LspOverlayChangeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        PlayerHub.initialize(context.applicationContext)
        if (!LspToken.matches(intent.getStringExtra(LspProtocol.EXTRA_TOKEN))) return
        val settings = PlayerHub.settings
        when (intent.getStringExtra(LspProtocol.EXTRA_KEY)) {
            "color" -> intent.getStringExtra(LspProtocol.EXTRA_VALUE)
                ?.let(settings::setOverlayColor)

            "customColor" -> intent.getStringExtra(LspProtocol.EXTRA_VALUE)?.let { hex ->
                settings.setOverlayCustomColor(hex)
                settings.setOverlayColor(hex)
            }

            "fontSize" -> settings.setOverlayFontSize(
                intent.getIntExtra(LspProtocol.EXTRA_VALUE, settings.overlayFontSize.value),
            )

            "lines" -> settings.setOverlayLines(
                intent.getIntExtra(LspProtocol.EXTRA_VALUE, settings.overlayLines.value),
            )

            "secondary" -> intent.getStringExtra(LspProtocol.EXTRA_VALUE)?.let { mode ->
                OverlaySecondary.entries.firstOrNull { it.name == mode }
                    ?.let(settings::setOverlaySecondary)
            }

            "overlayEnabled" -> {
                val enabled = intent.getBooleanExtra(LspProtocol.EXTRA_VALUE, true)
                settings.setOverlayEnabled(enabled)
                settings.markOverlayConfigured()
                val useAppService = !(settings.lspEnabled.value && settings.noBackground.value)
                val appIntent = android.content.Intent(
                    context.applicationContext,
                    com.domgur0.lyricue.overlay.FloatingLyricsService::class.java,
                )
                if (enabled && useAppService) {
                    runCatching {
                        androidx.core.content.ContextCompat.startForegroundService(
                            context.applicationContext,
                            appIntent,
                        )
                    }
                } else if (!enabled || !useAppService) {
                    // In LSP+no-background SystemUI draws; never leave the app window on.
                    context.applicationContext.stopService(appIntent)
                }
            }
        }
        LspOverlaySettings.push(context.applicationContext, force = true)
    }
}
