package com.domgur0.lyricue.lsp

/** Minimal logger so module code can log through LSPosed without the app's Log wrapper. */
internal object XposedLog {
    fun log(message: String) {
        runCatching { de.robv.android.xposed.XposedBridge.log("[LyricueLSP] $message") }
    }
}
