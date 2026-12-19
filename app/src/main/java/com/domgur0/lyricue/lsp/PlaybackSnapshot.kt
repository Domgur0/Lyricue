package com.domgur0.lyricue.lsp

import com.domgur0.lyricue.data.model.LyricLine

/**
 * Anchor-based playback clock shared by the module, the app and the SystemUI overlay.
 *
 * The snapshot stores the position at [anchorAt] (elapsedRealtime) and derives the
 * current position from it. Keeping this in one place means all consumers agree on
 * how playback time advances, how a seek is recognised and how the duration clamps.
 */
data class PlaybackSnapshot(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val positionMs: Long,
    val speed: Float,
    val isPlaying: Boolean,
    val anchorAt: Long,
) {

    fun positionAt(now: Long): Long {
        if (!isPlaying) return clamp(positionMs)
        val rate = if (speed > 0f) speed else 1f
        val elapsed = (now - anchorAt).coerceAtLeast(0L)
        return clamp(positionMs + (elapsed * rate).toLong())
    }

    /**
     * Folds a fresh report from the player into this clock.
     *
     * - pause/play transitions and track changes reset the anchor;
     * - a jump larger than [seekToleranceMs] is treated as a seek and trusted;
     * - smaller deltas keep our own clock, so a lagging `position` cannot pull the
     *   lyrics backwards or freeze them.
     */
    fun mergedWith(
        incoming: PlaybackSnapshot,
        now: Long,
        seekToleranceMs: Long = SEEK_TOLERANCE_MS,
    ): PlaybackSnapshot {
        if (incoming.title != title) return incoming.copy(anchorAt = now)
        if (!isPlaying || !incoming.isPlaying) return incoming.copy(anchorAt = now)

        val expected = positionAt(now)
        val delta = incoming.positionMs - expected
        val seek = kotlin.math.abs(delta) > seekToleranceMs
        return if (seek) {
            incoming.copy(anchorAt = now)
        } else {
            incoming.copy(
                positionMs = expected,
                anchorAt = now,
                durationMs = if (incoming.durationMs > 0) incoming.durationMs else durationMs,
            )
        }
    }

    private fun clamp(value: Long): Long {
        val floor = value.coerceAtLeast(0L)
        return if (durationMs > 0) floor.coerceAtMost(durationMs) else floor
    }

    companion object {
        const val SEEK_TOLERANCE_MS = 800L
    }
}

/** Binary search over a sorted lyric timeline. */
object LyricIndex {

    fun indexAt(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.size - 1
        var answer = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                answer = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return answer
    }
}
