package com.gomusicdl.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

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
        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
        leadingIcon = if (selected) {
            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
        } else {
            null
        },
        shape = RoundedCornerShape(50),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.surfaceContainerLow,
            labelColor = colors.onSurfaceVariant,
            selectedContainerColor = colors.primaryContainer,
            selectedLabelColor = colors.onPrimaryContainer,
            selectedLeadingIconColor = colors.onPrimaryContainer,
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
    val itemShape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainer)
            .height(IntrinsicSize.Min)
            .selectableGroup()
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { option ->
            val active = selected == option
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 48.dp)
                    .clip(itemShape)
                    .background(if (active) colors.primaryContainer else Color.Transparent)
                    .selectable(selected = active, role = Role.Tab, onClick = { onSelect(option) })
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
internal fun DiscoverHero(
    subtitle: String,
    modifier: Modifier = Modifier,
    brandName: String = "Go Music",
) {
    val colors = MaterialTheme.colorScheme
    val brandTag = "${brandName.trim().ifBlank { "Go Music" }.uppercase(java.util.Locale.ROOT)}  /  DISCOVER"
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.horizontalGradient(listOf(colors.primaryContainer, colors.tertiaryContainer)))
            .padding(start = 18.dp, top = 12.dp, end = 10.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = brandTag,
                color = colors.onPrimaryContainer,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "发现音乐",
                color = colors.onPrimaryContainer,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            Text(subtitle, color = colors.onPrimaryContainer, style = MaterialTheme.typography.bodySmall)
        }
        Canvas(Modifier.size(86.dp)) {
            val unit = size.minDimension
            val recordCenter = Offset(unit * .52f, unit * .51f)
            drawCircle(colors.primary.copy(alpha = .15f), unit * .48f, recordCenter)
            drawCircle(
                brush = Brush.linearGradient(listOf(colors.onPrimaryContainer, colors.primary)),
                radius = unit * .37f,
                center = recordCenter,
            )
            for (groove in listOf(.21f, .26f, .31f)) {
                drawCircle(
                    color = colors.primaryContainer.copy(alpha = .42f),
                    radius = unit * groove,
                    center = recordCenter,
                    style = Stroke(width = unit * .009f),
                )
            }
            drawCircle(colors.tertiaryContainer, unit * .13f, recordCenter)
            drawCircle(colors.onTertiaryContainer, unit * .024f, recordCenter)
            val glint = Offset(unit * .87f, unit * .20f)
            drawLine(colors.onPrimaryContainer, glint - Offset(unit * .052f, 0f), glint + Offset(unit * .052f, 0f), cap = StrokeCap.Round, strokeWidth = unit * .018f)
            drawLine(colors.onPrimaryContainer, glint - Offset(0f, unit * .052f), glint + Offset(0f, unit * .052f), cap = StrokeCap.Round, strokeWidth = unit * .018f)
            drawCircle(colors.onPrimaryContainer.copy(alpha = .55f), unit * .024f, Offset(unit * .12f, unit * .76f))
        }
    }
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
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ListeningMascot()
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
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

@Composable
private fun ListeningMascot() {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.size(146.dp, 106.dp)) {
        val unit = size.height
        val origin = (size.width - unit) / 2f
        fun point(x: Float, y: Float) = Offset(origin + x * unit, y * unit)
        fun bounds(width: Float, height: Float) = Size(width * unit, height * unit)

        drawCircle(
            brush = Brush.radialGradient(
                listOf(colors.primaryContainer, colors.primaryContainer.copy(alpha = 0f)),
                center = point(.50f, .53f),
                radius = unit * .58f,
            ),
            radius = unit * .58f,
            center = point(.50f, .53f),
        )
        drawOval(colors.primary.copy(alpha = .16f), point(.20f, .83f), bounds(.60f, .10f))
        drawCircle(colors.primary, unit * .305f, point(.50f, .54f))
        drawCircle(colors.primaryContainer, unit * .258f, point(.50f, .54f))
        drawArc(
            color = colors.onPrimaryContainer,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = point(.15f, .14f),
            size = bounds(.70f, .64f),
            style = Stroke(width = unit * .052f, cap = StrokeCap.Round),
        )
        for (x in listOf(.11f, .77f)) {
            drawRoundRect(
                color = colors.onPrimaryContainer,
                topLeft = point(x, .44f),
                size = bounds(.12f, .23f),
                cornerRadius = CornerRadius(unit * .055f),
            )
        }
        val face = colors.onPrimaryContainer
        drawCircle(face, unit * .023f, point(.41f, .53f))
        drawCircle(face, unit * .023f, point(.59f, .53f))
        drawArc(
            color = face,
            startAngle = 18f,
            sweepAngle = 144f,
            useCenter = false,
            topLeft = point(.445f, .555f),
            size = bounds(.11f, .095f),
            style = Stroke(width = unit * .015f, cap = StrokeCap.Round),
        )
        drawCircle(colors.tertiary, unit * .025f, point(.34f, .60f))
        drawCircle(colors.tertiary, unit * .025f, point(.66f, .60f))
        drawCircle(colors.tertiary, unit * .034f, point(1f, .28f))
        drawLine(colors.tertiary, point(1.025f, .28f), point(1.025f, .105f), strokeWidth = unit * .019f, cap = StrokeCap.Round)
        drawLine(colors.tertiary, point(1.025f, .105f), point(1.095f, .135f), strokeWidth = unit * .019f, cap = StrokeCap.Round)
        drawCircle(colors.primary, unit * .028f, point(-.016f, .40f))
        drawCircle(colors.primary.copy(alpha = .62f), unit * .015f, point(-.075f, .29f))
    }
}
