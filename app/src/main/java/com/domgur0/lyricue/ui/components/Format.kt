package com.domgur0.lyricue.ui.components

import java.util.Locale

/** `m:ss` for track progress; `--:--` when the duration is unknown. */
fun formatTime(milliseconds: Long): String {
    if (milliseconds <= 0L) return "--:--"
    val totalSeconds = milliseconds / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
}
