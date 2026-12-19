package com.domgur0.lyricue

import android.app.Application
import com.domgur0.lyricue.core.AppContextHolder
import com.domgur0.lyricue.core.PlayerHub

class LyricueApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        AppContextHolder.init(this)
        PlayerHub.initialize(this)
    }
}
