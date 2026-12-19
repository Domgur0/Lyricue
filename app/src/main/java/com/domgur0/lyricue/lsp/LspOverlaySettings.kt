package com.domgur0.lyricue.lsp

import android.content.Context
import android.content.Intent
import com.domgur0.lyricue.core.PlayerHub
import org.json.JSONObject

/**
 * Sends the user's overlay appearance (codec in [OverlayAppearance]) plus the two
 * transient flags the module needs.
 */
object LspOverlaySettings {

    /** Set by MainActivity so the module hides while the app UI is showing lyrics. */
    @Volatile
    var appForeground: Boolean = false

    private var lastPayload: String? = null

    fun push(context: Context, force: Boolean = false) {
        val settings = PlayerHub.settings
        val appearance = OverlayAppearance(
            accentHex = settings.overlayColor.value,
            fontSize = settings.overlayFontSize.value,
            lines = settings.overlayLines.value,
            secondary = settings.overlaySecondary.value.name,
            opacity = settings.overlayOpacity.value,
            noBackground = settings.noBackground.value,
            flyme = settings.flymeEnabled.value,
            superLyric = settings.superLyricEnabled.value,
            overlayEnabled = settings.overlayEnabled.value,
            lspEnabled = settings.lspEnabled.value,
            compatMode = settings.compatMode.value,
            cardButton = settings.lspCardButton.value,
        )
        val payload = appearance.toJsonObject().apply {
            put("appOverlay", PlayerHub.state.value.overlayRunning)
            put("appForeground", appForeground)
        }
        val text = payload.toString()
        if (!force && text == lastPayload) return
        lastPayload = text
        val base = Intent(LspProtocol.ACTION_OVERLAY_SETTINGS)
            .putExtra(LspProtocol.EXTRA_JSON, text)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        // Appearance goes to every scoped music app; SystemUI also gets a copy.
        runCatching { context.sendBroadcast(base) }
        runCatching {
            context.sendBroadcast(Intent(base).setPackage(LspProtocol.SYSTEMUI_PACKAGE))
        }
    }
}
