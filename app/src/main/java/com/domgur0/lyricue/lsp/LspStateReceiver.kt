package com.domgur0.lyricue.lsp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.domgur0.lyricue.core.PlayerHub

/** Receives state/lyrics broadcasts and forwards them to [LspStateClient]. */
class LspStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        PlayerHub.initialize(context.applicationContext)
        if (!LspToken.matches(intent.getStringExtra(LspProtocol.EXTRA_TOKEN))) return
        if (intent.action == LspProtocol.ACTION_OVERLAY_DIAG) {
            intent.getStringExtra(LspProtocol.EXTRA_DIAG)?.let(OverlayDiag::fromJson)
                ?.let(OverlayDiagnostics::record)
            return
        }
        if (!PlayerHub.settings.lspEnabled.value) return

        when (intent.action) {
            LspProtocol.ACTION_STATE -> {
                val json = intent.getStringExtra(LspProtocol.EXTRA_JSON) ?: return
                val artwork = intent.getByteArrayExtra(LspProtocol.EXTRA_ART)
                if (LspStateClient.onState(json, artwork)) Log.d(TAG, "LSP snapshot accepted")
            }

            LspProtocol.ACTION_LYRICS -> {
                val json = intent.getStringExtra(LspProtocol.EXTRA_JSON) ?: return
                LspStateClient.onLyrics(json)
            }

            LspProtocol.ACTION_OVERLAY_DIAG -> Unit
        }
    }

    private companion object {
        const val TAG = "Lyricue/LSP"
    }
}
