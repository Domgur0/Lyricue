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

    /** Token the Lyricue app itself broadcasts with. In SystemUI it may differ from
     *  [value] (which music-app modules also use); messages sent *to* the app must
     *  use this one or the app drops them. */
    @Volatile
    private var appToken: String = ""

    /** Adopts the app's token without touching the module token. */
    fun adoptApp(context: Context, candidate: String?): Boolean {
        if (candidate.isNullOrBlank()) return false
        if (runCatching { UUID.fromString(candidate) }.isFailure) return false
        if (appToken != candidate) {
            appToken = candidate
            runCatching {
                context.getSharedPreferences(prefsName(), Context.MODE_PRIVATE)
                    .edit().putString(KEY_APP, candidate).apply()
            }
        }
        return true
    }

    /** Token to stamp on broadcasts addressed to the app. */
    fun appValue(): String = appToken.ifEmpty { value }

    fun matches(candidate: String?): Boolean {
        val current = value
        return current.isNotEmpty() && candidate == current
    }

    /** Adopt the token on first use (module processes start with an empty value). */
    fun adopt(context: Context, candidate: String?): Boolean {
        if (candidate.isNullOrBlank()) return false
        // Tokens are UUIDs. The app re-broadcasts its current token periodically,
        // so a reinstall / package switch updates the module instead of leaving a
        // stale token that blocks every subscription and state broadcast.
        if (runCatching { UUID.fromString(candidate) }.isFailure) return false
        if (value != candidate) {
            value = candidate
            runCatching {
                context.getSharedPreferences(prefsName(), Context.MODE_PRIVATE)
                    .edit().putString(KEY, candidate).apply()
            }
        }
        return true
    }

    fun load(context: Context) {
        if (value.isNotEmpty()) return
        val prefs = context.getSharedPreferences(prefsName(), Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY, "").orEmpty()
        if (stored.isNotEmpty()) value = stored
        val storedApp = prefs.getString(KEY_APP, "").orEmpty()
        if (storedApp.isNotEmpty()) appToken = storedApp
    }

    /** Separate debug/release modules (different applicationId) never share a token. */
    private fun prefsName(): String =
        "lyricify_lsp_token_" + com.domgur0.lyricue.BuildConfig.APPLICATION_ID.replace('.', '_')

    /** App-side: set from its persisted settings. */
    fun setAppToken(token: String) {
        if (token.isNotEmpty()) {
            value = token
            appToken = token
        }
    }

    fun newToken(): String = UUID.randomUUID().toString()

    private const val KEY = "token"
    private const val KEY_APP = "app_token"
}
