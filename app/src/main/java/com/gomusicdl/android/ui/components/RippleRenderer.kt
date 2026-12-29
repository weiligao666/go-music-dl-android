package com.gomusicdl.android.ui.components

import android.opengl.GLES20.*
import android.opengl.Matrix
import com.gomusicdl.android.player.RippleField
import com.gomusicdl.android.player.WaveformFrame
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Immutable after publication. The GL thread owns the field and all GPU state. */
internal data class RippleScene(val frame: WaveformFrame, val camera: RippleCamera, val colors: WaterColors)

/** One instance per EGL context. No timer: one draw per new audio frame or camera change. */
internal class RippleRenderer {
    private val field = RippleField()
    private val eye = FloatArray(3)
    private val up = FloatArray(3)
    private val view = FloatArray(16)
    private val projection = FloatArray(16)
    private val matrix = FloatArray(16)
    private val program = glCreateProgram()
    private val buffers = IntArray(2)
    private val count: Int
    private val uniforms: Map<String, Int>

    init {
        attach(GL_VERTEX_SHADER, VERTEX)
        attach(GL_FRAGMENT_SHADER, FRAGMENT)
        glBindAttribLocation(program, 0, "point")
        glLinkProgram(program)
        val status = IntArray(1)
        glGetProgramiv(program, GL_LINK_STATUS, status, 0)
        check(status[0] == GL_TRUE) { glGetProgramInfoLog(program) }
        glUseProgram(program)
        uniforms = listOf("mvp", "eye", "impact", "radius0", "radius1", "force0", "force1",
            "surface", "deep", "crest", "accent").associateWith {
            glGetUniformLocation(program, it).also { location -> check(location >= 0) { "Missing uniform " + it } }
        }

        val mesh = RippleMesh()
        count = mesh.indices.size
        val vertices = ByteBuffer.allocateDirect(mesh.vertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        vertices.put(mesh.vertices).position(0)
        val indices = ByteBuffer.allocateDirect(count * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
        indices.put(mesh.indices).position(0)
        glGenBuffers(2, buffers, 0)
        glBindBuffer(GL_ARRAY_BUFFER, buffers[0])
        glBufferData(GL_ARRAY_BUFFER, vertices.capacity() * 4, vertices, GL_STATIC_DRAW)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, buffers[1])
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, count * 2, indices, GL_STATIC_DRAW)
        glEnable(GL_DEPTH_TEST)
        glDepthFunc(GL_LEQUAL)
        checkGl()
    }

    private fun attach(type: Int, source: String) {
        val shader = glCreateShader(type)
        try {
            glShaderSource(shader, source)
            glCompileShader(shader)
            val status = IntArray(1)
            glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0)
            check(status[0] == GL_TRUE) { glGetShaderInfoLog(shader) }
            glAttachShader(program, shader)
        } finally {
            glDeleteShader(shader)
        }
    }

    private fun checkGl() {
        val error = glGetError()
        check(error == GL_NO_ERROR) { "Water render error " + error }
    }

    fun draw(scene: RippleScene, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        field.update(scene.frame)
        scene.camera.writePose(eye, up)
        Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], 0f, 0f, 0f, up[0], up[1], up[2])
        val scale = .036f / (minOf(width, height) * scene.camera.framing(width, height))
        val x = width * scale
        val y = height * scale
        Matrix.frustumM(projection, 0, -x, x, -y, y, .1f, 76f)
        Matrix.multiplyMM(matrix, 0, projection, 0, view, 0)

        glViewport(0, 0, width, height)
        val colors = scene.colors
        glClearColor(colors.surface.red, colors.surface.green, colors.surface.blue, 1f)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        glUniformMatrix4fv(uniforms.getValue("mvp"), 1, false, matrix, 0)
        glUniform3fv(uniforms.getValue("eye"), 1, eye, 0)
        glUniform1f(uniforms.getValue("impact"), field.impact)
        glUniform4fv(uniforms.getValue("radius0"), 1, field.radii, 0)
        glUniform4fv(uniforms.getValue("radius1"), 1, field.radii, 4)
        glUniform4fv(uniforms.getValue("force0"), 1, field.forces, 0)
        glUniform4fv(uniforms.getValue("force1"), 1, field.forces, 4)
        fun color(name: String, c: androidx.compose.ui.graphics.Color) =
            glUniform3f(uniforms.getValue(name), c.red, c.green, c.blue)
        color("surface", colors.surface)
        color("deep", colors.depth)
        color("crest", colors.crest)
        color("accent", colors.accent)
        glDrawElements(GL_TRIANGLE_STRIP, count, GL_UNSIGNED_SHORT, 0)
        checkGl()
    }

    private companion object {
        const val VERTEX = """
            precision highp float;
            attribute vec3 point;
            uniform mat4 mvp;
            uniform vec4 radius0, radius1, force0, force1;
            uniform float impact;
            varying mediump vec3 position;
            varying mediump vec3 normal;

            // Height and its negative radial derivative. The depression behind
            // each crest travels with it. Evaluate four simultaneous fronts.
            vec2 fronts(float r, vec4 radius, vec4 energy) {
                vec4 d = (r - radius) * 24.0;
                vec4 w = 1.0 / (1.0 + d*d);
                vec4 trail = d + 2.55;
                vec4 t = 1.0 / (1.0 + trail*trail);
                return vec2(dot(energy,w - 0.48*t) * 0.091,
                            dot(energy,d*w*w - 0.48*trail*t*t) * 4.368);
            }
            void main() {
                float r = point.z;
                float h = 0.0;
                float slope = 0.0;
                if (r < 0.0) {
                    h = 38.0; // backdrop above the distant waterline
                } else if (r < 1.8) {
                    vec2 waves = fronts(r, radius0, force0) + fronts(r, radius1, force1);
                    float inv = 1.0 / (r*r + 0.0013);
                    float gate = r*r * inv;
                    float width = 0.049 + 0.076 * impact;
                    float drop = 1.0 / (1.0 + r*r/(width*width));
                    h = waves.x * gate + 0.16 * impact * drop;
                    slope = waves.y * gate - waves.x * (0.0026 * r * inv * inv)
                            + 0.32 * impact * drop*drop * r / (width*width);
                }
                normal = vec3(point.xy * (slope/max(0.0001, r)), 1.0);
                position = vec3(point.xy, h);
                gl_Position = mvp * vec4(point.xy, h, 1.0);
            }
        """
        const val FRAGMENT = """
            precision mediump float;
            uniform vec3 eye, surface, deep, crest, accent;
            varying mediump vec3 position;
            varying mediump vec3 normal;

            void main() {
                vec3 v = normalize(eye - position);
                vec3 n = normalize(normal);
                vec3 light = normalize(vec3(-0.53, 0.71, 0.62));
                vec3 ray = reflect(-v,n);
                float facing = clamp(dot(n,v),0.0,1.0);
                float fresnel = 0.08 + 0.92 * pow(1.0-facing, 3.0);
                float distanceToCenter = length(position.xy);
                float haze = smoothstep(2.1, 21.0, distanceToCenter);
                float skylight = clamp(0.48 + dot(ray.xy,vec2(-0.23,0.31)) + 0.25*ray.z,0.0,1.0);
                float sunlight = max(dot(light,ray),0.0);
                float sheen = pow(sunlight, 28.0);
                float sparkle = pow(sunlight, 112.0);
                vec3 sky = mix(surface,crest, 0.20 + 0.42*skylight);
                sky = mix(sky,accent,0.60*smoothstep(0.0,0.47,-v.z));
                vec2 below = position.xy - n.xy * 0.38;
                float depth = clamp(0.26 - 0.13 * below.y + 0.085 * below.x,0.0,0.87);
                float skyband = dot(below, vec2(0.71,-0.56)) + 0.45;
                vec3 water = mix(surface,accent,0.35 + 0.24 * ray.x);
                water = mix(water,deep,depth);
                water = mix(water,crest,0.13 / (1.0 + 6.0 * skyband*skyband));
                float slope = length(n.xy);
                float diffuse = dot(n.xy,light.xy);
                water = mix(water,deep,clamp(0.54*slope - 0.50*diffuse - 1.6*position.z,0.0,0.84));
                vec3 reflection = mix(deep,sky,skylight);
                water = mix(water,reflection,0.19 + 0.54*fresnel);
                float rim = smoothstep(0.22,0.97,slope + 0.50 * diffuse);
                float fill = pow(max(dot(ray,normalize(vec3(0.68,-0.36,0.67))),0.0),39.0);
                float highlight = 0.58 * rim + 0.66 * sheen + 0.55 * sparkle + 0.56 * fill;
                water = mix(water,crest,clamp(highlight,0.0,1.0));
                water = mix(water,sky,haze);
                gl_FragColor = vec4(water,1.0);
            }
        """
    }
}
