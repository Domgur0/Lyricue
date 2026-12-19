package com.domgur0.lyricue.lsp

import android.content.Context
import com.domgur0.lyricue.core.PlayerHub
import com.domgur0.lyricue.data.model.LyricLine
import org.json.JSONArray
import org.json.JSONObject

/**
 * The app-side seam for LSP state: subscribe/unsubscribe, parse the broadcasts
 * and hand the results to [LspPlaybackSource] / [PlayerHub].
 */
internal object LspStateClient {

    private val registered = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun start(context: Context, owner: String = "default") {
        LspSubscription.subscribe(context, owner)
        synchronized(registered) { registered.add(owner) }
        LspSubscription.renew(context)
    }

    fun stop(context: Context, owner: String = "default") {
        LspSubscription.unsubscribe(context, owner)
        synchronized(registered) { registered.remove(owner) }
    }

    /** Renews the module lease for all active owners (called periodically while visible). */
    fun renew(context: Context) = LspSubscription.renew(context)

    fun onState(json: String, artwork: ByteArray?): Boolean =
        LspPlaybackSource.update(json, artwork)

    fun onLyrics(json: String) {
        val node = runCatching { JSONObject(json) }.getOrNull() ?: return
        val title = node.optString("title")
        val artist = node.optString("artist")
        val array = node.optJSONArray("lines") ?: JSONArray()
        val lines = ArrayList<LyricLine>(array.length())
        for (index in 0 until array.length()) {
            val row = array.optJSONArray(index) ?: continue
            lines += LyricLine(
                timeMs = row.optLong(0),
                text = row.optString(1),
                translation = row.optString(2).takeIf { it.isNotBlank() },
                romanization = row.optString(3).takeIf { it.isNotBlank() },
            )
        }
        if (lines.isNotEmpty()) PlayerHub.onLspLyrics(title, lines, artist)
    }
}
