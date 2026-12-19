package com.domgur0.lyricue.core

import android.content.Context

/** Holds the application context so process-wide objects do not leak an Activity. */
object AppContextHolder {
    private var context: Context? = null

    fun init(appContext: Context) {
        context = appContext.applicationContext
    }

    fun require(): Context = requireNotNull(context) { "AppContextHolder was not initialized" }
}
