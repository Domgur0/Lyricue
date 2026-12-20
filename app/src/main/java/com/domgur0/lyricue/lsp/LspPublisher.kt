package com.domgur0.lyricue.lsp

import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.SystemClock
import com.domgur0.lyricue.BuildConfig
import com.domgur0.lyricue.data.model.LyricLine
import de.robv.android.xposed.XposedBridge
import org.json.JSONObject

/**
 * Deep module behind the "publish playback state" seam, living inside Spotify.
 *
 * Callers only feed metadata / playback state; everything else (heartbeat, position
 * clock, serialization, app subscription, SystemUI delivery, lyrics forwarding) is
 * hidden here. Replaces the former `LspModule.Bridge` object.
 */
internal object LspPublisher {

    @Volatile
    private var title = ""
    @Volatile
    private var artist = ""
    @Volatile
    private var album = ""
    @Volatile
    private var durationMs = 0L
    @Volatile
    private var playState = PlaybackState.STATE_NONE
    @Volatile
    private var positionMs = 0L
    @Volatile
    private var speed = 0f
    @Volatile
    private var positionUpdatedAt = 0L
    private var metadataVersion = 0
    @Volatile
    private var lastSentAt = 0L
    @Volatile
    private var artworkBytes: ByteArray? = null
    private var lastArtworkBitmap: android.graphics.Bitmap? = null
    @Volatile
    private var artworkUrl: String? = null
    @Volatile
    private var trackId: String? = null
    private var metadataLogCount = 0
    private var lastArtworkSent: ByteArray? = null

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var heartbeatRunning = false

    private var sendCount = 0
    private var loggedNullContext = false
    /** Lease until which the app is considered subscribed (elapsedRealtime). */
    @Volatile
    private var bridgeLeaseUntil = 0L
    private var subscriptionRegistered = false
    private var overlayShown = false
    private var overlayLocked = false
    private var overlayHidden = false
    private var overlaySource = ""
    private var lastOverlaySig = ""
    private var stateSeq = 0L

    private val heartbeat = object : Runnable {
        override fun run() {
            if (!OverlayPrefs.lspEnabled) {
                heartbeatRunning = false
                return
            }
            val now = SystemClock.elapsedRealtime()
            // Playing apps publish fast; paused apps publish a slow keep-alive so the
            // app/SystemUI do not drop the track after 30 s of pause. Stopped apps stop.
            when {
                title.isNotBlank() && playState == PlaybackState.STATE_PLAYING -> publish(force = true)
                title.isNotBlank() && playState == PlaybackState.STATE_PAUSED &&
                    now - lastSentAt >= PAUSED_HEARTBEAT_MS -> publish(force = true)
                playState == PlaybackState.STATE_NONE || playState == PlaybackState.STATE_STOPPED -> {
                    heartbeatRunning = false
                    return
                }
            }
            handler.postDelayed(this, HEARTBEAT_MS)
        }
    }

    /** Asks SystemUI for the overlay state; the notification follows the answer. */
    private val overlayStatePoller = object : Runnable {
        override fun run() {
            // Only ask SystemUI while LSP + no-background (the only mode that posts
            // the music-app notification); otherwise stop polling.
            if (!(OverlayPrefs.lspEnabled && OverlayPrefs.noBackground)) return
            runCatching {
                android.app.AndroidAppHelper.currentApplication()?.sendBroadcast(
                    Intent(LspProtocol.ACTION_QUERY_OVERLAY_STATE)
                        .setPackage(LspProtocol.SYSTEMUI_PACKAGE)
                        .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value),
                )
            }
            handler.postDelayed(this, OVERLAY_POLL_MS)
        }
    }

    private fun ensureHeartbeat() {
        if (!OverlayPrefs.lspEnabled) return
        if (heartbeatRunning) return
        heartbeatRunning = true
        handler.postDelayed(heartbeat, HEARTBEAT_MS)
    }

    fun captureMetadata(metadata: MediaMetadata) {
        val newTitle = metadata.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val newArtist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val newAlbum = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val newDuration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)

        val changed = newTitle != title || newArtist != artist || newAlbum != album
        trackId = SpotifyId.from(metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID))
        title = newTitle
        artist = newArtist
        album = newAlbum
        durationMs = newDuration

        // Spotify usually carries the cover as a URI rather than a Bitmap.
        val artUri = metadata.getString(MetadataKeyArtHttps)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                ?.let(::spotifyImageToHttps)
        if (artUri != artworkUrl) artworkUrl = artUri

        val bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val artworkChanged = bitmap !== lastArtworkBitmap
        if (bitmap != null && (changed || artworkChanged)) {
            artworkBytes = encodeArtwork(bitmap)
            lastArtworkBitmap = bitmap
        } else if (bitmap == null && changed) {
            artworkBytes = null
            lastArtworkBitmap = null
        }

        if (changed) {
            metadataVersion++
            if (metadataLogCount++ < 5) {
                XposedBridge.log(
                    "[LyricueLSP] meta title=$newTitle art=${bitmap != null} " +
                        "dur=$newDuration artists=$newArtist",
                )
            }
        }
        if (!OverlayPrefs.lspEnabled) return
        ensureHeartbeat()
        SystemUiLyrics.ensure(newTitle, newArtist, newAlbum, newDuration)
        publish(force = changed)
    }

    fun captureState(state: PlaybackState) {
        val stateChanged = state.state != playState
        playState = state.state
        positionMs = state.position
        speed = state.playbackSpeed
        positionUpdatedAt = SystemClock.elapsedRealtime()
        if (!OverlayPrefs.lspEnabled) return
        publish(force = stateChanged)
        if (state.state == PlaybackState.STATE_NONE || state.state == PlaybackState.STATE_STOPPED) {
            heartbeatRunning = false
            handler.removeCallbacks(heartbeat)
        } else {
            ensureHeartbeat()
        }
    }

    /** Lyrics fetched by the module; delivered to SystemUI and (if subscribed) to the app. */
    fun publishLyrics(lyricTitle: String, lyricArtist: String, lines: List<LyricLine>) {
        SystemUiBridge.sendLyrics(lyricTitle, lyricArtist, lines)
        if (isBridgeActive()) SystemUiBridge.sendLyricsToApp(lyricTitle, lines)
        // Push the freshly fetched lyrics to the status-bar / SuperLyric targets at
        // once instead of waiting for the next heartbeat (up to 5 s while paused).
        val context = runCatching { android.app.AndroidAppHelper.currentApplication() }
            .getOrNull() ?: return
        ModuleLyricPublisher.publish(
            context,
            lyricTitle,
            lyricArtist,
            lines,
            effectivePosition(),
            playState == 3,
        )
    }

    /** Broadcast only while the Lyricue UI subscribes; otherwise it would wake the app. */
    fun ensureSubscriptionReceiver(context: Context) {
        if (subscriptionRegistered) return
        val filter = android.content.IntentFilter().apply {
            addAction(LspProtocol.ACTION_SUBSCRIBE)
            addAction(LspProtocol.ACTION_UNSUBSCRIBE)
            addAction(LspProtocol.ACTION_OVERLAY_STATE)
            addAction(LspProtocol.ACTION_QUERY_OVERLAY_DIAG)
        }
        runCatching {
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val candidate = intent.getStringExtra(LspProtocol.EXTRA_TOKEN)
                    if (!LspToken.adopt(context, candidate)) return
                    when (intent.action) {
                        LspProtocol.ACTION_SUBSCRIBE -> {
                            // Lease: the app re-sends SUBSCRIBE every 10 s while visible.
                            bridgeLeaseUntil = SystemClock.elapsedRealtime() + SUBSCRIPTION_LEASE_MS
                            // The app may have opened after metadata was captured while
                            // LSP was off, or lyrics were never fetched: make sure both
                            // are available before answering.
                            if (title.isNotBlank()) {
                                ensureHeartbeat()
                                SystemUiLyrics.ensure(title, artist, album, durationMs)
                            }
                            publish(force = true)
                            SystemUiLyrics.sendToApp()
                        }

                        LspProtocol.ACTION_UNSUBSCRIBE -> bridgeLeaseUntil = 0L

                        LspProtocol.ACTION_QUERY_OVERLAY_DIAG -> {
                            OverlayDiagnostics.lastNotify?.let {
                                SystemUiBridge.sendNotifyDiag(context, it)
                            }
                        }

                        LspProtocol.ACTION_OVERLAY_STATE -> {
                            overlayShown = intent.getBooleanExtra(LspProtocol.EXTRA_SHOWN, false)
                            overlayLocked = intent.getBooleanExtra(LspProtocol.EXTRA_LOCKED, false)
                            overlayHidden = intent.getBooleanExtra(LspProtocol.EXTRA_HIDDEN, false)
                            overlaySource = intent.getStringExtra(LspProtocol.EXTRA_SOURCE_PACKAGE).orEmpty()
                            XposedLog.log(
                                "overlay state shown=$overlayShown locked=$overlayLocked " +
                                    "hidden=$overlayHidden src=$overlaySource pkg=${context.packageName}",
                            )
                            refreshOverlayNotification(context)
                        }
                    }
                }
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            subscriptionRegistered = true
            XposedLog.log("subscription receiver registered pkg=${context.packageName}")
            // Ask SystemUI for the current overlay state right away: this process may
            // have started after the overlay appeared/hid, so the notification must
            // be rebuilt from the real state (not only after a lock/hide event).
            runCatching {
                context.sendBroadcast(
                    android.content.Intent(LspProtocol.ACTION_QUERY_OVERLAY_STATE)
                        .setPackage(LspProtocol.SYSTEMUI_PACKAGE)
                        .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value),
                )
            }
            // And keep asking periodically: broadcasts can be missed while the
            // music app is paused/frozen in the background.
            if (OverlayPrefs.lspEnabled && OverlayPrefs.noBackground) {
                handler.postDelayed(overlayStatePoller, 5_000)
            }
        }.onFailure {
            XposedLog.log("subscription receiver failed pkg=${context.packageName}: ${it.message}")
            logOnce("subscribe receiver failed: ${it.message}")
        }
    }

    /** True while the app's subscription lease is still valid. */
    fun isBridgeActive(): Boolean =
        bridgeLeaseUntil > 0L && SystemClock.elapsedRealtime() <= bridgeLeaseUntil

    /** Re-applies the cached overlay state after appearance settings changed. */
    fun refreshOverlayFromPrefs(context: Context) {
        if (OverlayPrefs.lspEnabled) {
            // LSP was just enabled: publish whatever state we already captured so
            // the app does not wait for the next playback event, and fetch lyrics.
            if (title.isNotBlank()) {
                ensureHeartbeat()
                SystemUiLyrics.ensure(title, artist, album, durationMs)
            }
            publish(force = true)
            refreshOverlayNotification(context)
            return
        }
        if (!OverlayPrefs.lspEnabled) {
            // LSP was turned off: stop all module-side work and clear the state.
            heartbeatRunning = false
            handler.removeCallbacks(heartbeat)
            handler.removeCallbacks(overlayStatePoller)
            title = ""
            artist = ""
            album = ""
            durationMs = 0L
            playState = PlaybackState.STATE_NONE
            positionMs = 0L
            speed = 0f
            trackId = null
            artworkUrl = null
            artworkBytes = null
            lastSentAt = 0L
            lastOverlaySig = ""
            bridgeLeaseUntil = 0L
            return
        }
        refreshOverlayNotification(context)
    }

    /** Only the music app that owns playback posts the overlay notification. */
    private fun refreshOverlayNotification(context: Context) {
        val sig = "$overlayShown|$overlayLocked|$overlayHidden|$overlaySource|" +
            "${OverlayPrefs.lspEnabled}|${OverlayPrefs.noBackground}|${OverlayPrefs.overlayEnabled}"
        if (sig == lastOverlaySig) {
            XposedLog.log("notify refresh skipped: unchanged sig=$sig")
            return
        }
        OverlayPrefs.notificationSourcePackage = overlaySource
        XposedLog.log(
            "notify refresh pkg=${context.packageName} src=$overlaySource " +
                "shown=$overlayShown locked=$overlayLocked hidden=$overlayHidden " +
                "lsp=${OverlayPrefs.lspEnabled} noBg=${OverlayPrefs.noBackground} overlay=${OverlayPrefs.overlayEnabled}",
        )
        if (context.packageName != overlaySource) {
            LockNotifier.cancel(context, "not playback owner")
            lastOverlaySig = sig
            return
        }
        val ok = LockNotifier.update(
            context,
            shown = overlayShown,
            locked = overlayLocked,
            hidden = overlayHidden,
        )
        // Only remember the signature when the notification was actually posted (or
        // intentionally skipped because of the mode gate); failures retry next time.
        if (ok || !OverlayPrefs.lspEnabled || !OverlayPrefs.noBackground || !OverlayPrefs.overlayEnabled) {
            lastOverlaySig = sig
        }
    }

    private fun effectivePosition(): Long = PlaybackSnapshot(
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        positionMs = positionMs,
        speed = speed,
        isPlaying = playState == 3,
        anchorAt = positionUpdatedAt,
    ).positionAt(SystemClock.elapsedRealtime())

    private fun publish(force: Boolean) {
        if (!OverlayPrefs.lspEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastSentAt < MIN_INTERVAL_MS) return
        lastSentAt = now

        val context = runCatching { android.app.AndroidAppHelper.currentApplication() }
            .getOrNull() ?: run {
            XposedLog.log("currentApplication() null in publish, retrying next heartbeat")
            logOnce("currentApplication() is null, cannot broadcast")
            return
        }
        ensureSubscriptionReceiver(context)

        val json = JSONObject().apply {
            put("title", title)
            put("artist", artist)
            put("album", album)
            put("duration", durationMs)
            put("state", playState)
            put("position", effectivePosition())
            put("speed", speed.toDouble())
            put("updated", positionUpdatedAt)
            put("sent", now)
            put("meta", metadataVersion)
            put("artUrl", artworkUrl ?: "")
            put("id", trackId ?: "")
            put("package", context.packageName)
            put("seq", ++stateSeq)
        }

        SystemUiBridge.sendState(json.toString())
        SystemUiLyrics.republishIfStale(now)
        // Always hand over (possibly empty) lyrics: ModuleLyricPublisher falls back to
        // the song title, so a track change never leaves the old line in the status bar.
        ModuleLyricPublisher.publish(
            context,
            title,
            artist,
            SystemUiLyrics.currentLines().orEmpty(),
            effectivePosition(),
            playState == 3,
        )
        if (!isBridgeActive()) return

        val intent = Intent(LspProtocol.ACTION_STATE)
            .setClassName(BuildConfig.APPLICATION_ID, LspProtocol.RECEIVER_CLASS)
            .putExtra(LspProtocol.EXTRA_JSON, json.toString())
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)

        val artwork = artworkBytes
        if (artwork != null && artwork !== lastArtworkSent) {
            intent.putExtra(LspProtocol.EXTRA_ART, artwork)
            lastArtworkSent = artwork
        }
        val sent = runCatching { context.sendBroadcast(intent) }
            .onFailure { XposedBridge.log("[LyricueLSP] broadcast failed: ${it.message}") }
            .isSuccess
        if (sent && sendCount++ < 3) {
            XposedBridge.log("[LyricueLSP] sent #$sendCount state=$playState pos=$positionMs title=$title")
        }
    }

    private fun logOnce(message: String) {
        if (loggedNullContext) return
        loggedNullContext = true
        XposedBridge.log("[LyricueLSP] $message")
    }

    private fun encodeArtwork(bitmap: android.graphics.Bitmap): ByteArray? = runCatching {
        val maxSide = 384
        val scale = minOf(
            maxSide.toFloat() / bitmap.width.coerceAtLeast(1),
            maxSide.toFloat() / bitmap.height.coerceAtLeast(1),
            1f,
        )
        val scaled = if (scale < 1f) {
            android.graphics.Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            bitmap
        }
        val out = java.io.ByteArrayOutputStream()
        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
        if (scaled !== bitmap) scaled.recycle()
        out.toByteArray()
    }.getOrNull()

    private const val MIN_INTERVAL_MS = 400L
    private const val HEARTBEAT_MS = 500L
    private const val PAUSED_HEARTBEAT_MS = 5_000L
    private const val OVERLAY_POLL_MS = 5_000L
    private const val SUBSCRIPTION_LEASE_MS = 15_000L

    /** Spotify's own metadata key carrying a ready-to-download HTTPS cover URL. */
    private const val MetadataKeyArtHttps = "com.spotify.music.extra.ART_HTTPS_URI"

    /** `content://…spotify:image:<id>` →`https://i.scdn.co/image/<id>`. */
    private fun spotifyImageToHttps(uri: String): String? {
        if (uri.startsWith("http")) return uri
        val decoded = android.net.Uri.decode(uri)
        val marker = "spotify:image:"
        val index = decoded.indexOf(marker)
        if (index < 0) return null
        val id = decoded.substring(index + marker.length)
            .substringBefore('?')
            .substringBefore('&')
            .trim()
        return if (id.isEmpty()) null else "https://i.scdn.co/image/$id"
    }
}
