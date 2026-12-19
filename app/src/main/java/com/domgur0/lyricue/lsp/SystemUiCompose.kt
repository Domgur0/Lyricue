package com.domgur0.lyricue.lsp

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.foundation.layout.width
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.ColorPicker
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.flow.MutableStateFlow
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Lock
import top.yukonga.miuix.kmp.icon.extended.Pause
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.icon.extended.Settings

/**
 * Compose floating lyrics for the SystemUI overlay — a 1:1 port of the in-app overlay:
 *  - outlined lyric text (stroke under the fill), same size ratios;
 *  - tap to open the control panel, drag to move;
 *  - panel with 锁定 / 上一首 / 播放 / 下一首 / 歌词设置 icons;
 *  - settings panel with colour swatches, font size, line count and secondary text.
 */
object SystemUiCompose {

    data class Ui(
        val current: String = "",
        val secondary: String? = null,
        val next: String = "",
        val next2: String = "",
        val accent: Long = 0xFF39B4E8,
        val fontSize: Int = 22,
        val locked: Boolean = false,
        val playing: Boolean = false,
        val panelMode: Int = 0, // 0 idle, 1 controls, 2 settings
        val lines: Int = 2,
        val secondaryMode: String = "Translation",
        val currentProgress: Float = 0f,
        /** Current line time window and playback position at push time; when set,
         *  Compose advances the scroll itself per frame instead of the service
         *  re-pushing a new progress value every tick. */
        val lineStartMs: Long = 0L,
        val lineEndMs: Long = 0L,
        val positionMs: Long = 0L,
        val speed: Float = 1f,
    )

    class Callbacks(
        val onTap: () -> Unit,
        val onDrag: (Float) -> Unit,
        val onDragEnd: () -> Unit,
        val onPrevious: () -> Unit,
        val onPlayPause: () -> Unit,
        val onNext: () -> Unit,
        val onLock: () -> Unit,
        val onClosePanels: () -> Unit,
        val onOpenSettings: () -> Unit,
        val onBack: () -> Unit,
        val onPickColor: (String) -> Unit,
        val onPickCustomColor: (String) -> Unit,
        val onOpenColorPicker: () -> Unit,
        val onFontSize: (Int) -> Unit,
        val onLines: (Int) -> Unit,
        val onSecondary: (String) -> Unit,
    )

    private val state = MutableStateFlow(Ui())

    var callbacks: Callbacks? = null

    fun update(ui: Ui) {
        state.value = ui
    }

    fun create(context: Context): ComposeView? = runCatching {
        val view = ComposeView(context).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        val owner = com.domgur0.lyricue.overlay.OverlayLifecycleOwner().apply { create() }
        view.setViewTreeLifecycleOwner(owner)
        view.setViewTreeSavedStateRegistryOwner(owner)
        view.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool,
        )
        view.setContent {
            val ui by state.collectAsState()
            OverlayUi(ui)
        }
        view
    }.onFailure { XposedLog.log("compose overlay failed: $it") }.getOrNull()

    @Composable
    private fun OverlayUi(ui: Ui) {
        val callbacks = this@SystemUiCompose.callbacks
        when (ui.panelMode) {
            1, 2, 3 -> Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                when (ui.panelMode) {
                    1 -> ControlsPanel(ui, callbacks)
                    2 -> SettingsPanel(ui, callbacks)
                    else -> ColorPickerPanel(ui, callbacks)
                }
            }

            else -> IdleLyrics(ui, callbacks)
        }
    }

    @Composable
    private fun IdleLyrics(ui: Ui, callbacks: Callbacks?) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (ui.locked) Modifier else dragAndTapModifier(callbacks))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LyricBlock(ui)
        }
    }

    @Composable
    private fun ControlsPanel(ui: Ui, callbacks: Callbacks?) {
        PanelContainer(ui, callbacks) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    text = "悬浮歌词",
                    style = TextStyle(color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp),
                )
                Spacer(Modifier.weight(1f))
                PanelIcon(MiuixIcons.Close, "收起面板", callbacks?.onClosePanels ?: {})
            }
            LyricBlock(ui)
            Spacer(Modifier.size(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelIcon(MiuixIcons.Lock, "锁定（点击穿透）", callbacks?.onLock ?: {})
                PanelIcon(MiuixIcons.ChevronBackward, "上一首", callbacks?.onPrevious ?: {})
                PanelIcon(
                    icon = if (ui.playing) MiuixIcons.Pause else MiuixIcons.Play,
                    description = if (ui.playing) "暂停" else "播放",
                    onClick = callbacks?.onPlayPause ?: {},
                    filled = true,
                )
                PanelIcon(MiuixIcons.ChevronForward, "下一首", callbacks?.onNext ?: {})
                PanelIcon(MiuixIcons.Settings, "歌词设置", callbacks?.onOpenSettings ?: {})
            }
        }
    }

    @Composable
    private fun SettingsPanel(ui: Ui, callbacks: Callbacks?) {
        PanelContainer(ui, callbacks) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelIcon(MiuixIcons.Back, "返回", callbacks?.onBack ?: {})
                BasicText(
                    text = "歌词设置",
                    style = TextStyle(color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp),
                )
            }
            LyricBlock(ui)
            Spacer(Modifier.size(8.dp))

            BasicText(
                text = "当前行颜色",
                style = TextStyle(color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp),
            )
            Row(
                modifier = Modifier.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PRESETS.forEach { hex ->
                    Swatch(
                        color = Color(hexToColor(hex)),
                        selected = (ui.accent.toInt() and 0xFFFFFF) == (hexToColor(hex) and 0xFFFFFF),
                        onClick = { callbacks?.onPickColor?.invoke(hex) },
                    )
                }
                SmallButton("自定义…") { callbacks?.onOpenColorPicker?.invoke() }
            }

            SettingRow("字号", "${ui.fontSize}sp") {}
            FontSizeBar(ui.fontSize) { callbacks?.onFontSize?.invoke(it) }
            SettingRow("显示行数", lineLabel(ui.lines)) {
                for (count in 1..3) {
                    SmallButton(count.toString(), selected = ui.lines == count) {
                        callbacks?.onLines?.invoke(count)
                    }
                }
            }
            SettingRow("副行文本", secondaryLabel(ui.secondaryMode)) {
                SmallButton("翻译", selected = ui.secondaryMode == "Translation") {
                    callbacks?.onSecondary?.invoke("Translation")
                }
                SmallButton("音译", selected = ui.secondaryMode == "Romanization") {
                    callbacks?.onSecondary?.invoke("Romanization")
                }
                SmallButton("关", selected = ui.secondaryMode == "None") {
                    callbacks?.onSecondary?.invoke("None")
                }
            }
        }
    }

    @Composable
    private fun PanelContainer(ui: Ui, callbacks: Callbacks?, content: @Composable () -> Unit) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.Black.copy(alpha = 0.80f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragEnd = { callbacks?.onDragEnd?.invoke() },
                            onDragCancel = { callbacks?.onDragEnd?.invoke() },
                        ) { change, drag ->
                            change.consume()
                            callbacks?.onDrag?.invoke(drag.y)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .size(width = 34.dp, height = 3.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f)),
                )
            }
            Spacer(Modifier.size(6.dp))
            content()
            }
        }
    }

    @Composable
    private fun LyricBlock(ui: Ui) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ScrollingLyric(ui, ui.current, Color(ui.accent), ui.fontSize)
            if (!ui.secondary.isNullOrBlank()) {
                OutlinedLyric(ui.secondary, Color.White, (ui.fontSize * 0.62f).toInt())
            }
            if (ui.next.isNotBlank()) {
                OutlinedLyric(ui.next, Color.White.copy(alpha = 0.9f), (ui.fontSize * 0.72f).toInt())
            }
            if (ui.next2.isNotBlank()) {
                OutlinedLyric(ui.next2, Color.White.copy(alpha = 0.72f), (ui.fontSize * 0.62f).toInt())
            }
        }
    }

    /**
     * Current line: the scroll position is driven by the line's own time window
     * inside Compose (`withFrameNanos`), so the SystemUI service only pushes once
     * per line/state change instead of every 200 ms.
     */
    @Composable
    private fun ScrollingLyric(ui: Ui, text: String, color: Color, fontSize: Int) {
        if (text.isBlank()) return
        if (ui.lineEndMs <= ui.lineStartMs) {
            OutlinedLyric(text, color, fontSize)
            return
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().clipToBounds()) {
            val density = LocalDensity.current
            val viewport = with(density) { constraints.maxWidth.toDp() }
            val scroll = rememberScrollState()
            val targetAt = { posMs: Long ->
                val progress = ScrollTiming.progress(posMs, ui.lineStartMs, ui.lineEndMs)
                (scroll.maxValue * progress.coerceIn(0f, 1f)).roundToInt()
            }
            if (ui.playing) {
                LaunchedEffect(ui.current, ui.lineStartMs, ui.lineEndMs, scroll.maxValue, ui.positionMs) {
                    var baseNanos = 0L
                    while (true) {
                        val frame = withFrameNanos { it }
                        if (baseNanos == 0L) baseNanos = frame
                        val elapsedMs = (frame - baseNanos) / 1_000_000L
                        val pos = ui.positionMs + (elapsedMs * ui.speed).toLong()
                        val target = targetAt(pos)
                        if (scroll.value != target) scroll.scrollTo(target)
                        if (ScrollTiming.progress(pos, ui.lineStartMs, ui.lineEndMs) >= 1f) break
                    }
                }
            } else {
                LaunchedEffect(ui.current, ui.lineStartMs, ui.lineEndMs, scroll.maxValue, ui.positionMs) {
                    scroll.scrollTo(targetAt(ui.positionMs))
                }
            }
            Box(modifier = Modifier.fillMaxWidth().horizontalScroll(scroll)) {
                Box(
                    modifier = Modifier.widthIn(min = viewport),
                    contentAlignment = Alignment.Center,
                ) {
                    LyricPair(text, color, fontSize)
                }
            }
        }
    }

    @Composable
    private fun OutlinedLyric(
        text: String,
        color: Color,
        fontSize: Int,
    ) {
        if (text.isBlank()) return
        Box(
            modifier = Modifier.fillMaxWidth().clipToBounds(),
            contentAlignment = Alignment.Center,
        ) {
            LyricPair(text, color, fontSize)
        }
    }

    /** Stroke under the fill, both on a single line so long lyrics can scroll. */
    @Composable
    private fun LyricPair(text: String, color: Color, fontSize: Int) {
        Box {
            BasicText(
                text = text,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(
                    color = Color.Black.copy(alpha = 0.55f),
                    fontSize = fontSize.sp,
                    fontWeight = FontWeight.SemiBold,
                    drawStyle = Stroke(width = fontSize * 0.16f),
                ),
            )
            BasicText(
                text = text,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(
                    color = color,
                    fontSize = fontSize.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
        }
    }

    @Composable
    private fun PanelIcon(
        icon: ImageVector,
        description: String,
        onClick: () -> Unit,
        filled: Boolean = false,
    ) {
        Box(
            modifier = Modifier
                .size(if (filled) 42.dp else 38.dp)
                .clip(CircleShape)
                .then(if (filled) Modifier.background(Color.White.copy(alpha = 0.16f)) else Modifier)
                .clickable { onClick() },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = rememberVectorPainter(icon),
                contentDescription = description,
                modifier = Modifier.size(if (filled) 22.dp else 19.dp),
                colorFilter = ColorFilter.tint(Color.White),
            )
        }
    }

    @Composable
    private fun Swatch(color: Color, selected: Boolean, onClick: () -> Unit) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(color)
                .clickable { onClick() },
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
            }
        }
    }

    @Composable
    private fun SettingRow(label: String, value: String, actions: @Composable () -> Unit) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(text = label, style = TextStyle(color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp))
            Spacer(Modifier.weight(1f))
            actions()
        }
    }

    @Composable
    private fun SmallButton(label: String, selected: Boolean = false, onClick: () -> Unit) {
        Box(
            modifier = Modifier
                .padding(start = 6.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
                .clickable { onClick() }
                .padding(horizontal = 9.dp, vertical = 4.dp),
        ) {
            BasicText(
                text = label,
                style = TextStyle(color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp),
            )
        }
    }

    private fun dragAndTapModifier(callbacks: Callbacks?): Modifier =
        Modifier
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = { callbacks?.onDragEnd?.invoke() },
                    onDragCancel = { callbacks?.onDragEnd?.invoke() },
                ) { change, drag ->
                    change.consume()
                    callbacks?.onDrag?.invoke(drag.y)
                }
            }
            .pointerInput(Unit) { detectTapGestures { callbacks?.onTap?.invoke() } }

    @Composable
    private fun ColorPickerPanel(ui: Ui, callbacks: Callbacks?) {
        var draft by remember { mutableStateOf(Color(ui.accent)) }
        PanelContainer(ui, callbacks) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelIcon(MiuixIcons.Back, "返回", callbacks?.onBack ?: {})
                BasicText(
                    text = "自定义颜色",
                    style = TextStyle(color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp),
                )
            }
            ColorPicker(
                color = draft,
                onColorChanged = { draft = it },
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                SmallButton("取消") { callbacks?.onBack?.invoke() }
                SmallButton("确定", selected = true) {
                    val argb = draft.toArgb() and 0xFFFFFF
                    callbacks?.onPickCustomColor?.invoke(String.format("#%06X", argb))
                }
            }
        }
    }

    @Composable
    private fun FontSizeBar(value: Int, onValueChange: (Int) -> Unit) {
        val density = LocalDensity.current
        var widthPx by remember { mutableStateOf(1f) }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(Unit) {
                    detectTapGestures { offset -> onValueChange(sizeFor(offset.x, widthPx)) }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        onValueChange(sizeFor(change.position.x, widthPx))
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.18f)),
            )
            val fraction = ((value - MIN_FONT) / (MAX_FONT - MIN_FONT).toFloat()).coerceIn(0f, 1f)
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.75f)),
                )
            }
            Box(
                modifier = Modifier
                    .offset(x = with(density) { (widthPx * fraction).toDp() } - 7.dp)
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }

    private const val MIN_FONT = 12
    private const val MAX_FONT = 32

    private fun sizeFor(x: Float, width: Float): Int {
        val fraction = (x / width).coerceIn(0f, 1f)
        return (MIN_FONT + fraction * (MAX_FONT - MIN_FONT)).roundToInt()
    }

    private val PRESETS = listOf("#39B4E8", "#E05252", "#52C57A", "#C9A84C", "#7B5CC7")

    private fun hexToColor(hex: String): Int =
        runCatching { android.graphics.Color.parseColor(hex) }.getOrDefault(0xFF39B4E8.toInt())

    private fun lineLabel(lines: Int): String = when (lines) {
        1 -> "单行"
        3 -> "三行"
        else -> "双行"
    }

    private fun secondaryLabel(mode: String): String = when (mode) {
        "Romanization" -> "音译"
        "None" -> "关"
        else -> "翻译"
    }
}
