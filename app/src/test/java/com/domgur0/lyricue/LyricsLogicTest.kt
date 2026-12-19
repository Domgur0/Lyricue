package com.domgur0.lyricue

import com.domgur0.lyricue.data.lyrics.LrcParser
import com.domgur0.lyricue.data.lyrics.TextMatch
import com.domgur0.lyricue.data.spotify.SpotifyTotp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin logic that does not need Android: lyric parsing, matching and the
 * Spotify TOTP derivation used by the official-lyrics provider.
 */
class LyricsLogicTest {

    // ── Spotify TOTP ─────────────────────────────────────────────────────────

    @Test
    fun totpMatchesReferenceVector() {
        // 26-byte key 0x01..0x1A, server time 1763000000; expected value computed
        // independently with Node's crypto (HMAC-SHA1 + dynamic truncation).
        val secret = ByteArray(26) { (it + 1).toByte() }
        assertEquals("219765", SpotifyTotp.generate(1_763_000_000L, secret))
    }

    @Test
    fun decodeSecretUndoesXorObfuscation() {
        assertArrayEquals(
            byteArrayOf(3, 30, 21),
            SpotifyTotp.decodeSecret(intArrayOf(10, 20, 30)),
        )
    }

    @Test
    fun totpIsSixDigits() {
        val code = SpotifyTotp.generate(System.currentTimeMillis() / 1000, ByteArray(16))
        assertEquals(6, code.length)
        assertTrue(code.all(Char::isDigit))
    }

    // ── LRC parsing ──────────────────────────────────────────────────────────

    @Test
    fun parsesTimestampInMilliseconds() {
        val lines = LrcParser.parse("[00:12.34]hello")
        assertEquals(1, lines.size)
        assertEquals(12_340L, lines[0].timeMs)
        assertEquals("hello", lines[0].text)
    }

    @Test
    fun expandsMultipleTimestampsPerLine() {
        val lines = LrcParser.parse("[00:01.00][00:02.50]same line")
        assertEquals(2, lines.size)
        assertEquals(listOf(1_000L, 2_500L), lines.map { it.timeMs })
        assertTrue(lines.all { it.text == "same line" })
    }

    @Test
    fun appliesOffsetTag() {
        val lines = LrcParser.parse("[offset:500]\n[00:01.00]late")
        assertEquals(1_500L, lines[0].timeMs)
    }

    @Test
    fun acceptsColonFractionSeparator() {
        val lines = LrcParser.parse("[00:01:50]colon")
        assertEquals(1_500L, lines[0].timeMs)
    }

    @Test
    fun mergesTranslationByTimestamp() {
        val main = "[00:10.00]original"
        val translation = "[00:10.00]译文"
        val lines = LrcParser.parse(main, translation)
        assertEquals("original", lines[0].text)
        assertEquals("译文", lines[0].translation)
    }

    @Test
    fun ignoresMetadataAndBlankLines() {
        val lines = LrcParser.parse("[ti:Song]\n[ar:Artist]\n\n[00:05.00]line")
        assertEquals(1, lines.size)
        assertEquals("line", lines[0].text)
    }

    // ── Matching ─────────────────────────────────────────────────────────────

    @Test
    fun exactSongScoresHigherThanMismatch() {
        val exact = TextMatch.score("晴天", "周杰伦", "晴天", "周杰伦", 269_000, 269_000)
        val wrong = TextMatch.score("晴天", "周杰伦", "夜曲", "周杰伦", 269_000, 266_000)
        assertTrue("exact=$exact wrong=$wrong", exact > wrong)
        assertTrue(exact > 0.9)
    }

    @Test
    fun normalizationIgnoresBracketsAndFeat() {
        val a = TextMatch.normalize("Song (Remastered 2011) [feat. Someone]")
        val b = TextMatch.normalize("song")
        assertTrue(a.startsWith("song"))
        assertTrue(b == "song")
    }
}
