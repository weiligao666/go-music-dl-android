package com.gomusicdl.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gomusicdl.android.ui.theme.Pace

/** A short, forward-leaning waveform. Decorative: the adjacent text provides the heading. */
@Composable
internal fun PaceMark(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Canvas(modifier.size(28.dp, 24.dp)) {
        val unit = size.height
        rotate(15f) {
            for (i in 0..3) {
                val x = size.width * (0.14f + i * 0.24f)
                val half = unit * when (i) { 0 -> .12f; 1 -> .36f; 2 -> .24f; else -> .07f }
                drawLine(color, Offset(x, center.y - half), Offset(x, center.y + half), unit * .17f, StrokeCap.Round)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PaceHeader(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    // Wrap the action as a unit rather than breaking the last character off a heading.
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).align(Alignment.CenterVertically),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (onBack != null) 4.dp else 10.dp),
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
            } else {
                PaceMark()
            }
            Text(
                text = title,
                style = if (trailing != null && LocalDensity.current.fontScale > 1.25f) {
                    MaterialTheme.typography.titleLarge
                } else MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
        }
        if (trailing != null) Box(Modifier.align(Alignment.CenterVertically)) { trailing() }
    }
}

@Composable
internal fun BrowseChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        leadingIcon = if (selected) {
            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
        } else null,
        shape = CircleShape,
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = colors.outlineVariant,
            selectedBorderColor = Color.Transparent,
        ),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surface,
            labelColor = colors.onSurfaceVariant,
            selectedContainerColor = colors.primary,
            selectedLabelColor = colors.onPrimary,
            selectedLeadingIconColor = colors.onPrimary,
        ),
    )
}

@Composable
internal fun <T> BrowseTabs(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
    ) {
        options.forEach { option ->
            val active = selected == option
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.small)
                    .selectable(selected = active, role = Role.Tab, onClick = { onSelect(option) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) colors.primary else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                )
                if (active) {
                    Spacer(Modifier.align(Alignment.BottomCenter).size(28.dp, 4.dp).background(colors.primary, CircleShape))
                }
            }
        }
    }
}

/** A small cutaway of an athletics track. The solid left field keeps text clear of the lanes. */
@Composable
internal fun TrackPanel(
    eyebrow: String,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionIcon: ImageVector? = null,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(Brush.linearGradient(listOf(Pace.Ink, Pace.Track)))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick) else Modifier),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val radius = minOf(size.width * .20f, size.height * .65f)
            val hub = Offset(size.width - radius * .52f, size.height * .53f)
            rotate(-32f, hub) {
                repeat(6) { i ->
                    val r = radius * (.59f + .105f * i)
                    val start = hub - Offset(r, r)
                    val laneColor = if (i == 3) Pace.Ice else Pace.Frost.copy(alpha = .18f + .04f * i)
                    val line = if (i == 3) 2.dp.toPx() else 1.dp.toPx()
                    drawArc(laneColor, 90f, 180f, false, start, Size(r * 2, r * 2), style = Stroke(line))
                    for (dy in listOf(-r, r)) {
                        drawLine(laneColor, hub + Offset(0f, dy), hub + Offset(size.width, dy), line)
                    }
                }
                drawCircle(Pace.Volt, 4.dp.toPx(), hub - Offset(radius * .905f, 0f))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 16.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = eyebrow,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = Pace.Volt,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    modifier = Modifier.semantics { heading() },
                )
                Text(subtitle, color = Pace.Frost, style = MaterialTheme.typography.bodySmall)
            }
            Box(Modifier.width(94.dp), contentAlignment = Alignment.CenterEnd) {
                if (actionIcon != null) {
                    Icon(
                        imageVector = actionIcon,
                        contentDescription = null,
                        tint = Pace.Ink,
                        modifier = Modifier.size(52.dp).background(Pace.Volt, CircleShape).padding(10.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun DiscoverHero(
    subtitle: String,
    modifier: Modifier = Modifier,
    brandName: String = "Go Music",
    onSearch: (() -> Unit)? = null,
) {
    TrackPanel(
        eyebrow = brandName.trim().ifBlank { "Go Music" },
        title = "发现音乐",
        subtitle = subtitle,
        modifier = modifier,
        actionIcon = if (onSearch != null) Icons.Default.Search else null,
        onClickLabel = if (onSearch != null) "搜索音乐" else null,
        onClick = onSearch,
    )
}

@Composable
internal fun MusicBrowseEmpty(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier.size(88.dp).background(colors.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Headphones, contentDescription = null, tint = colors.primary, modifier = Modifier.size(64.dp))
            PaceMark(Modifier.padding(top = 10.dp).size(22.dp, 18.dp), color = colors.onPrimaryContainer)
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        if (message.isNotBlank()) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        action?.invoke()
    }
}
