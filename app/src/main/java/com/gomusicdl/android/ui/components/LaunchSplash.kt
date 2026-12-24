package com.gomusicdl.android.ui.components

import android.animation.ValueAnimator
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.gomusicdl.android.R
import com.gomusicdl.android.data.AppAppearanceManager
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.SplashCoverMode
import com.gomusicdl.android.ui.theme.splashBottom
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private const val SONIC_SPLASH_DURATION_MS = 1150
private const val SONIC_REDUCED_HOLD_MS = 520L
private const val PRESET_WEBP_PLAY_TIMEOUT_MS = 1050L
private const val CUSTOM_ANIM_PLAY_TIMEOUT_MS = 2000L
private const val FINAL_HOLD_MS = 100L
private const val STATIC_CUSTOM_HOLD_MS = 850L
private const val FADE_OUT_MS = 180
private const val FALLBACK_HOLD_MS = 650L
private const val MAX_PRESET_SPLASH_MS = 1500L
private const val MAX_CUSTOM_SPLASH_MS = 2500L

private data class SonicWaveBar(
    val lx: Float,
    val ly: Float,
    val lengthRatio: Float,
    val delayMs: Float,
    val phaseRad: Float,
)

private val SONIC_WAVE_BARS = listOf(
    SonicWaveBar(lx = -2.35f, ly = 0.16f, lengthRatio = 2.17f, delayMs = 0f, phaseRad = 0.00f),
    SonicWaveBar(lx = -0.68f, ly = 0.06f, lengthRatio = 4.93f, delayMs = 48f, phaseRad = 0.90f),
    SonicWaveBar(lx = 0.94f, ly = -0.04f, lengthRatio = 3.52f, delayMs = 96f, phaseRad = 1.80f),
    SonicWaveBar(lx = 2.48f, ly = -0.13f, lengthRatio = 1.78f, delayMs = 144f, phaseRad = 2.70f),
)

private const val SONIC_TILT_DEG = 18.8f
private val SonicBlueLight = Color(0xFF093EE5)
private val SonicBlueDark = Color(0xFF2B64FF)

private fun easeOutCubic(t: Float): Float {
    val u = 1f - t.coerceIn(0f, 1f)
    return 1f - u * u * u
}

private fun easeInOutQuad(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return if (c < 0.5f) 2f * c * c else 1f - (-2f * c + 2f) * (-2f * c + 2f) / 2f
}

private fun springOvershoot(t: Float): Float {
    if (t <= 0f) return 0f
    if (t >= 1f) return 1f
    val decay = exp(-5.6 * t.toDouble())
    val osc = cos(10.8 * t.toDouble())
    return (1.0 - decay * osc).toFloat()
}

@Composable
fun LaunchSplash(
    onFinished: () -> Unit,
    coverMode: SplashCoverMode = SplashCoverMode.WAVE,
    customSplashPath: String = "",
    appName: String = AppSettings.DEFAULT_APP_NAME,
    allowTapToSkip: Boolean = true,
) {
    val effectiveMode = remember(coverMode, customSplashPath) {
        AppAppearanceManager.resolveEffectiveSplashMode(coverMode, customSplashPath)
    }
    if (effectiveMode == SplashCoverMode.WAVE) {
        SonicPulseSplash(
            onFinished = onFinished,
            appName = appName,
            allowTapToSkip = allowTapToSkip,
        )
        return
    }

    val context = LocalContext.current
    val finish = rememberUpdatedState(onFinished)
    val presetRawRes = when (effectiveMode) {
        SplashCoverMode.BOY -> R.raw.go_music_splash_boy
        SplashCoverMode.GIRL, SplashCoverMode.CUSTOM, SplashCoverMode.WAVE -> R.raw.go_music_splash
    }

    val splashAlpha = remember(effectiveMode, customSplashPath) { Animatable(1f) }

    val decodedDrawable: Drawable? = remember(effectiveMode, customSplashPath, presetRawRes) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val customDecoded = if (effectiveMode == SplashCoverMode.CUSTOM) {
                runCatching {
                    val source = ImageDecoder.createSource(File(customSplashPath))
                    ImageDecoder.decodeDrawable(source).also { drawable ->
                        if (drawable is AnimatedImageDrawable) {
                            drawable.repeatCount = 0
                        }
                    }
                }.getOrNull()
            } else {
                null
            }
            customDecoded ?: runCatching {
                val source = ImageDecoder.createSource(context.resources, presetRawRes)
                ImageDecoder.decodeDrawable(source).also { drawable ->
                    if (drawable is AnimatedImageDrawable) {
                        drawable.repeatCount = 0
                    }
                }
            }.getOrNull()
        } else {
            null
        }
    }

    val fallbackBitmap = remember(effectiveMode, customSplashPath, presetRawRes, decodedDrawable) {
        if (decodedDrawable != null) {
            null
        } else {
            val customBmp = if (effectiveMode == SplashCoverMode.CUSTOM) {
                runCatching { BitmapFactory.decodeFile(customSplashPath)?.asImageBitmap() }.getOrNull()
            } else {
                null
            }
            customBmp ?: runCatching {
                context.resources.openRawResource(presetRawRes).use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    val isAnimated = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        decodedDrawable is AnimatedImageDrawable
    val isCustomPortrait = remember(effectiveMode, decodedDrawable, fallbackBitmap) {
        if (effectiveMode != SplashCoverMode.CUSTOM) {
            false
        } else if (decodedDrawable != null && decodedDrawable.intrinsicWidth > 0 && decodedDrawable.intrinsicHeight > 0) {
            decodedDrawable.intrinsicHeight > decodedDrawable.intrinsicWidth * 1.15f
        } else if (fallbackBitmap != null && fallbackBitmap.width > 0 && fallbackBitmap.height > 0) {
            fallbackBitmap.height > fallbackBitmap.width * 1.15f
        } else {
            false
        }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && decodedDrawable is AnimatedImageDrawable) {
        // AnimatedImageDrawable posts AnimationCallback dispatch to its handler and reads the
        // callback list when the runnable runs; unregistering in between throws an NPE inside
        // the framework. The splash only needs a bounded play time, so no callback is registered.
        DisposableEffect(decodedDrawable) {
            decodedDrawable.repeatCount = 0
            onDispose { runCatching { decodedDrawable.stop() } }
        }
    }

    LaunchedEffect(effectiveMode, customSplashPath) {
        val maxMs = if (effectiveMode == SplashCoverMode.CUSTOM) MAX_CUSTOM_SPLASH_MS else MAX_PRESET_SPLASH_MS
        val animTimeout = if (effectiveMode == SplashCoverMode.CUSTOM) CUSTOM_ANIM_PLAY_TIMEOUT_MS else PRESET_WEBP_PLAY_TIMEOUT_MS
        withTimeoutOrNull(maxMs) {
            when {
                isAnimated -> {
                    delay(animTimeout)
                    delay(FINAL_HOLD_MS)
                }
                effectiveMode == SplashCoverMode.CUSTOM -> {
                    delay(STATIC_CUSTOM_HOLD_MS)
                }
                else -> {
                    delay(FALLBACK_HOLD_MS)
                }
            }
            if (ValueAnimator.areAnimatorsEnabled()) {
                splashAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = FADE_OUT_MS, easing = LinearEasing),
                )
            }
        }
        finish.value()
    }

    val skipInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (allowTapToSkip) {
                    Modifier.clickable(
                        interactionSource = skipInteraction,
                        indication = null,
                        onClickLabel = "跳过开屏",
                        onClick = { finish.value() },
                    )
                } else {
                    Modifier
                }
            )
            .graphicsLayer { alpha = splashAlpha.value }
            .background(
                Brush.verticalGradient(
                    0f to MaterialTheme.colorScheme.background,
                    1f to MaterialTheme.colorScheme.splashBottom,
                )
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (decodedDrawable != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    ImageView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        scaleType = if (isCustomPortrait) {
                            ImageView.ScaleType.CENTER_CROP
                        } else {
                            ImageView.ScaleType.FIT_CENTER
                        }
                        setImageDrawable(decodedDrawable)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                            decodedDrawable is AnimatedImageDrawable
                        ) {
                            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                                override fun onViewAttachedToWindow(v: View) {
                                    v.post {
                                        if (v.isAttachedToWindow && !decodedDrawable.isRunning) {
                                            runCatching { decodedDrawable.start() }
                                        }
                                    }
                                }

                                override fun onViewDetachedFromWindow(v: View) {
                                    runCatching { decodedDrawable.stop() }
                                }
                            })
                        }
                    }
                },
            )
        } else if (fallbackBitmap != null) {
            Image(
                bitmap = fallbackBitmap,
                contentDescription = null,
                contentScale = if (isCustomPortrait) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Pure-vector 120fps Sonic Pulse splash animation matching the 4-bar 18.8° electric-blue launcher icon:
 * 1) 0..360ms   staggered dot pop -> tilted spring capsule stretch
 * 2) 330..780ms single-beat wave pulse + dual concentric acoustic ripples
 * 3) 620..960ms lock back to 1:1 launcher icon geometry + brand wordmark rise
 * 4) 960..1150ms gentle depth scale-out & fade-out into the player
 */
@Composable
private fun SonicPulseSplash(
    onFinished: () -> Unit,
    appName: String,
    allowTapToSkip: Boolean,
) {
    val finish = rememberUpdatedState(onFinished)
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.45f
    val animatorsEnabled = remember { ValueAnimator.areAnimatorsEnabled() }
    val timeMs = remember { Animatable(if (animatorsEnabled) 0f else 900f) }

    LaunchedEffect(animatorsEnabled) {
        if (animatorsEnabled) {
            withTimeoutOrNull(MAX_PRESET_SPLASH_MS) {
                timeMs.animateTo(
                    targetValue = SONIC_SPLASH_DURATION_MS.toFloat(),
                    animationSpec = tween(durationMillis = SONIC_SPLASH_DURATION_MS, easing = LinearEasing),
                )
            }
        } else {
            delay(SONIC_REDUCED_HOLD_MS)
        }
        finish.value()
    }

    val t = timeMs.value
    val exitProgress = ((t - 960f) / 190f).coerceIn(0f, 1f)
    val splashAlpha = 1f - easeInOutQuad(exitProgress)
    val exitScale = 1f + 0.065f * easeInOutQuad(exitProgress)

    val bgTop = if (isDark) Color(0xFF090D18) else Color(0xFFFFFFFF)
    val bgBottom = if (isDark) Color(0xFF0D1528) else Color(0xFFF6F9FF)
    val primaryBlue = if (isDark) SonicBlueDark else SonicBlueLight
    val titleColor = if (isDark) Color(0xFFF1F5FF) else Color(0xFF0F172A)
    val subColor = if (isDark) Color(0xFF93B4FF) else SonicBlueLight

    val textP = easeOutCubic(((t - 620f) / 280f).coerceIn(0f, 1f))
    val subP = easeOutCubic(((t - 700f) / 240f).coerceIn(0f, 1f))

    val skipInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (allowTapToSkip) {
                    Modifier.clickable(
                        interactionSource = skipInteraction,
                        indication = null,
                        onClickLabel = "跳过开屏",
                        onClick = { finish.value() },
                    )
                } else {
                    Modifier
                }
            )
            .graphicsLayer { alpha = splashAlpha }
            .background(Brush.verticalGradient(0f to bgTop, 1f to bgBottom)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height * 0.44f
            val barW = (minOf(size.width, size.height) * 0.056f).coerceIn(16.dp.toPx(), 24.dp.toPx())

            // Ambient radial glow behind the waveform
            val auraProgress = easeOutCubic((t / 420f).coerceIn(0f, 1f))
            val auraRadius = barW * (2.2f + 5.6f * auraProgress)
            val auraAlpha = (if (isDark) 0.24f else 0.075f) * auraProgress
            if (auraAlpha > 0.002f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(primaryBlue.copy(alpha = auraAlpha), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = auraRadius,
                    ),
                    radius = auraRadius,
                    center = Offset(cx, cy),
                )
            }

            // Concentric acoustic ripples
            val rippleSpecs = arrayOf(
                floatArrayOf(290f, 540f, barW * 7.2f, if (isDark) 0.30f else 0.16f, 1.8.dp.toPx()),
                floatArrayOf(410f, 520f, barW * 8.4f, if (isDark) 0.20f else 0.11f, 1.2.dp.toPx()),
            )
            for (rp in rippleSpecs) {
                val p = ((t - rp[0]) / rp[1]).coerceIn(0f, 1f)
                if (p > 0f && p < 1f) {
                    val r = barW * 1.6f + (rp[2] - barW * 1.6f) * easeOutCubic(p)
                    val a = rp[3] * (1f - p) * (1f - p)
                    drawCircle(
                        color = primaryBlue.copy(alpha = a),
                        radius = r,
                        center = Offset(cx - barW * 0.38f, cy),
                        style = Stroke(width = rp[4]),
                    )
                }
            }

            // 4 tilted capsules (1:1 geometry with launcher icon)
            val waveT = ((t - 330f) / 450f).coerceIn(0f, 1f)
            val waveEnv = sin(waveT * PI).toFloat()

            scale(scale = exitScale, pivot = Offset(cx, cy)) {
                rotate(degrees = SONIC_TILT_DEG, pivot = Offset(cx, cy)) {
                    for (bar in SONIC_WAVE_BARS) {
                        val pop = easeOutCubic(((t - bar.delayMs) / 130f).coerceIn(0f, 1f))
                        if (pop <= 0.01f) continue

                        val stretch = springOvershoot(((t - (bar.delayMs + 25f)) / 310f).coerceIn(0f, 1f))
                        val waveMod = 1f + 0.17f * waveEnv * sin(waveT * PI.toFloat() * 2.1f - bar.phaseRad)

                        val targetLen = bar.lengthRatio * barW * waveMod
                        val curLen = (barW + (targetLen - barW) * stretch.coerceAtLeast(0f)).coerceAtLeast(barW)
                        val coreHalf = ((curLen - barW) / 2f).coerceAtLeast(0.5f) * pop

                        val bx = cx + bar.lx * barW
                        val by = cy + bar.ly * barW
                        drawLine(
                            color = primaryBlue,
                            start = Offset(bx, by - coreHalf),
                            end = Offset(bx, by + coreHalf),
                            strokeWidth = barW * pop,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }

        if (textP > 0.01f) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = (96 + 12 * (1f - textP)).dp)
                    .graphicsLayer {
                        alpha = textP
                        scaleX = exitScale
                        scaleY = exitScale
                    },
            ) {
                Text(
                    text = appName.ifBlank { AppSettings.DEFAULT_APP_NAME },
                    color = titleColor,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (4.2f - 2.8f * textP).sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "PURE SOUND · ANYTIME",
                    color = subColor.copy(alpha = (if (isDark) 0.52f else 0.45f) * subP),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 2.8.sp,
                )
            }
        }
    }
}
