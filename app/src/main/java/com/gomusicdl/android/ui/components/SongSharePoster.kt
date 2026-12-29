package com.gomusicdl.android.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.max

/** Fixed-pixel, offline artwork. The caller owns both the supplied cover and the returned bitmap. */
internal object SongSharePoster {
    private val INK = 0xFF191C27.toInt()
    private val PAPER = 0xFFFFFAEF.toInt()
    private val ORANGE = 0xFFF4552C.toInt()
    private val whitespace = Regex("\\s+")
    private val durationPattern = Regex("""(?:\d+:)?\d+:[0-5]\d""")

    fun render(info: SongShareInfo, cover: Bitmap? = null): Bitmap {
        val qr = info.url?.trim()?.takeIf { it.isNotEmpty() }?.let(::qrMatrix)
        val image = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(PAPER)
        canvas.drawHeader(info)
        canvas.drawArtwork(cover?.takeUnless { it.isRecycled })
        canvas.drawTrack(info, if (qr == null) 952 else 634)
        if (qr != null) canvas.drawCode(qr)
        return image
    }

    private fun ink(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = color }

    private fun type(size: Float, color: Int = INK, bold: Boolean = false) =
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    private fun String.clean() = take(2048).replace(whitespace, " ").trim()

    private fun Canvas.drawHeader(info: SongShareInfo) {
        drawCircle(95f, 80f, 31f, ink(ORANGE))
        val mark = ink(PAPER).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = 6f }
        listOf(8f, 16f, 11f).forEachIndexed { i, half ->
            val x = 83f + 12f * i
            drawLine(x, 80f - half, x, 80f + half, mark)
        }
        drawText("Go Music", 141f, 96f, type(45f, bold = true))
        val duration = info.duration.trim().takeIf {
            durationPattern.matches(it) && it.length <= 10 && it.any { ch -> ch in '1'..'9' }
        }
        val label = type(32f).apply { textAlign = Paint.Align.RIGHT }
        var right = 1016f
        if (duration != null) {
            drawText(duration, right, 92f, label)
            right -= label.measureText(duration) + 25f
            drawCircle(right, 81f, 4.5f, ink(ORANGE))
            right -= 25f
        }
        val platform = info.platform.clean().ifEmpty { if (info.url.isNullOrBlank()) "本地音乐" else "音乐分享" }
        drawText(TextUtils.ellipsize(platform, label, right - 400f, TextUtils.TruncateAt.END).toString(), right, 92f, label)
    }

    private fun Canvas.drawArtwork(cover: Bitmap?) {
        // Hardware bitmaps must be copied before drawing them on a software canvas.
        val art = if (cover?.config == Bitmap.Config.HARDWARE) cover.copy(Bitmap.Config.ARGB_8888, false) else cover
        val frame = RectF(64f, 148f, 1016f, 898f)
        save()
        clipPath(Path().apply { addRoundRect(frame, 42f, 42f, Path.Direction.CW) })
        drawRect(frame, ink(ORANGE).apply {
            shader = LinearGradient(64f, 148f, 930f, 898f, 0xFFFF9955.toInt(), 0xFFEF3F27.toInt(), Shader.TileMode.CLAMP)
        })
        val cream = ink(0xFFFFD582.toInt())
        drawCircle(96f, 865f, 347f, cream)
        val orbit = ink(0x99FFE5AA.toInt()).apply { style = Paint.Style.STROKE; strokeWidth = 4f }
        repeat(6) { drawCircle(1005f, 201f, 180f + it * 27f, orbit) }
        val cx = if (art == null) 540f else 645f
        drawRecord(cx, 523f)
        if (art == null) {
            drawSpark(204f, 313f, 80f)
            drawSpark(865f, 725f, 67f)
            drawSpark(925f, 634f, 27f)
        } else {
            val jacket = RectF(122f, 223f, 722f, 823f)
            drawRoundRect(134f, 237f, 734f, 837f, 23f, 23f, ink(0x38211B21))
            save()
            clipPath(Path().apply { addRoundRect(jacket, 22f, 22f, Path.Direction.CW) })
            drawRect(jacket, ink(PAPER))
            val scale = max(jacket.width() / art.width, jacket.height() / art.height)
            val dx = art.width * scale / 2f
            val dy = art.height * scale / 2f
            drawBitmap(art, null, RectF(422f - dx, 523f - dy, 422f + dx, 523f + dy), Paint(Paint.FILTER_BITMAP_FLAG))
            if (art !== cover) art.recycle()
            restore()
        }
        restore()
    }

    private fun Canvas.drawRecord(x: Float, y: Float) {
        drawCircle(x + 9f, y + 17f, 318f, ink(0x402B1627))
        drawCircle(x, y, 318f, ink(INK))
        val gloss = ink(INK).apply {
            shader = SweepGradient(x, y, intArrayOf(
                INK, 0xFF525866.toInt(), INK, 0xFF10121D.toInt(),
                INK, 0xFF515764.toInt(), INK, 0xFF10121D.toInt(), INK,
            ), null)
        }
        drawCircle(x, y, 312f, gloss)
        // Dense concentric grooves can be detected as three false QR finder patterns.
        val groove = ink(0x20F3EFE5).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
        for (radius in listOf(136f, 192f, 267f, 298f)) drawCircle(x, y, radius, groove)
        drawCircle(x, y, 106f, ink(PAPER))
        drawArc(x - 98f, y - 98f, x + 98f, y + 98f, -42f, 180f, true, ink(ORANGE))
        drawCircle(x, y, 22f, ink(PAPER))
        drawCircle(x, y, 10f, ink(INK))
    }

    private fun Canvas.drawSpark(x: Float, y: Float, r: Float) {
        drawPath(Path().apply {
            moveTo(x, y - r)
            quadTo(x, y, x + r, y)
            quadTo(x, y, x, y + r)
            quadTo(x, y, x - r, y)
            quadTo(x, y, x, y - r)
        }, ink(PAPER))
    }

    private fun Canvas.drawTrack(info: SongShareInfo, width: Int) {
        fun layout(text: String, paint: TextPaint, lines: Int) =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setMaxLines(lines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
        val title = layout(info.title.clean().ifEmpty { "未命名歌曲" }, type(70f, bold = true), 2)
        val artist = layout(info.artist.clean().ifEmpty { "未知歌手" }, type(42f, 0xFF61616B.toInt()), 1)
        val top = 1124f - (title.height + artist.height + 77f) / 2f
        val accent = ink(ORANGE).apply { strokeWidth = 7f; strokeCap = Paint.Cap.ROUND }
        listOf(4, 9, 15, 8, 5, 12, 20, 11, 6, 10, 4).forEachIndexed { i, half ->
            val x = 68f + 14f * i
            drawLine(x, top + 20f - half, x, top + 20f + half, accent)
        }
        save()
        translate(64f, top + 61f)
        title.draw(this)
        translate(0f, title.height + 16f)
        artist.draw(this)
        restore()
    }

    private fun qrMatrix(url: String): BitMatrix? = try {
        QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0, mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 4,
        ))
    } catch (_: WriterException) {
        null
    }

    private fun Canvas.drawCode(matrix: BitMatrix) {
        drawRoundRect(744f, 949f, 1016f, 1221f, 22f, 22f, ink(0xFFFFFFFF.toInt()))
        // Snap each module to whole pixels, retaining ZXing's four-module white border.
        val step = 272 / matrix.width
        val x0 = 880 - matrix.width * step / 2
        val y0 = 1085 - matrix.height * step / 2
        val dark = ink(0xFF10121B.toInt()).apply { isAntiAlias = false }
        for (row in 0 until matrix.height) {
            val y = (y0 + row * step).toFloat()
            for (col in 0 until matrix.width) {
                if (!matrix[col, row]) continue
                val x = (x0 + col * step).toFloat()
                drawRect(x, y, x + step, y + step, dark)
            }
        }
        drawText("扫码打开歌曲", 880f, 1270f, type(30f).apply { textAlign = Paint.Align.CENTER })
    }
}
