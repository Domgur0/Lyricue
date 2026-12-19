package com.domgur0.lyricue.lsp

import android.content.Context
import java.util.UUID

/**
 * Random per-install token shared by the app, the music-app module and SystemUI.
 *
 * The app generates it once and stores it in its own preferences. It is pushed to
 * the module processes through the overlay-settings broadcast (trust on first use)
 * and kept in the module's own preferences afterwards. Every runtime receiver
 * checks it, so an app that only knows the old public constant can no longer forge
 * commands.
 */
internal object LspToken {

    @Volatile
    var value: String = ""
        private set

    fun matches(candidate: String?): Boolean {
        val current = value
        return current.isNotEmpty() && candidate == current
    }

    /** Adopt the token on first use (module processes start with an empty value). */
    fun adopt(context: Context, candidate: String?): Boolean {
        if (candidate.isNullOrBlank()) return matches(candidate)
        if (value.isEmpty()) {
            value = candidate
            runCatching {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY, candidate).apply()
            }
        }
        return value == candidate
    }

    fun load(context: Context) {
        if (value.isNotEmpty()) return
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "").orEmpty()
        if (stored.isNotEmpty()) value = stored
    }

    /** App-side: set from its persisted settings. */
    fun setAppToken(token: String) {
        if (token.isNotEmpty()) value = token
    }

    fun newToken(): String = UUID.randomUUID().toString()

    private const val PREFS = "lyricify_lsp_token"
    private const val KEY = "token"
}
