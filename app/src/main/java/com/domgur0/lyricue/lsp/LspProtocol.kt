package com.domgur0.lyricue.lsp

/**
 * Wire format shared by the LSPosed module (running inside Spotify) and the app.
 *
 * Keep this object free of Android imports: it is loaded both in the Lyricue
 * process and inside the target app by Xposed.
 */
object LspProtocol {

    const val ACTION_STATE = "com.domgur0.lyricue.LSP_STATE"
    const val ACTION_CONTROL = "com.domgur0.lyricue.LSP_CONTROL"

    /** The app subscribes while it is visible, so the module never wakes it up. */
    const val ACTION_SUBSCRIBE = "com.domgur0.lyricue.LSP_SUBSCRIBE"
    const val ACTION_UNSUBSCRIBE = "com.domgur0.lyricue.LSP_UNSUBSCRIBE"

    /** Overlay appearance (colour, size, lines, secondary text) pushed to the module. */
    const val ACTION_OVERLAY_SETTINGS = "com.domgur0.lyricue.LSP_OVERLAY_SETTINGS"

    /** A change made in the module's own settings panel, mirrored back to the app. */
    const val ACTION_OVERLAY_CHANGE = "com.domgur0.lyricue.LSP_OVERLAY_CHANGE"
    const val EXTRA_KEY = "key"
    const val EXTRA_VALUE = "value"

    // Module → SystemUI overlay (system-wide lyrics without starting Lyricue).
    const val SYSTEMUI_PACKAGE = "com.android.systemui"
    const val ACTION_SYSTEM_STATE = "com.domgur0.lyricue.LSP_SYSTEM_STATE"
    const val ACTION_SYSTEM_LYRICS = "com.domgur0.lyricue.LSP_SYSTEM_LYRICS"
    const val ACTION_SYSTEM_LOCK = "com.domgur0.lyricue.LSP_SYSTEM_LOCK"
    const val ACTION_SYSTEM_HIDE = "com.domgur0.lyricue.LSP_SYSTEM_HIDE"
    const val ACTION_LYRICS = "com.domgur0.lyricue.LSP_LYRICS"
    const val ACTION_SYSTEM_ACTIVE = "com.domgur0.lyricue.LSP_SYSTEM_ACTIVE"
    const val EXTRA_ACTIVE = "active"
    const val EXTRA_LOCKED = "locked"
    const val EXTRA_HIDDEN = "hidden"
    const val EXTRA_SHOWN = "shown"
    const val EXTRA_SOURCE_PACKAGE = "sourcePackage"
    const val EXTRA_COMMAND = "command"
    const val EXTRA_POSITION = "position"

    const val CMD_TOGGLE = "toggle"
    const val CMD_NEXT = "next"
    const val CMD_PREVIOUS = "previous"
    const val CMD_SEEK = "seek"

    // Media-session custom actions injected into the player's PlaybackState.
    const val ACTION_LOCK_LYRICS = "com.domgur0.lyricue.LSP_LOCK"
    const val ACTION_UNLOCK_LYRICS = "com.domgur0.lyricue.LSP_UNLOCK"
    const val ACTION_HIDE_LYRICS = "com.domgur0.lyricue.LSP_HIDE"
    const val ACTION_TOGGLE_LYRICS = "com.domgur0.lyricue.LSP_TOGGLE"
    const val ACTION_SYSTEM_TOGGLE = "com.domgur0.lyricue.LSP_SYSTEM_TOGGLE"
    const val ACTION_SYSTEM_SHOW = "com.domgur0.lyricue.LSP_SYSTEM_SHOW"
    /** SystemUI → modules: current lock/hidden state of the overlay. */
    const val ACTION_OVERLAY_STATE = "com.domgur0.lyricue.LSP_OVERLAY_STATE"
    /** Music app → SystemUI: please resend the current overlay state. */
    const val ACTION_QUERY_OVERLAY_STATE = "com.domgur0.lyricue.LSP_QUERY_OVERLAY_STATE"
    /** Module → Lyricue app: diagnostic snapshot of the overlay notification pipeline. */
    const val ACTION_OVERLAY_DIAG = "com.domgur0.lyricue.LSP_OVERLAY_DIAG"
    /** App → modules: please send the buffered diagnostics (on demand). */
    const val ACTION_QUERY_OVERLAY_DIAG = "com.domgur0.lyricue.LSP_QUERY_OVERLAY_DIAG"
    const val EXTRA_DIAG = "diag"
    const val EXTRA_JSON = "json"
    const val EXTRA_ART = "art"
    const val EXTRA_TOKEN = "token"

    /** Legacy public constant kept only for compatibility; receivers now validate
     *  against the per-install random token in [LspToken] instead. */
    @Deprecated("Use LspToken.value")
    const val TOKEN = "lyricify-lsp-v1"

    const val LAUNCH_ACTIVITY = "com.domgur0.lyricue.lsp.LspLaunchActivity"
    const val RECEIVER_CLASS = "com.domgur0.lyricue.lsp.LspStateReceiver"
    const val SPOTIFY_PACKAGE = "com.spotify.music"
}
