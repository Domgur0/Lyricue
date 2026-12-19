package com.domgur0.lyricue.data.lyrics

/** Small text-matching helpers used to pick the best search result. */
object TextMatch {

    private val BRACKETS = Regex("""[(\[（【].*?[)\]）】]""")
    private val FEAT = Regex("""\s*(?:feat\.?|ft\.?|featuring)\s.*""", RegexOption.IGNORE_CASE)
    private val NON_WORD = Regex("""[\p{P}\p{S}\s]+""")
    private val VERSION_SUFFIX = Regex(
        """\s*-\s*(?:remaster(?:ed)?|live|radio edit|acoustic|instrumental|explicit|mono|stereo|version).*$""",
        RegexOption.IGNORE_CASE,
    )

    /** Lower-cased, punctuation-free form used for comparisons. */
    fun normalize(raw: String): String = raw
        .lowercase()
        .replace(BRACKETS, " ")
        .replace(FEAT, " ")
        .replace(VERSION_SUFFIX, " ")
        .replace(NON_WORD, " ")
        .trim()

    /**
     * Levenshtein-ratio similarity in `0.0..1.0`, where 1.0 means identical
     * after normalization.
     */
    fun similarity(a: String, b: String): Double {
        val left = normalize(a)
        val right = normalize(b)
        if (left.isEmpty() || right.isEmpty()) return 0.0
        if (left == right) return 1.0

        val distance = levenshtein(left, right)
        return 1.0 - distance.toDouble() / maxOf(left.length, right.length)
    }

    /**
     * Score for "does this candidate song match the track we are playing".
     * Title dominates, artist and duration refine the result.
     */
    fun score(
        title: String,
        artist: String,
        candidateTitle: String,
        candidateArtist: String,
        durationMs: Long,
        candidateDurationMs: Long,
    ): Double {
        val titleScore = similarity(title, candidateTitle)
        val artistScore = similarity(artist, candidateArtist)
        val durationScore = when {
            durationMs <= 0L || candidateDurationMs <= 0L -> 0.6
            kotlin.math.abs(durationMs - candidateDurationMs) <= 2_000L -> 1.0
            kotlin.math.abs(durationMs - candidateDurationMs) <= 6_000L -> 0.7
            else -> 0.2
        }
        return titleScore * 0.55 + artistScore * 0.3 + durationScore * 0.15
    }

    private fun levenshtein(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, substitution)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}
