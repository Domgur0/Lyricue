package com.domgur0.lyricue.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Music
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Album artwork with a squircle clip and a calm placeholder while it loads. */
@Composable
fun Artwork(
    bitmap: Bitmap?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val shapeModifier = modifier
        .size(size)
        .squircleClip(cornerRadius = size * 0.24f)

    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "专辑封面",
            contentScale = ContentScale.Crop,
            modifier = shapeModifier,
        )
    } else {
        Box(
            modifier = shapeModifier.background(MiuixTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MiuixIcons.Music,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.size(size * 0.4f),
            )
        }
    }
}

/** Small rounded label describing where the track is coming from. */
@Composable
fun SourcePill(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(MiuixTheme.colorScheme.primaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onPrimaryContainer,
        )
    }
}

/** Horizontal row of lyric colour options used by the overlay settings. */
@Composable
fun ColorSwatchRow(
    options: List<Long>,
    selected: Long,
    onSelect: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { argb ->
            val color = Color(argb.toInt())
            val isSelected = argb == selected
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(color)
                    .then(
                        if (isSelected) {
                            Modifier.background(
                                color = MiuixTheme.colorScheme.onBackground.copy(alpha = 0.18f),
                                shape = CircleShape,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(color)
                    .clickable { onSelect(argb) },
            ) {
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .align(Alignment.Center),
                    )
                }
            }
        }
    }
}

/** A section of settings: label + grouped card (SmallTitle + Card in Miuix terms). */
@Composable
fun SectionSpacer() {
    Spacer(Modifier.height(12.dp))
}

@Composable
fun RowSpacer(width: Dp = 8.dp) {
    Spacer(Modifier.width(width))
}

@Composable
fun ColumnSpacer(height: Dp = 8.dp) {
    Spacer(Modifier.height(height))
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    )
}

/** Fades the top and bottom edges of a scrolling list into the page background. */
fun Modifier.fadeEdges(color: Color, heightFraction: Float = 0.10f): Modifier = this.drawWithContent {
    drawContent()
    val fadeHeight = size.height * heightFraction
    if (fadeHeight <= 0f) return@drawWithContent

    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(color, color.copy(alpha = 0f)),
            startY = 0f,
            endY = fadeHeight,
        ),
        size = Size(size.width, fadeHeight),
    )
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(color.copy(alpha = 0f), color),
            startY = size.height - fadeHeight,
            endY = size.height,
        ),
        topLeft = Offset(0f, size.height - fadeHeight),
        size = Size(size.width, fadeHeight),
    )
}

/** Centered empty / error state with one optional action. */
@Composable
fun CenteredMessage(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onBackground.copy(alpha = 0.35f),
                modifier = Modifier.size(46.dp),
            )
            Spacer(Modifier.height(14.dp))
        }
        Text(
            text = title,
            style = MiuixTheme.textStyles.title4,
            color = MiuixTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (action != null) {
            Spacer(Modifier.height(18.dp))
            action()
        }
    }
}
