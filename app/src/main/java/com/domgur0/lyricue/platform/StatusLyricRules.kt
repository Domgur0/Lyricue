package com.domgur0.lyricue.platform

/**
 * Pure rules for the status-bar lyric ticker. Kept out of Android classes so they
 * can be unit-tested on the JVM.
 */
internal object StatusLyricRules {

    private const val SEP = "\u0000"

    /** Dedupe key: the same song + same line is never re-posted (that would reset
     *  the ticker scroll on long lyrics), but a new song refreshes the title. */
    fun key(title: String, lyric: String): String = title + SEP + lyric

    /** Text to show: the current line when there is one, otherwise the song title
     *  (so a track change never leaves the old lyric or a blank line). */
    fun display(title: String, lineText: String?): String? {
        val line = lineText?.takeIf { it.isNotBlank() }
        if (line != null) return line
        return title.takeIf { it.isNotBlank() }
    }
}
