package com.domgur0.lyricue.lsp

/** Extracts a bare Spotify track id from a MediaMetadata `MEDIA_ID` value. */
internal object SpotifyId {

    fun from(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (value.startsWith("spotify:track:")) {
            return value.removePrefix("spotify:track:").takeIf { it.isNotBlank() }
        }
        // Some players put the bare 22-char id in MEDIA_ID.
        if (value.length in 22..40 && !value.contains(':') && !value.contains('/')) return value
        return null
    }
}
