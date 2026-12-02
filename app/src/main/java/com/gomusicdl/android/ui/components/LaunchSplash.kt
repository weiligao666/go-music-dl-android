package com.gomusicdl.android.ui.components

import android.animation.ValueAnimator
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.gomusicdl.android.R
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.withTimeoutOrNull

private const val SPLASH_MS = 1700
private const val MAX_SPLASH_MS = 2300L

@Composable
fun LaunchSplash(
    onFinished: () -> Unit,
    @DrawableRes artwork: Int = R.drawable.splash_art,
) {
    val progress = remember { Animatable(0f) }
    val finish = rememberUpdatedState(onFinished)
    LaunchedEffect(Unit) {
        // Honor the system's disabled animation setting; a stalled/scaled clock cannot delay entry indefinitely.
        if (ValueAnimator.areAnimatorsEnabled()) {
            withTimeoutOrNull(MAX_SPLASH_MS) {
                progress.animateTo(1f, tween(durationMillis = SPLASH_MS, easing = LinearEasing))
            }
        }
        finish.value()
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - easedWindow(progress.value, 0.84f, 1f) }
            .background(
                Brush.verticalGradient(
                    0f to Color(0xFFF3FFF9),
                    0.47f to Color(0xFFF8FBFF),
                    1f to Color(0xFFEDE5FD),
                )
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (maxWidth <= 0.dp || maxHeight <= 0.dp) return@BoxWithConstraints

        // Fit the square, side notes and label together, including in short landscape windows.
        val cardSide = minOf(maxWidth * 0.62f, maxHeight * 0.64f, 300.dp)
        val stageWidth = minOf(maxWidth * 0.96f, cardSide * 1.55f)
        val titleSize = with(LocalDensity.current) {
            minOf(40.sp.toDp(), stageWidth * 0.16f, maxHeight * 0.19f).toSp()
        }
        val cardShape = RoundedCornerShape(percent = 12)

        Column(
            modifier = Modifier.width(stageWidth),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().height(cardSide),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawNotes(progress.value)
                }
                Image(
                    painter = painterResource(artwork),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(cardSide)
                        .graphicsLayer {
                            val p = progress.value
                            val appear = easedWindow(p, 0f, 0.24f)
                            val floatUp = sin(PI * easedWindow(p, 0.05f, 0.91f)).toFloat()
                            alpha = 0.55f + 0.45f * appear
                            scaleX = 0.993f + 0.007f * appear
                            scaleY = scaleX
                            translationY = 2.dp.toPx() * (1f - appear) - 4.dp.toPx() * floatUp
                        }
                        .shadow(
                            elevation = 7.dp,
                            shape = cardShape,
                            clip = true,
                            ambientColor = Color(0xFFB8A4E4),
                            spotColor = Color(0xFFB4A1D9),
                        )
                        .background(
                            Brush.verticalGradient(listOf(Color(0xFFD9F8EB), Color(0xFFEDFFF6)))
                        ),
                )
            }
            Spacer(Modifier.height(minOf(20.dp, cardSide * 0.085f)))
            Text(
                text = "Go Music",
                color = Color(0xFF403371),
                modifier = Modifier.graphicsLayer {
                    alpha = 0.30f + 0.70f * easedWindow(progress.value, 0.04f, 0.29f)
                },
                fontSize = titleSize,
                lineHeight = titleSize * 1.16f,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.02.em,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private fun easedWindow(p: Float, from: Float, to: Float): Float {
    val t = ((p - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private data class SplashNote(
    val x: Float,
    val y: Float,
    val scale: Float,
    val tilt: Float,
    val start: Float,
    val paired: Boolean = false,
)

private val SPLASH_NOTES = listOf(
    SplashNote(x = 0.082f, y = 0.40f, scale = 0.085f, tilt = -14f, start = 0.04f),
    SplashNote(x = 0.104f, y = 0.72f, scale = 0.051f, tilt = 11f, start = 0.18f),
    SplashNote(x = 0.915f, y = 0.57f, scale = 0.088f, tilt = 13f, start = 0.12f, paired = true),
    SplashNote(x = 0.902f, y = 0.27f, scale = 0.051f, tilt = -9f, start = 0.24f),
)

private fun DrawScope.drawNotes(p: Float) {
    val lavender = Color(0xFFA994E8)
    for (note in SPLASH_NOTES) {
        val drift = easedWindow(p, note.start, 0.94f)
        val glow = sin(PI * drift).toFloat()
        val center = Offset(note.x * size.width, (note.y - 0.024f * drift) * size.height)
        val unit = note.scale * size.height
        val haloRadius = unit * 0.95f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(lavender.copy(alpha = 0.12f + 0.11f * glow), Color.Transparent),
                center = center,
                radius = haloRadius,
            ),
            radius = haloRadius,
            center = center,
        )
        rotate(note.tilt, pivot = center) {
            drawNote(center, unit, lavender.copy(alpha = 0.24f + 0.23f * glow), note.paired)
        }
    }
}

private fun DrawScope.drawNote(center: Offset, unit: Float, tint: Color, paired: Boolean) {
    val leftX = center.x + (if (paired) -0.10f else 0.17f) * unit
    val rightX = center.x + 0.48f * unit
    val top = center.y - 0.40f * unit
    val bottom = center.y + 0.34f * unit
    val weight = 0.095f * unit

    fun stem(x: Float, y: Float) {
        drawLine(tint, Offset(x, top), Offset(x, y), strokeWidth = weight, cap = StrokeCap.Round)
        drawOval(tint, topLeft = Offset(x - 0.38f * unit, y - 0.095f * unit), size = Size(0.42f * unit, 0.24f * unit))
    }

    stem(leftX, bottom)
    if (paired) {
        stem(rightX, bottom - 0.14f * unit)
        drawLine(tint, Offset(leftX, top), Offset(rightX, top), strokeWidth = weight * 1.5f, cap = StrokeCap.Round)
    } else {
        val flag = Path().apply {
            moveTo(leftX, top)
            cubicTo(
                leftX + 0.05f * unit, top + 0.19f * unit,
                leftX + 0.38f * unit, top + 0.14f * unit,
                leftX + 0.30f * unit, top + 0.42f * unit,
            )
        }
        drawPath(flag, tint, style = Stroke(width = weight, cap = StrokeCap.Round))
    }
}
