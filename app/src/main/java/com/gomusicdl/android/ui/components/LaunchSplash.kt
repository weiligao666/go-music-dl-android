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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.gomusicdl.android.R
import com.gomusicdl.android.data.AppAppearanceManager
import com.gomusicdl.android.model.SplashCoverMode
import com.gomusicdl.android.ui.theme.splashBottom
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private const val PRESET_WEBP_PLAY_TIMEOUT_MS = 1050L
private const val CUSTOM_ANIM_PLAY_TIMEOUT_MS = 2000L
private const val FINAL_HOLD_MS = 100L
private const val STATIC_CUSTOM_HOLD_MS = 850L
private const val FADE_OUT_MS = 180
private const val FALLBACK_HOLD_MS = 650L
private const val MAX_PRESET_SPLASH_MS = 1500L
private const val MAX_CUSTOM_SPLASH_MS = 2500L

@Composable
fun LaunchSplash(
    onFinished: () -> Unit,
    coverMode: SplashCoverMode = SplashCoverMode.GIRL,
    customSplashPath: String = "",
    allowTapToSkip: Boolean = true,
) {
    val context = LocalContext.current
    val finish = rememberUpdatedState(onFinished)
    val effectiveMode = remember(coverMode, customSplashPath) {
        AppAppearanceManager.resolveEffectiveSplashMode(coverMode, customSplashPath)
    }
    val presetRawRes = when (effectiveMode) {
        SplashCoverMode.BOY -> R.raw.go_music_splash_boy
        SplashCoverMode.GIRL, SplashCoverMode.CUSTOM -> R.raw.go_music_splash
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
