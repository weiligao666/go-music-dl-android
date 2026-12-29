package com.gomusicdl.android

import com.gomusicdl.android.ui.components.RippleCamera
import com.gomusicdl.android.ui.components.RippleMesh
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

class RippleGeometryTest {
    @Test
    fun compactFramingFillsWideStripsWithoutChangingUserZoom() {
        val camera = RippleCamera(55f, 35f, 1.3f)
        assertEquals(1f, camera.framing(400, 660), 0f)
        assertEquals(1f, camera.framing(400, 0), 0f)
        assertTrue(camera.framing(400, 180) > 1.3f)
        assertEquals(1.55f, camera.framing(400, 62), .001f)
        assertEquals(1f, camera.copy(elevation = 90f).framing(400, 62), 0f)
        assertEquals(1.3f, camera.zoom, 0f)
    }

    @Test
    fun orbitWrapsAndPinchHasLimits() {
        val camera = RippleCamera()
        val moved = camera.move(.5f, .25f, 2f)
        assertEquals(255f, moved.azimuth, .001f)
        assertEquals(camera.elevation + 28f, moved.elevation, .001f)
        assertEquals(2f, moved.zoom, .001f)
        assertEquals(camera, moved.move(-.5f, -.25f, .5f))
        assertEquals(350f, camera.move(0f, 0f, 1f, 370f).azimuth, .001f)
        val low = camera.move(2f, -2f, .01f)
        assertEquals(7f, low.elevation, 0f)
        assertEquals(.65f, low.zoom, 0f)
        val top = low.move(-2f, 2f, 100f)
        assertEquals(90f, top.elevation, 0f)
        assertEquals(2.6f, top.zoom, 0f)
        assertEquals(top, top.move(0f, 0f, Float.NaN))
    }

    @Test
    fun cameraBasisIsStableEvenAtThePolesAndHighestZoom() {
        val eye = FloatArray(3)
        val up = FloatArray(3)
        fun dot(a: FloatArray, b: FloatArray) = a[0]*b[0] + a[1]*b[1] + a[2]*b[2]
        for (angle in 0..360 step 30) for (pitch in listOf(7f, 35f, 89.99f, 90f)) {
            val camera = RippleCamera(angle.toFloat(), pitch, 2.6f)
            camera.writePose(eye, up)
            assertEquals(0f, dot(eye, up), .0001f)
            assertEquals(1f, dot(up, up), .0001f)
            assertTrue(eye[2] > 0f)
            assertEquals(3.16f / camera.zoom, sqrt(dot(eye, eye)), .0001f)
        }
    }

    @Test
    fun meshHasNoInvalidIndexOrLongStripConnectorAcrossTheWater() {
        val mesh = RippleMesh()
        assertTrue(mesh.vertices.all { it.isFinite() })
        val count = mesh.vertices.size / 3
        assertTrue(count in 3..65535)
        assertTrue(mesh.indices.all { (it.toInt() and 65535) in 0 until count })
        fun r(i: Int) = mesh.vertices[(mesh.indices[i].toInt() and 65535) * 3 + 2]
        for (i in 2 until mesh.indices.size) {
            if (mesh.indices[i] == mesh.indices[i-1] || mesh.indices[i-1] == mesh.indices[i-2]) continue
            val largest = maxOf(r(i), r(i-1), r(i-2))
            if (largest > 1.68f) continue
            assertTrue(largest - minOf(r(i), r(i-1), r(i-2)) < .01f)
        }
    }
}
