package com.domgur0.lyricue.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.domgur0.lyricue.core.PlayerHub
import com.domgur0.lyricue.data.model.LyricLine
import com.domgur0.lyricue.data.model.PlaybackSourceKind
import com.domgur0.lyricue.ui.components.Artwork
import com.domgur0.lyricue.ui.components.CenteredMessage
import com.domgur0.lyricue.ui.components.SourcePill
import com.domgur0.lyricue.ui.components.fadeEdges
import com.domgur0.lyricue.ui.components.formatTime
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Music
import top.yukonga.miuix.kmp.icon.extended.Pause
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The main screen: a now-playing card on top and the synced lyrics below.
 * The active line grows and takes the primary colour; everything else fades out by
 * distance so the eye always lands on the current line.
 */
@Composable
fun LyricsScreen(
    fontSize: Int,
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit,
    onRetryLyrics: () -> Unit,
) {
    val state by PlayerHub.state.collectAsState()
    Column(modifier = modifier.fillMaxSize()) {
        val track = state.track
        if (track != null) {
            NowPlayingCard(
                state = state,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                track == null -> Unit

                state.isLoadingLyrics -> LoadingLyrics(
                    label = state.trackLabel(),
                    modifier = Modifier.align(Alignment.Center),
                )

                state.lyrics.isEmpty -> CenteredMessage(
                    title = state.trackLabel(),
                    message = "",
                    icon = MiuixIcons.Music,
                    modifier = Modifier.align(Alignment.Center),
                    action = {
                        TextButton(text = "重新获取", onClick = onRetryLyrics)
                    },
                )

                else -> LyricList(
                    lines = state.lyrics.lines,
                    activeIndex = state.activeLineIndex,
                    fontSize = fontSize,
                    onSeek = { position ->
                        if (state.track?.source != PlaybackSourceKind.MediaSession) {
                            PlayerHub.seekTo(position)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun LoadingLyrics(label: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(14.dp))
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun NowPlayingCard(state: PlayerHub.State, modifier: Modifier = Modifier) {
    val track = state.track ?: return
    val fraction = if (track.durationMs > 0) {
        (state.positionMs.toFloat() / track.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val canControl = track.source != PlaybackSourceKind.MediaSession

    Card(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(bitmap = state.artwork, size = 78.dp)
                Spacer(Modifier.size(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title.ifBlank { "未知曲目" },
                        style = MiuixTheme.textStyles.title3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = track.artist.ifBlank { "未知歌手" },
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SourcePill(
                            text = when (track.source) {
                                PlaybackSourceKind.Spotify -> "Spotify"
                                PlaybackSourceKind.MediaSession -> "系统媒体"
                                PlaybackSourceKind.Lsp -> "LSP"
                            },
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = "${formatTime(state.positionMs)} / ${formatTime(track.durationMs)}",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // The position updates every 180 ms; the tween hides those steps so the
            // bar glides instead of ticking.
            val animatedFraction by animateFloatAsState(
                targetValue = fraction,
                animationSpec = tween(240, easing = LinearEasing),
                label = "progress",
            )
            LinearProgressIndicator(
                progress = animatedFraction,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { if (canControl) PlayerHub.previous() },
                    enabled = canControl,
                ) {
                    Icon(
                        imageVector = MiuixIcons.ChevronBackward,
                        contentDescription = "上一首",
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.size(6.dp))
                IconButton(
                    onClick = { if (canControl) PlayerHub.togglePlayback() },
                    enabled = canControl,
                    backgroundColor = MiuixTheme.colorScheme.primary,
                ) {
                    Icon(
                        imageVector = if (track.isPlaying) MiuixIcons.Pause else MiuixIcons.Play,
                        contentDescription = if (track.isPlaying) "暂停" else "播放",
                        tint = MiuixTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.size(6.dp))
                IconButton(
                    onClick = { if (canControl) PlayerHub.next() },
                    enabled = canControl,
                ) {
                    Icon(
                        imageVector = MiuixIcons.ChevronForward,
                        contentDescription = "下一首",
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (state.overlayRunning) {
                    Text(
                        text = "悬浮歌词运行中",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.primary,
                    )
                } else if (!track.isPlaying) {
                    Text(
                        text = "已暂停",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricList(
    lines: List<LyricLine>,
    activeIndex: Int,
    fontSize: Int,
    onSeek: (Long) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val listState = rememberLazyListState()
        val centerPadding = ((maxHeight - 84.dp) / 2).coerceAtLeast(0.dp)

        LaunchedEffect(activeIndex, lines) {
            if (activeIndex >= 0 && activeIndex < lines.size) {
                listState.animateScrollToItem(activeIndex)
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().fadeEdges(MiuixTheme.colorScheme.surface),
            contentPadding = PaddingValues(top = centerPadding, bottom = centerPadding),
        ) {
            itemsIndexed(lines) { index, line ->
                LyricRow(
                    line = line,
                    isActive = index == activeIndex,
                    distance = kotlin.math.abs(index - activeIndex),
                    fontSize = fontSize,
                    onClick = { onSeek(line.timeMs) },
                )
            }
        }
    }
}

@Composable
private fun LyricRow(
    line: LyricLine,
    isActive: Boolean,
    distance: Int,
    fontSize: Int,
    onClick: () -> Unit,
) {
    val alphaTarget = when {
        isActive -> 1f
        distance == 1 -> 0.58f
        distance == 2 -> 0.38f
        else -> 0.24f
    }
    val alpha by animateFloatAsState(alphaTarget, tween(220))
    val size by animateFloatAsState(if (isActive) fontSize + 7f else fontSize.toFloat(), tween(220))

    val color = if (isActive) {
        MiuixTheme.colorScheme.primary
    } else {
        MiuixTheme.colorScheme.onBackground
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = line.text,
            fontSize = size.sp,
            lineHeight = (size * 1.32f).sp,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
            color = color.copy(alpha = alpha),
            textAlign = TextAlign.Center,
        )
        val translation = line.translation
        if (!translation.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = translation,
                fontSize = (fontSize - 3).sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = alpha * 0.9f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun DividerLine() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MiuixTheme.colorScheme.dividerLine),
    )
}

private fun PlayerHub.State.trackLabel(): String {
    val current = track ?: return "未在播放"
    return if (current.artist.isBlank()) current.title else "${current.title} - ${current.artist}"
}
