package com.domgur0.lyricue.data.lyrics

import com.domgur0.lyricue.data.model.LyricLine

/**
 * Minimal, dependency-free LRC parser.
 *
 * Supports multiple timestamps per line (`[00:12.34][00:15.00]text`), the
 * `[offset:500]` tag, both `.` and `:` fraction separators, and an optional
 * translation document whose timestamps are merged into the main lines.
 */
object LrcParser {

    private val TIMESTAMP = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET = Regex("""\[offset:\s*([+-]?\d+)]""", RegexOption.IGNORE_CASE)

    /** Parses a raw LRC document into time-ordered lines. */
    fun parse(
        raw: String,
        translationRaw: String? = null,
        romanizationRaw: String? = null,
    ): List<LyricLine> {
        if (raw.isBlank()) return emptyList()

        val offsetMs = OFFSET.find(raw)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val translations = if (translationRaw.isNullOrBlank()) {
            emptyMap()
        } else {
            parseTimedText(translationRaw, offsetMs = 0L).associate { it.timeMs to it.text }
        }
        val romanizations = if (romanizationRaw.isNullOrBlank()) {
            emptyMap()
        } else {
            parseTimedText(romanizationRaw, offsetMs = 0L).associate { it.timeMs to it.text }
        }

        val lines = parseTimedText(raw, offsetMs)
            .map { line ->
                line.copy(
                    translation = translations.nearestTo(line.timeMs)
                        ?.takeIf { it.isNotBlank() && it != line.text },
                    romanization = romanizations.nearestTo(line.timeMs)
                        ?.takeIf { it.isNotBlank() && it != line.text },
                )
            }
            .distinctBy { it.timeMs to it.text }
            .sortedBy { it.timeMs }

        return lines
    }

    /** Finds the closest timestamp within a small tolerance (±120 ms). */
    private fun Map<Long, String>.nearestTo(timeMs: Long): String? =
        entries
            .minByOrNull { (time, _) -> kotlin.math.abs(time - timeMs) }
            ?.takeIf { (time, _) -> kotlin.math.abs(time - timeMs) <= 120L }
            ?.value

    private fun parseTimedText(raw: String, offsetMs: Long): List<LyricLine> {
        val result = ArrayList<LyricLine>(96)
        raw.lineSequence().forEach { rawLine ->
            val matches = TIMESTAMP.findAll(rawLine).toList()
            if (matches.isEmpty()) return@forEach

            val text = rawLine.substring(matches.last().range.last + 1).trim()
            if (text.isEmpty()) return@forEach

            // Skip metadata-like tags that survived parsing.
            if (text.startsWith("[") && text.endsWith("]")) return@forEach

            matches.forEach { match ->
                val minutes = match.groupValues[1].toLongOrNull() ?: return@forEach
                val seconds = match.groupValues[2].toLongOrNull() ?: return@forEach
                val fraction = match.groupValues[3]
                val fractionMs = when (fraction.length) {
                    0 -> 0L
                    1 -> fraction.toLong() * 100
                    2 -> fraction.toLong() * 10
                    else -> fraction.take(3).toLong()
                }
                val timeMs = minutes * 60_000 + seconds * 1_000 + fractionMs + offsetMs
                if (timeMs >= 0) {
                    result.add(LyricLine(timeMs = timeMs, text = text))
                }
            }
        }
        return result
    }
}
