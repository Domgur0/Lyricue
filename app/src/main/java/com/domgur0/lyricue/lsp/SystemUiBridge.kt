package com.domgur0.lyricue.lsp

import android.content.Context
import android.content.Intent
import com.domgur0.lyricue.data.model.LyricLine
import org.json.JSONArray
import org.json.JSONObject

/**
 * Module-to-module channel: the Spotify-side module forwards playback state and
 * lyrics to the SystemUI-side module, which draws the system-wide overlay.
 *
 * Using the SystemUI process is what makes a true "over every app" overlay possible
 * without starting Lyricue: Spotify cannot be granted SYSTEM_ALERT_WINDOW, but
 * SystemUI is a privileged process that can.
 */
internal object SystemUiBridge {

    private fun context(): Context? =
        runCatching { android.app.AndroidAppHelper.currentApplication() }.getOrNull()

    /** App channel: forward the MediaSession state so the main page has a track. */
    fun sendStateToApp(json: String) {
        val context = context() ?: return
        val intent = Intent(LspProtocol.ACTION_STATE)
            .setClassName(
                com.domgur0.lyricue.BuildConfig.APPLICATION_ID,
                LspProtocol.RECEIVER_CLASS,
            )
            .putExtra(LspProtocol.EXTRA_JSON, json)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.appValue())
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        runCatching { context.sendBroadcast(intent) }
    }

    fun sendState(json: String) {
        val context = context() ?: return
        val intent = Intent(LspProtocol.ACTION_SYSTEM_STATE)
            .setPackage(LspProtocol.SYSTEMUI_PACKAGE)
            .putExtra(LspProtocol.EXTRA_JSON, json)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
        runCatching { context.sendBroadcast(intent) }
    }

    fun sendLyrics(title: String, artist: String, lines: List<LyricLine>) {
        val context = context() ?: return
        val array = JSONArray()
        lines.forEach { line ->
            array.put(
                JSONArray().apply {
                    put(line.timeMs)
                    put(line.text)
                    put(line.translation ?: "")
                    put(line.romanization ?: "")
                },
            )
        }
        val payload = JSONObject().apply {
            put("title", title)
            put("artist", artist)
            put("lines", array)
        }
        val intent = Intent(LspProtocol.ACTION_SYSTEM_LYRICS)
            .setPackage(LspProtocol.SYSTEMUI_PACKAGE)
            .putExtra(LspProtocol.EXTRA_JSON, payload.toString())
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
        runCatching { context.sendBroadcast(intent) }
    }

    fun sendLyricsToApp(title: String, lines: List<LyricLine>) {
        val context = context() ?: return
        val array = JSONArray()
        lines.forEach { line ->
            array.put(
                JSONArray().apply {
                    put(line.timeMs)
                    put(line.text)
                    put(line.translation ?: "")
                    put(line.romanization ?: "")
                },
            )
        }
        val payload = JSONObject().apply {
            put("title", title)
            put("lines", array)
        }
        val intent = Intent(LspProtocol.ACTION_LYRICS)
            .setClassName(com.domgur0.lyricue.BuildConfig.APPLICATION_ID, LspProtocol.RECEIVER_CLASS)
            .putExtra(LspProtocol.EXTRA_JSON, payload.toString())
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.appValue())
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        runCatching { context.sendBroadcast(intent) }
    }

    fun sendLock(locked: Boolean) {
        val context = context() ?: return
        val intent = Intent(LspProtocol.ACTION_SYSTEM_LOCK)
            .setPackage(LspProtocol.SYSTEMUI_PACKAGE)
            .putExtra(LspProtocol.EXTRA_LOCKED, locked)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
        runCatching { context.sendBroadcast(intent) }
    }

    fun sendOverlayState(
        shown: Boolean,
        locked: Boolean,
        hidden: Boolean,
        sourcePackage: String = "",
        ctx: Context? = context(),
    ) {
        // Called from SystemUI's process; reaches every scoped music app.
        val context = ctx ?: return
        val intent = Intent(LspProtocol.ACTION_OVERLAY_STATE)
            .putExtra(LspProtocol.EXTRA_SHOWN, shown)
            .putExtra(LspProtocol.EXTRA_LOCKED, locked)
            .putExtra(LspProtocol.EXTRA_HIDDEN, hidden)
            .putExtra(LspProtocol.EXTRA_SOURCE_PACKAGE, sourcePackage)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
        runCatching { context.sendBroadcast(intent) }
    }

    /** SystemUI →music apps: current appearance/mode flags, so a late-started
     *  module process does not keep stale defaults after the app was closed. */
    fun sendAppearanceToModules(ctx: Context?) {
        val context = ctx ?: return
        val intent = Intent(LspProtocol.ACTION_OVERLAY_SETTINGS)
            .putExtra(LspProtocol.EXTRA_JSON, OverlayPrefs.currentJson())
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.appValue())
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        runCatching { context.sendBroadcast(intent) }
    }

    /** Sends a diagnostic snapshot to the Lyricue app's exported receiver. */
    fun sendDiagToApp(ctx: Context, json: String) {
        val intent = Intent(LspProtocol.ACTION_OVERLAY_DIAG)
            .setClassName(
                com.domgur0.lyricue.BuildConfig.APPLICATION_ID,
                LspProtocol.RECEIVER_CLASS,
            )
            .putExtra(LspProtocol.EXTRA_DIAG, json)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.appValue())
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        runCatching { ctx.sendBroadcast(intent) }
    }

    /** Module →Lyricue app: diagnostic snapshot (music app side). */
    fun sendNotifyDiag(ctx: Context, diag: OverlayDiag) {
        sendDiagToApp(ctx, diag.toJson().toString())
    }

    /** App → modules: ask for buffered diagnostics (used when the diagnostics sheet opens). */
    fun queryDiagFromModules(ctx: Context) {
        val intent = Intent(LspProtocol.ACTION_QUERY_OVERLAY_DIAG)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        runCatching { ctx.sendBroadcast(intent) }
        runCatching { ctx.sendBroadcast(Intent(intent).setPackage(LspProtocol.SYSTEMUI_PACKAGE)) }
    }

    fun sendToggleLock() {
        val context = context() ?: return
        val intent = Intent(LspProtocol.ACTION_SYSTEM_TOGGLE)
            .setPackage(LspProtocol.SYSTEMUI_PACKAGE)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
        runCatching { context.sendBroadcast(intent) }
    }

    /** "隐藏歌词" from Spotify's media card should dismiss the system overlay too. */
    fun sendHide() {
        val context = context() ?: return
        val intent = Intent(LspProtocol.ACTION_SYSTEM_HIDE)
            .setPackage(LspProtocol.SYSTEMUI_PACKAGE)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
        runCatching { context.sendBroadcast(intent) }
    }
}
