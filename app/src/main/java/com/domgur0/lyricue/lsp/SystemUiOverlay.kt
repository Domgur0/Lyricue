package com.domgur0.lyricue.lsp

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import org.json.JSONArray
import org.json.JSONObject

/**
 * System-wide lyric overlay owned by the **SystemUI process**.
 *
 * Deliberately thin: SystemUI only receives state/lyrics pushed by the music-app
 * module, draws the window and handles lock/hide/show commands. It does not poll
 * MediaSessions, fetch lyrics or run a high-frequency update loop →those all run
 * in the music-app process so SystemUI stays light.
 */
object SystemUiOverlay {

    private const val ACCENT = 0xFF39B4E8.toInt()
    /** Slow safety tick: pause auto-hide and line-change detection only. */
    private const val TICK_MS = 1_000L
    private const val STALE_MS = 8_000L
    private const val SUBSCRIPTION_LEASE_MS = 60_000L

    private var context: Context? = null
    private var windowManager: WindowManager? = null
    private var root: ViewGroup? = null
    private var params: WindowManager.LayoutParams? = null
    private var composeView: androidx.compose.ui.platform.ComposeView? = null

    private val handler = Handler(Looper.getMainLooper())

    private var lyrics: List<com.domgur0.lyricue.data.model.LyricLine> = emptyList()
    private var title = ""
    private var artist = ""
    private var state = 0
    private var clock: PlaybackSnapshot? = null
    private var lineIndex = -1
    private var locked = false
    private var hidden = false
    private var panelMode = 0
    private var lastStateAt = 0L
    private var pausedAt = 0L

    /** Set when the user taps "显示歌词" so the pause grace period cannot re-hide it. */
    private var forcedShow = false

    /** Package of the music app that currently owns playback (for the notification). */
    private var sourcePackage = ""

    /** Last state timestamp per source package, for the authority filter. */
    private val lastSourceStateAt = HashMap<String, Long>()

    /** Last accepted seq per source package (older reports from the same app are ignored). */
    private val lastSourceSeq = HashMap<String, Long>()

    /** Once paused for the grace period we stay hidden until playback resumes. */
    private var pausedHidden = false

    /** Set while the Lyricue UI is subscribed; lets the app share our lyrics. */
    private var appSubscribedAt = 0L
    private var lastStateJson: String? = null
    private var lastArtUrl: String? = null
    private var lastTrackId: String? = null
    private var lastBroadcastShown: Boolean? = null
    private var lastBroadcastLocked: Boolean? = null
    private var lastBroadcastHidden: Boolean? = null

    private var lastStateForwardAt = 0L

    /** Last Compose payload, used to skip identical updates. */
    private var lastComposeKey: String? = null

    private val staleCheck = object : Runnable {
        override fun run() {
            if (root == null) return
            if (SystemClock.elapsedRealtime() - lastStateAt > STALE_MS) {
                removeWindow()
                return
            }
            handler.postDelayed(this, 2_000L)
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (root == null) return
            if (state == 2 && pausedAt > 0L &&
                SystemClock.elapsedRealtime() - pausedAt > 5_000 && !forcedShow
            ) {
                removeWindow()
                pausedHidden = true
                return
            }
            if (state == 3) {
                pausedHidden = false
                forcedShow = false
            }
            updateLine()
            handler.postDelayed(this, TICK_MS)
        }
    }

    /** Whether the lyric window is currently on screen. */
    private fun isOverlayVisible(): Boolean = root != null && !hidden

    private fun broadcastOverlayState(force: Boolean) {
        val shown = isOverlayVisible()
        if (!force && shown == lastBroadcastShown &&
            locked == lastBroadcastLocked && hidden == lastBroadcastHidden
        ) {
            return
        }
        lastBroadcastShown = shown
        lastBroadcastLocked = locked
        lastBroadcastHidden = hidden
        SystemUiBridge.sendOverlayState(shown, locked, hidden, sourcePackage, context)
        XposedLog.log(
            "overlay state shown=$shown locked=$locked hidden=$hidden src=$sourcePackage force=$force",
        )
        // Diagnostics only while the Lyricue UI is subscribed; never wake the app.
        if (appSubscribedAt > 0L) {
            val now = SystemClock.elapsedRealtime()
            if (now - appSubscribedAt < SUBSCRIPTION_LEASE_MS) {
                sendDiag(shown, locked, hidden, force)
            }
        }
    }

    /** Sends a SystemUI diagnostic snapshot to the Lyricue app (if installed). */
    private fun sendDiag(shown: Boolean, locked: Boolean, hidden: Boolean, force: Boolean) {
        val ctx = context ?: return
        val diag = OverlayDiag(
            at = System.currentTimeMillis(),
            kind = "systemui",
            packageName = ctx.packageName,
            shown = shown,
            locked = locked,
            hidden = hidden,
            sourcePackage = sourcePackage,
            lspEnabled = OverlayPrefs.lspEnabled,
            noBackground = OverlayPrefs.noBackground,
            overlayEnabled = OverlayPrefs.overlayEnabled,
            appOverlay = OverlayPrefs.isAppOverlayRunning(),
            appForeground = OverlayPrefs.isAppForeground(),
            result = "state",
            detail = "force=$force",
        )
        SystemUiBridge.sendDiagToApp(ctx, diag.toJson().toString())
    }

    // ── Install inside SystemUI ──────────────────────────────────────────────

    fun install(classLoader: ClassLoader) {
        runCatching {
            XposedBridge.hookAllMethods(Application::class.java, "onCreate", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val app = param.thisObject as? Application ?: return
                    if (app.packageName != LspProtocol.SYSTEMUI_PACKAGE) return
                    if (context != null) return
                    context = app.applicationContext
                    registerReceiver(app)
                    OverlayPrefs.install(app)
                    OverlayPrefs.onChange = { handler.post { refresh() } }
                    OverlayPrefs.onOverlayEnabled = { handler.post { onOverlayEnabledChanged(true) } }
                    // No MediaSession polling and no lyric fetching here: the music-app
                    // module pushes both via broadcasts.
                    XposedLog.log("systemui overlay ready (thin)")
                }
            })
        }.onFailure { XposedLog.log("systemui hook failed: ${it.message}") }
    }

    private fun canShow(): Boolean = OverlayVisibility.canShow(
        overlayEnabled = OverlayPrefs.overlayEnabled,
        appOverlayRunning = OverlayPrefs.isAppOverlayRunning(),
        appForeground = OverlayPrefs.isAppForeground(),
        lspEnabled = OverlayPrefs.lspEnabled,
        noBackground = OverlayPrefs.noBackground,
    )

    private fun registerReceiver(app: Application) {
        val filter = IntentFilter().apply {
            addAction(LspProtocol.ACTION_SYSTEM_STATE)
            addAction(LspProtocol.ACTION_SYSTEM_LYRICS)
            addAction(LspProtocol.ACTION_SYSTEM_LOCK)
            addAction(LspProtocol.ACTION_SYSTEM_HIDE)
            addAction(LspProtocol.ACTION_SYSTEM_TOGGLE)
            addAction(LspProtocol.ACTION_SYSTEM_SHOW)
            addAction(LspProtocol.ACTION_QUERY_OVERLAY_STATE)
            addAction(LspProtocol.ACTION_SUBSCRIBE)
            addAction(LspProtocol.ACTION_UNSUBSCRIBE)
            addAction(LspProtocol.ACTION_QUERY_OVERLAY_DIAG)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val candidate = intent.getStringExtra(LspProtocol.EXTRA_TOKEN)
                val fromApp = intent.action == LspProtocol.ACTION_SUBSCRIBE ||
                    intent.action == LspProtocol.ACTION_UNSUBSCRIBE ||
                    intent.action == LspProtocol.ACTION_QUERY_OVERLAY_STATE ||
                    intent.action == LspProtocol.ACTION_QUERY_OVERLAY_DIAG
                if (fromApp) {
                    // The app itself is talking: adopt and check its own token.
                    if (!LspToken.adoptApp(ctx, candidate)) return
                    if (candidate != LspToken.appValue()) return
                } else {
                    // Music-app module (or Spotify) is talking: module token.
                    if (!LspToken.adopt(ctx, candidate)) return
                    if (candidate != LspToken.value) return
                }
                when (intent.action) {
                    LspProtocol.ACTION_SYSTEM_STATE ->
                        intent.getStringExtra(LspProtocol.EXTRA_JSON)?.let(::onState)

                    LspProtocol.ACTION_SYSTEM_LYRICS ->
                        intent.getStringExtra(LspProtocol.EXTRA_JSON)?.let(::onLyrics)

                    LspProtocol.ACTION_SYSTEM_LOCK ->
                        setLocked(intent.getBooleanExtra(LspProtocol.EXTRA_LOCKED, true))

                    LspProtocol.ACTION_SYSTEM_TOGGLE -> setLocked(!locked)

                    LspProtocol.ACTION_SYSTEM_SHOW -> showLyrics()

                    LspProtocol.ACTION_QUERY_OVERLAY_STATE -> {
                        broadcastOverlayState(force = true)
                        SystemUiBridge.sendAppearanceToModules(context)
                    }

                    LspProtocol.ACTION_SYSTEM_HIDE -> {
                        hidden = true
                        removeWindow()
                    }

                    LspProtocol.ACTION_SUBSCRIBE -> {
                        appSubscribedAt = SystemClock.elapsedRealtime()
                        lastStateJson?.let { SystemUiBridge.sendStateToApp(it) }
                        if (lyrics.isNotEmpty()) {
                            SystemUiBridge.sendLyricsToApp(title, lyrics)
                        }
                    }

                    LspProtocol.ACTION_UNSUBSCRIBE -> appSubscribedAt = 0L

                    LspProtocol.ACTION_QUERY_OVERLAY_DIAG -> {
                        val last = OverlayDiagnostics.lastSystemUi
                        if (last != null) {
                            SystemUiBridge.sendDiagToApp(ctx, last.toJson().toString())
                        } else {
                            sendDiag(isOverlayVisible(), locked, hidden, force = false)
                        }
                    }
                }
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                app.registerReceiver(receiver, filter)
            }
        }.onFailure { XposedLog.log("systemui receiver failed: ${it.message}") }
    }

    // ── Data from the music-app module ───────────────────────────────────────

    private fun onState(json: String) {
        val node = runCatching { JSONObject(json) }.getOrNull() ?: return
        val newTitle = node.optString("title")
        if (newTitle.isBlank()) return

        val now = SystemClock.elapsedRealtime()
        val incomingState = node.optInt("state", 0)
        val newArtist = node.optString("artist")
        val newAlbum = node.optString("album")
        val newId = node.optString("id")
        val newArt = node.optString("artUrl")
        val trackChanged = newTitle != title || newArtist != artist || newId != lastTrackId
        val incomingSource = node.optString("package")
        val seq = node.optLong("seq", 0L)
        // Authority: a paused background app must not overwrite the app that is
        // currently playing. If the incoming report is not playing and another
        // source reported within the last 5 s, ignore it.
        val lastOwner = sourcePackage
        if (incomingSource.isNotBlank() && lastOwner.isNotBlank() && incomingSource != lastOwner &&
            incomingState != 3 && (now - (lastSourceStateAt[lastOwner] ?: 0L)) < 5_000L
        ) {
            return
        }
        // Drop out-of-order reports from the same source.
        if (incomingSource.isNotBlank() && seq > 0L && seq <= (lastSourceSeq[incomingSource] ?: 0L)) {
            return
        }
        if (incomingSource.isNotBlank()) {
            lastSourceStateAt[incomingSource] = now
            if (seq > 0L) lastSourceSeq[incomingSource] = seq
        }
        if (incomingSource.isNotBlank() && incomingSource != sourcePackage) {
            sourcePackage = incomingSource
            broadcastOverlayState(force = true)
        }

        val incoming = PlaybackSnapshot(
            title = newTitle,
            artist = newArtist,
            album = newAlbum,
            durationMs = node.optLong("duration", 0L),
            positionMs = node.optLong("position", 0L).coerceAtLeast(0L),
            speed = node.optDouble("speed", 1.0).toFloat().takeIf { it > 0f } ?: 1f,
            isPlaying = incomingState == 3,
            anchorAt = now,
        )
        val stateChanged = incomingState != state
        clock = if (trackChanged) incoming else clock?.mergedWith(incoming, now) ?: incoming
        state = incomingState
        // Playing/paused changes must recompose even when the line index is unchanged,
        // otherwise Compose keeps advancing the scroll after a pause.
        if (stateChanged) lastComposeKey = null
        pausedAt = if (incomingState == 2) {
            if (pausedAt == 0L) now else pausedAt
        } else {
            0L
        }
        lastStateAt = now
        lastArtUrl = newArt.ifBlank { null }
        lastTrackId = newId.ifBlank { null }

        // Keep the latest state JSON for the Lyricue UI (forwarded only when subscribed).
        lastStateJson = JSONObject().apply {
            put("title", newTitle)
            put("artist", newArtist)
            put("album", newAlbum)
            put("duration", incoming.durationMs)
            put("state", incomingState)
            put("position", clock?.positionAt(now) ?: incoming.positionMs)
            put("speed", incoming.speed.toDouble())
            put("updated", now)
            put("artUrl", newArt)
            put("id", newId)
            put("package", incomingSource)
        }.toString()
        if (appSubscribedAt > 0L && now - appSubscribedAt < SUBSCRIPTION_LEASE_MS &&
            now - lastStateForwardAt > 900L
        ) {
            lastStateForwardAt = now
            lastStateJson?.let { SystemUiBridge.sendStateToApp(it) }
        }

        // Playback ended/stopped: drop the overlay.
        if (incomingState == 0 || incomingState == 1) {
            removeWindow()
            return
        }
        if (incomingState == 3) pausedHidden = false
        if (incomingState == 2 && pausedHidden && !forcedShow) {
            removeWindow()
            return
        }

        if (trackChanged) {
            title = newTitle
            artist = newArtist
            lyrics = emptyList()
            lineIndex = -1
        }
        artist = newArtist

        if (!canShow()) {
            removeWindow()
            return
        }

        ensureWindow()
        startTicker()
        updateLine()
    }

    private fun onLyrics(json: String) {
        val node = runCatching { JSONObject(json) }.getOrNull() ?: return
        if (node.optString("title") != title) return
        val array = node.optJSONArray("lines") ?: JSONArray()
        val parsed = ArrayList<com.domgur0.lyricue.data.model.LyricLine>(array.length())
        for (index in 0 until array.length()) {
            val row = array.optJSONArray(index) ?: continue
            parsed += com.domgur0.lyricue.data.model.LyricLine(
                timeMs = row.optLong(0),
                text = row.optString(1),
                translation = row.optString(2).takeIf { it.isNotBlank() },
                romanization = row.optString(3).takeIf { it.isNotBlank() },
            )
        }
        lyrics = parsed
        lineIndex = -1
        updateLine()
    }

    // ── Window ───────────────────────────────────────────────────────────────

    private fun ensureWindow() {
        if (!canShow() || root != null || hidden) return
        val context = context ?: return
        val manager = context.getSystemService(WindowManager::class.java) ?: return
        windowManager = manager

        SystemUiCompose.callbacks = SystemUiCompose.Callbacks(
            onTap = {
                if (!locked) {
                    panelMode = 1
                    pushCompose()
                }
            },
            onDrag = { delta -> dragWindow(delta) },
            onDragEnd = { params?.y?.let(OverlayPrefs::setOffset) },
            onPrevious = { control(LspProtocol.CMD_PREVIOUS) },
            onPlayPause = { control(LspProtocol.CMD_TOGGLE) },
            onNext = { control(LspProtocol.CMD_NEXT) },
            onLock = { setLocked(true) },
            onClosePanels = {
                panelMode = 0
                pushCompose()
            },
            onOpenSettings = {
                panelMode = 2
                pushCompose()
            },
            onBack = {
                panelMode = if (panelMode == 3) 2 else 1
                pushCompose()
            },
            onPickColor = { hex ->
                OverlayPrefs.setAccentHex(hex)
                notifyApp("color", hex)
            },
            onPickCustomColor = { hex ->
                OverlayPrefs.setAccentHex(hex)
                notifyApp("customColor", hex)
            },
            onOpenColorPicker = {
                panelMode = 3
                pushCompose()
            },
            onFontSize = { size ->
                OverlayPrefs.updateFontSize(size)
                notifyApp("fontSize", size)
            },
            onLines = { count ->
                OverlayPrefs.updateLines(count)
                notifyApp("lines", count)
            },
            onSecondary = { mode ->
                OverlayPrefs.updateSecondary(mode)
                notifyApp("secondary", mode)
            },
        )

        val compose = SystemUiCompose.create(context)
        composeView = compose
        lastComposeKey = null
        val container: ViewGroup = compose ?: buildFallback(context)

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP
            y = OverlayPrefs.offsetY ?: dp(context, 150)
            alpha = OverlayPrefs.opacity
            if (locked) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        val added = runCatching {
            manager.addView(container, layoutParams)
            true
        }.getOrElse {
            XposedLog.log("system overlay add failed: $it")
            false
        }
        if (!added) {
            broadcastOverlayState(force = true)
            return
        }

        windowManager = manager
        params = layoutParams
        root = container
        handler.removeCallbacks(staleCheck)
        handler.postDelayed(staleCheck, 2_000L)
        broadcastOverlayState(force = true)
        XposedLog.log("system overlay shown")
    }

    private fun dragWindow(deltaY: Float) {
        val layoutParams = params ?: return
        val context = context ?: return
        val screenHeight = context.resources.displayMetrics.heightPixels
        val minY = dp(context, 24)
        val maxY = (screenHeight - dp(context, 120)).coerceAtLeast(minY)
        layoutParams.y = (layoutParams.y + deltaY.toInt()).coerceIn(minY, maxY)
        runCatching { root?.let { windowManager?.updateViewLayout(it, layoutParams) } }
    }

    private fun showLyrics() {
        hidden = false
        forcedShow = true
        pausedHidden = false
        // The app may have turned the overlay off; re-enable it here so the window
        // can actually appear, and mirror the change back to the app's switch.
        if (!OverlayPrefs.overlayEnabled) {
            OverlayPrefs.overlayEnabled = true
            OverlayPrefs.persist()
            notifyApp("overlayEnabled", true)
        }
        ensureWindow()
        startTicker()
        updateLine()
        broadcastOverlayState(force = true)
        sendDiag(isOverlayVisible(), locked, hidden, force = true)
    }

    /** App flipped "显示悬浮歌词" on: make the window appear right away. */
    private fun onOverlayEnabledChanged(enabled: Boolean) {
        if (!enabled) return
        if (!OverlayPrefs.overlayEnabled) return
        hidden = false
        pausedHidden = false
        forcedShow = true
        ensureWindow()
        startTicker()
        updateLine()
        broadcastOverlayState(force = true)
    }

    private fun removeWindow() {
        if (root == null) return
        runCatching { root?.let { windowManager?.removeView(it) } }
        composeView = null
        lastComposeKey = null
        root = null
        params = null
        windowManager = null
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(staleCheck)
        broadcastOverlayState(force = true)
    }

    private fun buildFallback(context: Context): ViewGroup {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(context, 48), dp(context, 8), dp(context, 48), dp(context, 8))
        }
        container.addView(
            TextView(context).apply {
                text = "歌词加载中…"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, OverlayPrefs.fontSize.toFloat())
                setTextColor(OverlayPrefs.accent)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                setShadowLayer(6f, 0f, 2f, Color.argb(190, 0, 0, 0))
            },
        )
        return container
    }

    private fun setLocked(value: Boolean) {
        locked = value
        if (value) panelMode = 0
        pushCompose()
        val layoutParams = params ?: run {
            broadcastOverlayState(force = true)
            return
        }
        layoutParams.flags = if (value) {
            layoutParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            layoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        runCatching { root?.let { windowManager?.updateViewLayout(it, layoutParams) } }
        broadcastOverlayState(force = true)
    }

    private fun control(command: String) {
        // No direct MediaController here any more: always ask the music-app module.
        val context = context ?: return
        val intent = Intent(LspProtocol.ACTION_CONTROL)
            .putExtra(LspProtocol.EXTRA_COMMAND, command)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
        runCatching { context.sendBroadcast(intent) }
    }

    /** Mirrors a change made in the overlay's own settings panel back to the app. */
    private fun notifyApp(key: String, value: Any) {
        val context = context ?: return
        // Explicit component: an implicit broadcast would be dropped while the app
        // is in the background, leaving the app's switch at "off".
        val intent = Intent(LspProtocol.ACTION_OVERLAY_CHANGE)
            .setClassName(
                com.domgur0.lyricue.BuildConfig.APPLICATION_ID,
                "com.domgur0.lyricue.lsp.LspOverlayChangeReceiver",
            )
            .putExtra(LspProtocol.EXTRA_KEY, key)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.appValue())
        when (value) {
            is String -> intent.putExtra(LspProtocol.EXTRA_VALUE, value)
            is Int -> intent.putExtra(LspProtocol.EXTRA_VALUE, value)
            is Boolean -> intent.putExtra(LspProtocol.EXTRA_VALUE, value)
        }
        runCatching { context.sendBroadcast(intent) }
    }

    // ── Lyrics ───────────────────────────────────────────────────────────────

    private fun startTicker() {
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, TICK_MS)
    }

    private fun estimatedPositionMs(): Long =
        clock?.positionAt(SystemClock.elapsedRealtime()) ?: 0L

    private fun updateLine() {
        if (composeView != null) {
            val newIndex = if (lyrics.isNotEmpty()) {
                LyricIndex.indexAt(lyrics, estimatedPositionMs())
            } else {
                -1
            }
            if (newIndex != lineIndex || lastComposeKey == null) {
                lineIndex = newIndex
                pushCompose()
            }
            return
        }
        // Fallback (no Compose): only the current line is shown.
        val view = (root as? LinearLayout)?.getChildAt(0) as? TextView ?: return
        view.text = lyrics.getOrNull(lineIndex)?.text ?: title
    }

    private fun refresh() {
        handler.post {
            if (!canShow()) {
                removeWindow()
                return@post
            }
            // The app may have just turned the overlay on: show it without waiting
            // for the next playback state report.
            if (root == null && !hidden) {
                val pausedTooLong = state == 2 && pausedAt > 0L &&
                    SystemClock.elapsedRealtime() - pausedAt > 5_000 && !forcedShow
                if (state == 3 || (state == 2 && !pausedHidden && !pausedTooLong)) {
                    ensureWindow()
                    startTicker()
                    updateLine()
                }
            }
            if (params != null) {
                params?.alpha = OverlayPrefs.opacity
                params?.let { layoutParams ->
                    root?.let { windowManager?.updateViewLayout(it, layoutParams) }
                }
            }
            // Style may have changed: force one recompose.
            lastComposeKey = null
            updateLine()
        }
    }

    private fun pushCompose() {
        if (composeView == null) return
        val line = lyrics.getOrNull(lineIndex)
        val secondary = when (OverlayPrefs.secondary) {
            "Translation" -> line?.translation
            "Romanization" -> line?.romanization
            else -> null
        }
        val next = if (OverlayPrefs.lines >= 2) lyrics.getOrNull(lineIndex + 1)?.text.orEmpty() else ""
        val next2 = if (OverlayPrefs.lines >= 3) lyrics.getOrNull(lineIndex + 2)?.text.orEmpty() else ""
        val start = line?.timeMs ?: 0L
        val end = line?.let { lyrics.getOrNull(lineIndex + 1)?.timeMs ?: (it.timeMs + 4_000L) } ?: 0L
        val key = listOf(
            lineIndex, title, line?.text, secondary, next, next2,
            OverlayPrefs.accent, OverlayPrefs.fontSize, locked, state == 3, panelMode,
            OverlayPrefs.lines, OverlayPrefs.secondary,
        ).joinToString("|")
        if (key == lastComposeKey) return
        lastComposeKey = key
        SystemUiCompose.update(
            SystemUiCompose.Ui(
                current = line?.text ?: title,
                secondary = secondary,
                next = next,
                next2 = next2,
                accent = OverlayPrefs.accent.toLong() and 0xFFFFFFFFL,
                fontSize = OverlayPrefs.fontSize,
                locked = locked,
                playing = state == 3,
                panelMode = panelMode,
                lines = OverlayPrefs.lines,
                secondaryMode = OverlayPrefs.secondary,
                currentProgress = 0f,
                lineStartMs = start,
                lineEndMs = end,
                positionMs = estimatedPositionMs(),
                speed = clock?.speed ?: 1f,
            ),
        )
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
