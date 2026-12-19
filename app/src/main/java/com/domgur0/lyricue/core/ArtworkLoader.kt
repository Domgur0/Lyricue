package com.domgur0.lyricue.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Tiny artwork loader: one HTTP request, one decoded bitmap, a small LRU cache.
 *
 * Deliberately not an image-loading framework — the app only ever shows a single
 * cover at a time, and skipping a framework keeps the APK small and the start-up
 * time short.
 */
object ArtworkLoader {

    private val cache = object : LruCache<String, Bitmap>(6) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    suspend fun load(url: String?, targetPx: Int = 512): Bitmap? {
        if (url.isNullOrBlank()) return null
        cache.get(url)?.let { return it }

        return withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url(url).header("User-Agent", "Lyricue/2.0").build()
                Http.client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val bytes = response.body.bytes()
                    val options = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    options.inSampleSize = sampleSize(options.outWidth, options.outHeight, targetPx)
                    options.inJustDecodeBounds = false
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    if (bitmap != null) cache.put(url, bitmap)
                    bitmap
                }
            } catch (e: IOException) {
                null
            } catch (e: OutOfMemoryError) {
                null
            } catch (e: RuntimeException) {
                // Malformed URLs and other unexpected runtime failures must not crash
                // the caller's coroutine.
                null
            }
        }
    }

    /**
     * Extracts a stable, pleasant accent colour: pixels are quantised, the most
     * frequent saturated bucket wins, and its average is returned as ARGB.
     */
    fun accentColor(bitmap: Bitmap): Int? {
        val small = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        val buckets = HashMap<Int, IntArray>(32)
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)

        pixels.forEach { pixel ->
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            val saturation = if (max == 0) 0.0 else (max - min).toDouble() / max
            if (saturation < 0.18 || max < 40) return@forEach

            val key = (r / 48 shl 8) or (g / 48 shl 4) or (b / 48)
            val bucket = buckets.getOrPut(key) { IntArray(4) }
            bucket[0] += r
            bucket[1] += g
            bucket[2] += b
            bucket[3] += 1
        }

        val best = buckets.values.maxByOrNull { it[3] } ?: return null
        val count = best[3]
        if (count < 4) return null
        val r = best[0] / count
        val g = best[1] / count
        val b = best[2] / count
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        if (width <= 0 || height <= 0) return sample
        while (abs(width / sample) > target * 2 || abs(height / sample) > target * 2) {
            sample *= 2
        }
        return sample
    }
}
