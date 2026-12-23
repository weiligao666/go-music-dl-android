package com.gomusicdl.android.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.Color
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections

data class CoverColors(
    val primary: Color,
    val secondary: Color,
)

/**
 * Lightweight zero-dependency dynamic palette extractor from album artwork bitmaps.
 * Computes dominant vibrant & moody colors with an in-memory LRU cache so scrolling/re-opening is instant.
 */
object CoverPaletteExtractor {

    private val cache: MutableMap<String, CoverColors> = Collections.synchronizedMap(
        object : LinkedHashMap<String, CoverColors>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CoverColors>?): Boolean = size > 48
        }
    )

    suspend fun extractFromUrl(context: Context, url: String): CoverColors? {
        if (url.isBlank()) return null
        cache[url]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val loader = ImageLoader(context)
                val req = ImageRequest.Builder(context)
                    .data(url)
                    .size(48, 48)
                    .allowHardware(false)
                    .build()
                val res = loader.execute(req)
                val bmp = (res as? SuccessResult)?.drawable?.let { it as? BitmapDrawable }?.bitmap
                    ?: return@runCatching null
                extractFromBitmap(bmp).also { cache[url] = it }
            }.getOrNull()
        }
    }

    fun extractFromBitmap(bitmap: Bitmap): CoverColors {
        val scaled = if (bitmap.width > 32 || bitmap.height > 32) {
            Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        } else {
            bitmap
        }
        val w = scaled.width
        val h = scaled.height
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) scaled.recycle()

        // Bucket colors into 18 hue bins + neutral fallback
        val binWeight = FloatArray(18)
        val binR = FloatArray(18)
        val binG = FloatArray(18)
        val binB = FloatArray(18)
        var avgR = 0f
        var avgG = 0f
        var avgB = 0f
        var count = 0

        val hsv = FloatArray(3)
        for (px in pixels) {
            val a = AndroidColor.alpha(px)
            if (a < 128) continue
            val r = AndroidColor.red(px)
            val g = AndroidColor.green(px)
            val b = AndroidColor.blue(px)
            avgR += r
            avgG += g
            avgB += b
            count++

            AndroidColor.RGBToHSV(r, g, b, hsv)
            val sat = hsv[1]
            val valBright = hsv[2]
            if (sat < 0.14f || valBright < 0.12f || valBright > 0.96f) continue
            val bin = ((hsv[0] / 20f).toInt()).coerceIn(0, 17)
            val weight = (sat * 1.4f + 0.3f) * (1f - kotlin.math.abs(valBright - 0.55f))
            binWeight[bin] += weight
            binR[bin] += r * weight
            binG[bin] += g * weight
            binB[bin] += b * weight
        }

        val sortedBins = (0 until 18).sortedByDescending { binWeight[it] }
        val primaryInt = if (binWeight[sortedBins[0]] > 0.5f) {
            val idx = sortedBins[0]
            val wSum = binWeight[idx]
            AndroidColor.rgb(
                (binR[idx] / wSum).toInt().coerceIn(0, 255),
                (binG[idx] / wSum).toInt().coerceIn(0, 255),
                (binB[idx] / wSum).toInt().coerceIn(0, 255),
            )
        } else if (count > 0) {
            AndroidColor.rgb(
                (avgR / count).toInt().coerceIn(0, 255),
                (avgG / count).toInt().coerceIn(0, 255),
                (avgB / count).toInt().coerceIn(0, 255),
            )
        } else {
            // A fully transparent cover has no hue. Use the same cobalt as the light theme.
            AndroidColor.rgb(21, 70, 202)
        }

        val secondIdx = sortedBins.drop(1).firstOrNull { binWeight[it] > 0.35f && kotlin.math.abs(it - sortedBins[0]) >= 2 }
        val secondaryInt = if (secondIdx != null) {
            val wSum = binWeight[secondIdx]
            AndroidColor.rgb(
                (binR[secondIdx] / wSum).toInt().coerceIn(0, 255),
                (binG[secondIdx] / wSum).toInt().coerceIn(0, 255),
                (binB[secondIdx] / wSum).toInt().coerceIn(0, 255),
            )
        } else {
            // Shift hue slightly for harmonious gradient
            AndroidColor.colorToHSV(primaryInt, hsv)
            hsv[0] = (hsv[0] + 32f) % 360f
            hsv[2] = (hsv[2] * 0.72f).coerceIn(0.18f, 0.75f)
            AndroidColor.HSVToColor(hsv)
        }

        return CoverColors(
            primary = Color(primaryInt),
            secondary = Color(secondaryInt),
        )
    }
}
