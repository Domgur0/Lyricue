package com.domgur0.lyricue.lsp

/** Maps playback time inside a lyric line to the 0..1 scroll progress. */
internal object ScrollTiming {

    /**
     * How much faster than the line's own duration the text scrolls. 1.25 means the
     * last glyph is fully visible at 80% of the line, leaving time to read it before
     * the next line starts (instead of arriving exactly when the line disappears).
     */
    const val LEAD = 1.25f

    fun progress(positionMs: Long, startMs: Long, endMs: Long): Float {
        if (endMs <= startMs) return 0f
        val ratio = (positionMs - startMs).toFloat() / (endMs - startMs)
        return (ratio * LEAD).coerceIn(0f, 1f)
    }
}
