package com.domgur0.lyricue.data.spotify

import java.nio.ByteBuffer
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * TOTP used by the Spotify web player token endpoint.
 *
 * Spotify ships a rotating HMAC key in the web player bundle; the public list keeps
 * the newest version and obfuscates each byte with a simple XOR. This object keeps
 * both steps pure so they can be unit-tested without Android or network access.
 */
object SpotifyTotp {

    private const val PERIOD_SECONDS = 30L
    private const val DIGITS = 6

    /** Turns the obfuscated integer list into the raw HMAC key. */
    fun decodeSecret(numbers: IntArray): ByteArray {
        val bytes = ByteArray(numbers.size)
        numbers.forEachIndexed { index, value ->
            bytes[index] = (value xor ((index % 33) + 9)).toByte()
        }
        return bytes
    }

    /** RFC 6238 TOTP (HMAC-SHA1, 30 s, 6 digits) over a raw-byte key. */
    fun generate(serverTimeSeconds: Long, secret: ByteArray): String {
        val counter = serverTimeSeconds / PERIOD_SECONDS
        val counterBytes = ByteBuffer.allocate(8).putLong(counter).array()

        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret, "HmacSHA1"))
        val hash = mac.doFinal(counterBytes)

        val offset = hash.last().toInt() and 0x0F
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        val code = binary % 1_000_000
        return String.format(Locale.US, "%0${DIGITS}d", code)
    }
}
