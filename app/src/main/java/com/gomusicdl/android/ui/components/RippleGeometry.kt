package com.gomusicdl.android.ui.components

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Orbit around the impact at the origin. Keep the camera above the water. */
internal data class RippleCamera(
    val azimuth: Float = 0f,
    val elevation: Float = 35f,
    val zoom: Float = 1f,
) {
    fun move(dx: Float, dy: Float, scale: Float, twist: Float = 0f): RippleCamera {
        if (!dx.isFinite() || !dy.isFinite() || !scale.isFinite() || scale <= 0f || !twist.isFinite()) return this
        val angle = (azimuth - 210f * dx - twist) % 360f
        return RippleCamera(
            if (angle < 0f) angle + 360f else angle,
            (elevation + 112f * dy).coerceIn(7f, 90f),
            (zoom * scale).coerceIn(.65f, 2.6f),
        )
    }

    // Fill more of a wide cover strip without stretching circles into ellipses
    // or changing the user's zoom. Overhead views need room for the full ring.
    fun framing(width: Int, height: Int): Float {
        if (height <= 0 || width <= height) return 1f
        val extra = ((width.toFloat() / height - 1f) * .36f).coerceAtMost(.55f)
        return 1f + extra * ((80f - elevation) / 45f).coerceIn(0f, 1f)
    }

    // A fixed world-up lookAt becomes singular directly overhead. Rotate the
    // camera's own up vector with it so the final degree of tilt stays smooth.
    fun writePose(eye: FloatArray, up: FloatArray) {
        val yaw = azimuth * PI / 180.0
        val pitch = elevation * PI / 180.0
        val sx = sin(yaw).toFloat()
        val cx = cos(yaw).toFloat()
        val sy = sin(pitch).toFloat()
        val cy = cos(pitch).toFloat()
        val distance = 3.16f / zoom
        eye[0] = distance * sx * cy
        eye[1] = -distance * cx * cy
        eye[2] = distance * sy
        up[0] = -sx * sy
        up[1] = cx * sy
        up[2] = cy
    }
}

/**
 * Concentric triangle strips concentrate vertices where the displacement is.
 * Store the undisturbed radius separately so a slightly uneven front stays
 * continuous through the seam. The outer skirt reaches the horizon.
 */
internal class RippleMesh {
    private val sectors = 144
    private val rings = 180
    private val outer = floatArrayOf(1.80f, 2.1f, 2.6f, 3.4f, 5f, 8f, 14f, 26f, 48f, 48f)
    private val bands = rings + outer.size
    val vertices = FloatArray((bands + 1) * sectors * 3)
    val indices = ShortArray(bands * (sectors + 1) * 2 + (bands - 1) * 2)

    init {
        var v = 0
        var k = 0
        for (ring in 0..bands) {
            val r = if (ring <= rings) ring * 1.68f / rings else outer[ring - rings - 1]
            for (i in 0 until sectors) {
                val theta = 2.0 * PI * i / sectors
                val x = cos(theta)
                val y = sin(theta)
                val warp = if (ring > rings) 0f else
                    (.012 * sin(4.0 * theta + r * 3.0) + .007 * cos(7.0 * theta - r * 2.0)).toFloat()
                vertices[v++] = (r * (1f + warp) * x).toFloat()
                vertices[v++] = (r * (1f + warp) * y).toFloat()
                vertices[v++] = if (ring == bands) -1f else r
            }
            if (ring == 0) continue
            // Join adjacent strips with zero-area triangles for one indexed draw.
            val first = (ring - 1) * sectors
            if (ring > 1) {
                indices[k] = indices[k - 1]
                k++
                indices[k++] = first.toShort()
            }
            for (i in 0..sectors) {
                val j = first + i % sectors
                indices[k++] = j.toShort()
                indices[k++] = (j + sectors).toShort()
            }
        }
    }
}
