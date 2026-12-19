package com.domgur0.lyricue.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color as AndroidColor
import android.graphics.PixelFormat
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.domgur0.lyricue.MainActivity
import com.domgur0.lyricue.core.OverlaySecondary
import com.domgur0.lyricue.core.PlayerHub
import com.domgur0.lyricue.lsp.LspOverlaySettings
import com.domgur0.lyricue.lsp.LspStateClient
import com.domgur0.lyricue.data.model.PlaybackSourceKind
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Lock
import top.yukonga.miuix.kmp.icon.extended.Pause
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme

/**
 * Floating lyrics overlay.
 *
 * Three visible states:
 *  - [OverlayMode.Idle]    lyrics only, no background, draggable; a tap opens the panel
 *  - [OverlayMode.Panel]   translucent scrim + transport / lock / settings buttons
 *  - [OverlayMode.Settings] the same panel, showing colour, size, line count and sub-line options
 *  - [OverlayMode.Locked]  click-through: taps go to the app underneath (unlock from the notification)
 */
class FloatingLyricsService : Service() {

    private lateinit var windowManager: WindowManager
    private val lifecycleOwner = OverlayLifecycleOwner()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var composeView: ComposeView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    /** Media card entry: 锁定/解锁 + 隐藏，mirrors NetEase's desktop-lyrics actions. */

    /** Measured width of the Compose content; the window is recentred from it. */
    private var contentWidth = 0

    /** Horizontal offset from the centred position, so dragging can still nudge it. */
    private var horizontalOffset = 0

    private val mode = MutableStateFlow(OverlayMode.Idle)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        PlayerHub.initialize(applicationContext)
        createChannel()
        startForegroundCompat(buildNotification())

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        lifecycleOwner.create()

        val settings = PlayerHub.settings
        horizontalOffset = settings.overlayX.value
        mode.value = if (settings.overlayLocked.value) OverlayMode.Locked else OverlayMode.Idle
        addOverlay()

        PlayerHub.setOverlayRunning(true)
        PlayerHub.addConsumer(CONSUMER_KEY)
        LspOverlaySettings.push(this)
        if (PlayerHub.settings.lspEnabled.value) LspStateClient.start(this, "overlay")
        observeWindowState()
        scope.launch {
            while (true) {
                LspOverlaySettings.push(this@FloatingLyricsService)
                if (PlayerHub.settings.lspEnabled.value) LspStateClient.renew(this@FloatingLyricsService)
                kotlinx.coroutines.delay(2_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LspOverlaySettings.push(this)
        when (intent?.action) {
            ACTION_STOP -> {
                PlayerHub.settings.setOverlayEnabled(false)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_UNLOCK -> unlock()

            ACTION_TOGGLE_LOCK -> {
                val settings = PlayerHub.settings
                settings.setOverlayLocked(!settings.overlayLocked.value)
            }
        }
        return START_STICKY
    }

    private fun refreshNotification() {
        val notification = buildNotification()
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    override fun onDestroy() {
        scope.cancel()
        PlayerHub.setOverlayRunning(false)
        PlayerHub.removeConsumer(CONSUMER_KEY)
        if (PlayerHub.settings.lspEnabled.value) LspStateClient.stop(this, "overlay")
        LspOverlaySettings.push(this)
        composeView?.let { view -> runCatching { windowManager.removeView(view) } }
        composeView = null
        lifecycleOwner.destroy()
        super.onDestroy()
    }

    // ── Window ───────────────────────────────────────────────────────────────

    private fun addOverlay() {
        val settings = PlayerHub.settings
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            baseFlags(),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = settings.overlayY.value
            alpha = settings.overlayOpacity.value
        }

        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setContent {
                val currentMode by mode.collectAsState()
                OverlayContent(
                    mode = currentMode,
                    onMeasuredWidth = ::updateContentWidth,
                    onDrag = ::moveOverlay,
                    onDragEnd = ::persistPosition,
                    onOpenPanel = { setMode(OverlayMode.Panel) },
                    onClosePanel = { setMode(OverlayMode.Idle) },
                    onOpenSettings = { setMode(OverlayMode.Settings) },
                    onBack = { setMode(OverlayMode.Panel) },
                    onLock = { lock() },
                )
            }
        }

        runCatching { windowManager.addView(view, params) }
            .onFailure {
                Log.e(TAG, "Unable to add overlay", it)
                PlayerHub.settings.setOverlayEnabled(false)
                stopSelf()
                return
            }

        composeView = view
        layoutParams = params
    }

    private fun baseFlags(): Int {
        val locked = mode.value == OverlayMode.Locked
        return WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            if (locked) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0
    }

    private fun moveOverlay(dx: Float, dy: Float) {
        val params = layoutParams ?: return
        val view = composeView ?: return
        params.y = (params.y + dy.toInt()).coerceAtLeast(0)
        horizontalOffset += dx.toInt()
        val maxX = (view.width.coerceAtLeast(0) * 0.25f).toInt()
        horizontalOffset = horizontalOffset.coerceIn(-maxX, maxX)
        params.x = horizontalOffset
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    /** Keeps the window centred on screen (plus the user's horizontal nudge). */
    private fun updateContentWidth(width: Int) {
        if (width <= 0 || width == contentWidth) return
        contentWidth = width
        applyHorizontalPosition()
    }

    private fun applyHorizontalPosition() {
        val params = layoutParams ?: return
        val view = composeView ?: return
        // The window spans the full screen width, so X is a bounded nudge from the
        // centre rather than an absolute screen coordinate.
        val maxX = (view.width.coerceAtLeast(0) * 0.25f).toInt()
        horizontalOffset = horizontalOffset.coerceIn(-maxX, maxX)
        if (params.x == horizontalOffset) return
        params.x = horizontalOffset
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun persistPosition() {
        val params = layoutParams ?: return
        // X is stored as the offset from the centred position, Y is absolute.
        PlayerHub.settings.setOverlayPosition(horizontalOffset, params.y)
    }

    private fun setMode(value: OverlayMode) {
        mode.value = value
        val params = layoutParams ?: return
        val view = composeView ?: return
        params.flags = baseFlags()
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun lock() {
        PlayerHub.settings.setOverlayLocked(true)
        setMode(OverlayMode.Locked)
    }

    private fun unlock() {
        PlayerHub.settings.setOverlayLocked(false)
        setMode(OverlayMode.Idle)
    }

    private fun observeWindowState() {
        val settings = PlayerHub.settings
        scope.launch {
            settings.overlayLocked.collect { locked ->
                val expected = if (locked) OverlayMode.Locked else OverlayMode.Idle
                if (mode.value == OverlayMode.Locked || locked) setMode(expected)
                refreshNotification()
            }
        }
        scope.launch {
            settings.overlayOpacity.collect { opacity ->
                val params = layoutParams ?: return@collect
                val view = composeView ?: return@collect
                params.alpha = opacity
                runCatching { windowManager.updateViewLayout(view, params) }
            }
        }
        // Hide while the app UI is up, while nothing is playing, or shortly after pause.
        scope.launch {
            var pausedAt = 0L
            while (true) {
                val track = PlayerHub.state.value.track
                val playing = track?.isPlaying == true
                if (playing) {
                    pausedAt = 0L
                } else if (track != null && pausedAt == 0L) {
                    pausedAt = System.currentTimeMillis()
                }
                val pausedTooLong = track != null && !playing && pausedAt > 0L &&
                    System.currentTimeMillis() - pausedAt > 3_000L
                val hide = com.domgur0.lyricue.lsp.LspOverlaySettings.appForeground ||
                    track == null || pausedTooLong
                val view = composeView
                if (view != null) {
                    val wanted = if (hide) android.view.View.GONE else android.view.View.VISIBLE
                    if (view.visibility != wanted) view.post { view.visibility = wanted }
                }
                kotlinx.coroutines.delay(400)
            }
        }
    }

    // ── Notification ─────────────────────────────────────────────────────────

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "悬浮歌词", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "悬浮歌词运行时显示" },
        )
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingLyricsService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val lockToggle = PendingIntent.getService(
            this,
            2,
            Intent(this, FloatingLyricsService::class.java).setAction(ACTION_TOGGLE_LOCK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val locked = PlayerHub.settings.overlayLocked.value
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("悬浮歌词运行中")
            .setContentText(if (locked) "已锁定（点击穿透）· 可在通知里解锁" else "点按歌词显示控制面板，拖动可移动位置")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    null,
                    if (locked) "解锁" else "锁定",
                    lockToggle,
                ).build(),
            )
            .addAction(Notification.Action.Builder(null, "隐藏", stop).build())
            .setOngoing(true)

        // Keep a plain (expandable) notification: Android 12's media carousel only
        // renders standard transport actions, so a MediaStyle notification would hide
        // these 锁定/隐藏 buttons. The MediaSession still exposes them as custom
        // actions for controllers that know how to read them.
        return builder.build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "Lyricue/Overlay"
        private const val CHANNEL_ID = "lyricify_overlay"
        private const val NOTIFICATION_ID = 1001
        private const val CONSUMER_KEY = "overlay"
        const val ACTION_STOP = "com.domgur0.lyricue.ACTION_STOP_OVERLAY"
        const val ACTION_UNLOCK = "com.domgur0.lyricue.ACTION_UNLOCK_OVERLAY"
        const val ACTION_TOGGLE_LOCK = "com.domgur0.lyricue.ACTION_TOGGLE_LOCK"
    }
}

private enum class OverlayMode { Idle, Panel, Settings, Locked }

// ── Compose content ──────────────────────────────────────────────────────────

@Composable
private fun OverlayContent(
    mode: OverlayMode,
    onMeasuredWidth: (Int) -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onOpenPanel: () -> Unit,
    onClosePanel: () -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
    onLock: () -> Unit,
) {
    val state by PlayerHub.state.collectAsState()
    val settings = PlayerHub.settings
    val fontSize by settings.overlayFontSize.collectAsState()
    val lines by settings.overlayLines.collectAsState()
    val secondaryMode by settings.overlaySecondary.collectAsState()
    val colorHex by settings.overlayColor.collectAsState()
    val customHex by settings.overlayCustomColor.collectAsState()

    val accent = colorHex.toComposeColor()
    val custom = customHex.toComposeColorOrNull()

    val lyricLines = state.lyrics.lines
    val index = state.activeLineIndex
    val current = lyricLines.getOrNull(index)
    val currentText = current?.text ?: state.activeLineText.ifBlank { state.track?.title.orEmpty() }
    val secondaryText = when (secondaryMode) {
        OverlaySecondary.Translation -> current?.translation
        OverlaySecondary.Romanization -> current?.romanization
        OverlaySecondary.None -> null
    }
    val nextOne = lyricLines.getOrNull(index + 1)?.text.orEmpty()
    val nextTwo = lyricLines.getOrNull(index + 2)?.text.orEmpty()
    val lineProgress = current?.let { line ->
        val start = line.timeMs
        val end = lyricLines.getOrNull(index + 1)?.timeMs ?: (start + 4_000L)
        com.domgur0.lyricue.lsp.ScrollTiming.progress(state.positionMs, start, end)
    } ?: 0f

    MiuixTheme(colors = darkColorScheme()) {
        // The window wraps this Box; reporting its width lets the service keep the
        // overlay horizontally centred even when the lyric line length changes.
        Box(
            modifier = Modifier
                .onSizeChanged { onMeasuredWidth(it.width) }
                .then(
                    if (mode == OverlayMode.Panel || mode == OverlayMode.Settings) {
                        Modifier.pointerInput(mode) {
                            detectTapGestures { onClosePanel() }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            when (mode) {
            OverlayMode.Idle, OverlayMode.Locked -> IdleLyrics(
                current = currentText,
                secondary = secondaryText,
                nextOne = if (lines >= 2) nextOne else "",
                nextTwo = if (lines >= 3) nextTwo else "",
                accent = accent,
                fontSize = fontSize,
                interactive = mode == OverlayMode.Idle,
                progress = lineProgress,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
                onTap = onOpenPanel,
            )

            OverlayMode.Panel -> ControlPanel(
                state = state,
                current = currentText,
                secondary = secondaryText,
                accent = accent,
                fontSize = fontSize,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
                onClose = onClosePanel,
                onLock = onLock,
                onOpenSettings = onOpenSettings,
            )

            OverlayMode.Settings -> LyricsSettingsPanel(
                current = currentText,
                secondary = secondaryText,
                accent = accent,
                fontSize = fontSize,
                lines = lines,
                secondaryMode = secondaryMode,
                customColor = custom,
                selectedColor = colorHex,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
                onBack = onBack,
                onClose = onClosePanel,
                onPickColor = settings::setOverlayColor,
                onCustomColor = { color ->
                    val hex = color.toHexString()
                    settings.setOverlayCustomColor(hex)
                    settings.setOverlayColor(hex)
                },
                onFontSize = { delta -> settings.setOverlayFontSize(fontSize + delta) },
                onLines = settings::setOverlayLines,
                onSecondary = settings::setOverlaySecondary,
            )
            }
        }
    }
}

@Composable
private fun IdleLyrics(
    current: String,
    secondary: String?,
    nextOne: String,
    nextTwo: String,
    accent: Color,
    fontSize: Int,
    interactive: Boolean,
    progress: Float,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onTap: () -> Unit,
) {
    Column(
        modifier = Modifier
            .then(
                if (interactive) {
                    Modifier
                        .pointerInput(Unit) {
                            detectDragGestures(onDragEnd = onDragEnd, onDragCancel = onDragEnd) { change, drag ->
                                change.consume()
                                onDrag(drag.x, drag.y)
                            }
                        }
                        .pointerInput(Unit) { detectTapGestures { onTap() } }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OutlinedLyric(current, accent, fontSize, progress = progress)
        if (!secondary.isNullOrBlank()) {
            OutlinedLyric(
                text = secondary,
                color = Color.White,
                fontSize = (fontSize * 0.62f).toInt(),
                topPadding = 2.dp,
            )
        }
        if (nextOne.isNotBlank()) {
            OutlinedLyric(
                text = nextOne,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = (fontSize * 0.72f).toInt(),
                topPadding = 2.dp,
            )
        }
        if (nextTwo.isNotBlank()) {
            OutlinedLyric(
                text = nextTwo,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = (fontSize * 0.62f).toInt(),
                topPadding = 2.dp,
            )
        }
    }
}

/**
 * Text with a dark outline instead of a background panel: readable on both light and
 * dark apps while keeping the floating lyrics completely transparent.
 */
@Composable
private fun OutlinedLyric(
    text: String,
    color: Color,
    fontSize: Int,
    topPadding: androidx.compose.ui.unit.Dp = 0.dp,
    fontWeight: FontWeight = FontWeight.SemiBold,
    progress: Float? = null,
) {
    if (progress == null) {
        Box(modifier = Modifier.padding(top = topPadding)) {
            LyricPair(text, color, fontSize, fontWeight, singleLine = false)
        }
        return
    }

    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPadding)
            .clipToBounds(),
    ) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val viewport = with(density) { constraints.maxWidth.toDp() }
        val scroll = androidx.compose.foundation.rememberScrollState()
        val target = (scroll.maxValue * progress.coerceIn(0f, 1f)).roundToInt()
        androidx.compose.runtime.LaunchedEffect(target) {
            val from = scroll.value
            if (from == target) return@LaunchedEffect
            val start = androidx.compose.runtime.withFrameNanos { it }
            while (true) {
                val now = androidx.compose.runtime.withFrameNanos { it }
                val t = ((now - start) / 260_000_000f).coerceIn(0f, 1f)
                scroll.scrollTo((from + (target - from) * t).roundToInt())
                if (t >= 1f) break
            }
        }
        Box(modifier = Modifier.fillMaxWidth().horizontalScroll(scroll)) {
            Box(
                modifier = Modifier.widthIn(min = viewport),
                contentAlignment = Alignment.Center,
            ) {
                LyricPair(text, color, fontSize, fontWeight, singleLine = true)
            }
        }
    }
}

/** Stroke under the fill; single-line when the caller enables scrolling. */
@Composable
private fun LyricPair(
    text: String,
    color: Color,
    fontSize: Int,
    fontWeight: FontWeight,
    singleLine: Boolean,
) {
    val maxLines = if (singleLine) 1 else Int.MAX_VALUE
    val softWrap = !singleLine
    Text(
        text = text,
        color = Color.Black.copy(alpha = 0.55f),
        fontSize = fontSize.sp,
        fontWeight = fontWeight,
        textAlign = TextAlign.Center,
        maxLines = maxLines,
        softWrap = softWrap,
        style = TextStyle(drawStyle = Stroke(width = fontSize * 0.16f)),
    )
    Text(
        text = text,
        color = color,
        fontSize = fontSize.sp,
        fontWeight = fontWeight,
        textAlign = TextAlign.Center,
        maxLines = maxLines,
        softWrap = softWrap,
    )
}

@Composable
private fun ControlPanel(
    state: PlayerHub.State,
    current: String,
    secondary: String?,
    accent: Color,
    fontSize: Int,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onClose: () -> Unit,
    onLock: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val canControl = state.track?.source == PlaybackSourceKind.Spotify ||
            state.track?.source == PlaybackSourceKind.Lsp ||
            state.track?.source == PlaybackSourceKind.MediaSession
    val isPlaying = state.track?.isPlaying == true

    PanelContainer(onDrag = onDrag, onDragEnd = onDragEnd) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "悬浮歌词",
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 12.sp,
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                Icon(
                    imageVector = MiuixIcons.Close,
                    contentDescription = "收起面板",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        Text(
            text = current,
            color = accent,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )
        if (!secondary.isNullOrBlank()) {
            Text(
                text = secondary,
                color = Color.White.copy(alpha = 0.8f),
                fontSize = (fontSize * 0.62f).sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PanelIcon(
                icon = MiuixIcons.Lock,
                description = "锁定（点击穿透）",
                onClick = onLock,
            )
            if (canControl) {
                PanelIcon(
                    icon = MiuixIcons.ChevronBackward,
                    description = "上一首",
                    onClick = { PlayerHub.previous() },
                )
                PanelIcon(
                    icon = if (isPlaying) MiuixIcons.Pause else MiuixIcons.Play,
                    description = if (isPlaying) "暂停" else "播放",
                    onClick = { PlayerHub.togglePlayback() },
                    filled = true,
                )
                PanelIcon(
                    icon = MiuixIcons.ChevronForward,
                    description = "下一首",
                    onClick = { PlayerHub.next() },
                )
            }
            PanelIcon(
                icon = MiuixIcons.Settings,
                description = "歌词设置",
                onClick = onOpenSettings,
            )
        }
    }
}

@Composable
private fun LyricsSettingsPanel(
    current: String,
    secondary: String?,
    accent: Color,
    fontSize: Int,
    lines: Int,
    secondaryMode: OverlaySecondary,
    customColor: Color?,
    selectedColor: String,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onPickColor: (String) -> Unit,
    onCustomColor: (Color) -> Unit,
    onFontSize: (Int) -> Unit,
    onLines: (Int) -> Unit,
    onSecondary: (OverlaySecondary) -> Unit,
) {
    val presets = listOf(
        "#39B4E8", "#E05252", "#52C57A", "#C9A84C", "#7B5CC7",
    )
    val swatches = presets.map { it to it.toComposeColor() } +
        (customColor?.let { listOf(selectedColor to it) } ?: emptyList())

    PanelContainer(onDrag = onDrag, onDragEnd = onDragEnd) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(30.dp)) {
                Icon(
                    imageVector = MiuixIcons.Back,
                    contentDescription = "返回",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(17.dp),
                )
            }
            Text(
                text = "歌词设置",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp,
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                Icon(
                    imageVector = MiuixIcons.Close,
                    contentDescription = "收起面板",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        Text(
            text = current,
            color = accent,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
        if (!secondary.isNullOrBlank()) {
            Text(
                text = secondary,
                color = Color.White.copy(alpha = 0.7f),
                fontSize = (fontSize * 0.6f).sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(10.dp))

        // Colour: presets from the app settings plus the custom colour, if any.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            swatches.forEach { (hex, color) ->
                val selected = hex.equals(selectedColor, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(if (selected) Color.White.copy(alpha = 0.9f) else Color.Transparent)
                        .padding(3.dp)
                        .clip(CircleShape)
                        .background(color)
                        .clickable { onPickColor(hex) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Font size
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("字号", color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Chip(label = "A-", selected = false) { onFontSize(-2) }
            Text(
                text = "$fontSize",
                color = Color.White,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
            Chip(label = "A+", selected = false) { onFontSize(2) }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("行数", color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Chip("单行", lines == 1) { onLines(1) }
            Spacer(Modifier.width(6.dp))
            Chip("双行", lines == 2) { onLines(2) }
            Spacer(Modifier.width(6.dp))
            Chip("三行", lines == 3) { onLines(3) }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("副行", color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Chip("翻译", secondaryMode == OverlaySecondary.Translation) {
                onSecondary(OverlaySecondary.Translation)
            }
            Spacer(Modifier.width(6.dp))
            Chip("罗马音", secondaryMode == OverlaySecondary.Romanization) {
                onSecondary(OverlaySecondary.Romanization)
            }
            Spacer(Modifier.width(6.dp))
            Chip("关闭", secondaryMode == OverlaySecondary.None) {
                onSecondary(OverlaySecondary.None)
            }
        }
    }
}

@Composable
private fun PanelContainer(
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black.copy(alpha = 0.80f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        // A slim handle also acts as the drag target while the panel is open.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectDragGestures(onDragEnd = onDragEnd, onDragCancel = onDragEnd) { change, drag ->
                        change.consume()
                        onDrag(drag.x, drag.y)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(34.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.28f)),
            )
        }
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun PanelIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    filled: Boolean = false,
) {
    if (filled) {
        IconButton(
            onClick = onClick,
            backgroundColor = Color.White.copy(alpha = 0.16f),
            modifier = Modifier.size(42.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }
    } else {
        IconButton(onClick = onClick, modifier = Modifier.size(38.dp)) {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.55f),
            fontSize = 12.sp,
        )
    }
}

// ── Colour helpers ───────────────────────────────────────────────────────────

private fun String.toComposeColor(): Color =
    runCatching { Color(AndroidColor.parseColor(this)) }.getOrDefault(Color(0xFF39B4E8))

private fun String.toComposeColorOrNull(): Color? =
    takeIf { it.isNotBlank() }?.let { runCatching { Color(AndroidColor.parseColor(it)) }.getOrNull() }

private fun Color.toHexString(): String = String.format("#%06X", toArgb() and 0xFFFFFF)
