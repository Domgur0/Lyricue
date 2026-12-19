package com.domgur0.lyricue.platform

import android.os.Build

/** Flyme's status-bar ticker flags only exist on Meizu/Flyme builds. */
object Flyme {

    fun isFlyme(): Boolean {
        val brand = Build.BRAND.orEmpty()
        val display = Build.DISPLAY.orEmpty()
        val manufacturer = Build.MANUFACTURER.orEmpty()
        return brand.contains("meizu", ignoreCase = true) ||
            manufacturer.contains("meizu", ignoreCase = true) ||
            display.contains("flyme", ignoreCase = true)
    }
}
