package com.domgur0.lyricue.lsp

import android.content.Context
import com.domgur0.lyricue.data.model.LyricLine
import com.domgur0.lyricue.platform.FlymeTicker
import com.domgur0.lyricue.platform.StatusLyricRules
import com.domgur0.lyricue.platform.SuperLyricPublisher

/**
 * System lyric targets driven from inside the music app (Spotify).
 *
 * Only used in LSP + no-background mode: the app must not run, so the injected
 * module sends the Meizu ticker notification as Spotify (the Meizu provider must be
 * scoped to Spotify in that mode) and pushes SuperLyric through its Binder.
 */
internal object ModuleLyricPublisher {

    private var flyme: FlymeTicker? = null
    private var superLyric: SuperLyricPublisher? = null
    private var lastIndex = -1
    private var lastTrackKey = ""

    fun publish(
        context: Context,
        title: String,
        artist: String,
        lines: List<LyricLine>,
        positionMs: Long,
        isPlaying: Boolean,
    ) {
        if (!OverlayPrefs.lspEnabled || !OverlayPrefs.noBackground) return
        if (!OverlayPrefs.flymeEnabled && !OverlayPrefs.superLyricEnabled) {
            flyme?.clear()
            superLyric?.disconnect()
            flyme = null
            superLyric = null
            lastIndex = -1
            lastTrackKey = ""
            return
        }
        val trackKey = title + "\u0000" + artist
        val trackChanged = trackKey != lastTrackKey
        if (trackChanged) {
            // New song: the previous song's line index no longer applies. Clear the
            // old SuperLyric line; the Meizu ticker is refreshed below (title first,
            // then the first lyric as soon as it arrives).
            if (lastTrackKey.isNotEmpty()) {
                val owner = OverlayPrefs.notificationSourcePackage
                if (owner.isBlank() || owner == context.packageName) {
                    superLyric?.sendStop(title, artist)
                }
            }
            lastIndex = -1
            lastTrackKey = trackKey
        }
        if (!isPlaying) {
            // Only the music app that owns playback may stop the global lyric targets;
            // otherwise a paused background app would stop the one that is playing.
            val owner = OverlayPrefs.notificationSourcePackage
            if (owner.isBlank() || owner == context.packageName) {
                flyme?.publish(null, null)
                superLyric?.sendStop(title, artist)
            }
            lastIndex = -1
            return
        }
        val index = indexAt(lines, positionMs)
        val line = lines.getOrNull(index)

        if (OverlayPrefs.flymeEnabled) {
            val ticker = flyme ?: FlymeTicker(context).also {
                it.ensureChannel()
                flyme = it
            }
            // Song title while the lyrics are still loading (or before the first
            // line): no blank status bar, and the old song's line is replaced at once.
            val text = StatusLyricRules.display(title, line?.text)
            if (text != null) ticker.publish(text, title)
        }

        if (OverlayPrefs.superLyricEnabled && line != null && index != lastIndex) {
            val publisher = superLyric ?: SuperLyricPublisher().also { superLyric = it }
            if (publisher.connect()) {
                val start = line.timeMs
                val end = lines.getOrNull(index + 1)?.timeMs ?: (start + 5_000)
                publisher.send(index, line.text, start, end, title, artist)
            }
        }
        lastIndex = index
    }

    private fun indexAt(lines: List<LyricLine>, position: Long): Int {
        var low = 0
        var high = lines.size - 1
        var answer = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= position) {
                answer = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return answer
    }
}
