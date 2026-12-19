package com.domgur0.lyricue.lsp

import android.content.Context
import android.content.Intent

/**
 * Tells the LSPosed module whether to broadcast playback state.
 *
 * Multiple owners (MainActivity, FloatingLyricsService) can subscribe at once, so
 * subscriptions are reference-counted: only the first owner sends SUBSCRIBE and only
 * the last one to leave sends UNSUBSCRIBE. The module keeps a lease (see
 * LspPublisher) and the app re-sends SUBSCRIBE periodically to renew it.
 */
object LspSubscription {

    private val owners = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun subscribe(context: Context?, owner: String = "default") {
        val first = synchronized(owners) { owners.add(owner) && owners.size == 1 }
        if (first && context != null) send(context, LspProtocol.ACTION_SUBSCRIBE)
    }

    fun unsubscribe(context: Context?, owner: String = "default") {
        val last = synchronized(owners) { owners.remove(owner) && owners.isEmpty() }
        if (last && context != null) send(context, LspProtocol.ACTION_UNSUBSCRIBE)
    }

    /** Renews the module lease without changing the owner set. */
    fun renew(context: Context?) {
        val any = synchronized(owners) { owners.isNotEmpty() }
        if (any && context != null) send(context, LspProtocol.ACTION_SUBSCRIBE)
    }

    fun activeOwners(): Int = synchronized(owners) { owners.size }

    private fun send(context: Context, action: String) {
        // Implicit to every scoped music app (whichever is playing answers), plus
        // an explicit copy for SystemUI.
        val intent = Intent(action)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        runCatching { context.sendBroadcast(intent) }
        runCatching {
            context.sendBroadcast(Intent(intent).setPackage(LspProtocol.SYSTEMUI_PACKAGE))
        }
    }
}
