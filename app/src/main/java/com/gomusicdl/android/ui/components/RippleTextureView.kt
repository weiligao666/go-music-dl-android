package com.gomusicdl.android.ui.components

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLDisplay
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.TextureView

/** View callbacks, submit and release run on the UI thread. Each surface owns one GL thread. */
internal class RippleTextureView(
    context: Context,
    private val onFailure: () -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private var worker: RenderThread? = null
    private var latest: RippleScene? = null
    private var released = false

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun submit(scene: RippleScene) {
        if (released) return
        latest = scene
        worker?.request(scene, width, height)
    }

    fun release() {
        if (released) return
        released = true
        latest = null
        // Keep the listener until destruction so the framework and GL never both own release.
        worker?.stopDrawing()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isHardwareAccelerated && !released) {
            main.post { if (!released && isAttachedToWindow && !isHardwareAccelerated) fail() }
        }
    }

    override fun onDetachedFromWindow() {
        worker?.stopDrawing()
        super.onDetachedFromWindow()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        val thread = RenderThread(surface) { failed ->
            main.post { if (!released && worker === failed && isAttachedToWindow) fail() }
        }
        worker = thread
        latest?.let { thread.request(it, width, height) }
        thread.start()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        val thread = worker?.takeIf { it.texture === surface } ?: return
        latest?.let { thread.request(it, width, height) }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        val thread = worker?.takeIf { it.texture === surface } ?: return true
        worker = null
        // Returning false transfers release to the thread after its last eglSwapBuffers.
        return thread.stopDrawing(destroyTexture = true)
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun fail() {
        release()
        onFailure()
    }

    private class Frame(val scene: RippleScene, val width: Int, val height: Int)

    private class RenderThread(
        val texture: SurfaceTexture,
        private val reportFailure: (RenderThread) -> Unit,
    ) : Thread("RippleGL") {
        private val lock = Object()
        private var pending: Frame? = null
        private var stopped = false
        private var finished = false
        private var releaseTexture = false

        fun request(scene: RippleScene, width: Int, height: Int) = synchronized(lock) {
            if (stopped || finished) return@synchronized
            pending = if (width > 0 && height > 0) Frame(scene, width, height) else null
            lock.notifyAll()
        }

        /** True when the framework can safely release the texture itself. Never join on the UI thread. */
        fun stopDrawing(destroyTexture: Boolean = false): Boolean = synchronized(lock) {
            stopped = true
            pending = null
            if (destroyTexture && !finished) releaseTexture = true
            lock.notifyAll()
            finished
        }

        private fun nextFrame(): Frame? = synchronized(lock) {
            while (!stopped && pending == null) lock.wait()
            pending.also { pending = null }
        }

        override fun run() {
            try {
                if (!synchronized(lock) { stopped }) {
                    try {
                        render()
                    } finally {
                        EGL14.eglReleaseThread()
                    }
                }
            } catch (error: Throwable) {
                Log.e(TAG, "Ripple rendering failed", error)
                if (!synchronized(lock) { stopped }) reportFailure(this)
            } finally {
                val owned = synchronized(lock) {
                    finished = true
                    pending = null
                    releaseTexture
                }
                if (owned) texture.release()
            }
        }

        private fun render() {
            val display = sharedDisplay
            val config = chooseConfig(display)
            val attributes = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            val context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, attributes, 0)
            checkEgl(context != EGL14.EGL_NO_CONTEXT, "eglCreateContext")
            var window = EGL14.EGL_NO_SURFACE
            var surface: Surface? = null
            try {
                surface = Surface(texture)
                window = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
                checkEgl(window != EGL14.EGL_NO_SURFACE, "eglCreateWindowSurface")
                checkEgl(EGL14.eglMakeCurrent(display, window, window, context), "eglMakeCurrent")
                val renderer = RippleRenderer()
                while (true) {
                    val frame = nextFrame() ?: return
                    renderer.draw(frame.scene, frame.width, frame.height)
                    if (synchronized(lock) { stopped }) return
                    checkEgl(EGL14.eglSwapBuffers(display, window), "eglSwapBuffers")
                }
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
                surface?.release()
                EGL14.eglDestroyContext(display, context)
            }
        }
    }

    private companion object {
        const val TAG = "RippleTextureView"

        // The default display is shared with other EGL clients. Initialize once per process.
        val sharedDisplay: EGLDisplay by lazy {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            checkEgl(display != EGL14.EGL_NO_DISPLAY, "eglGetDisplay")
            val version = IntArray(2)
            checkEgl(EGL14.eglInitialize(display, version, 0, version, 1), "eglInitialize")
            display
        }

        fun chooseConfig(display: EGLDisplay): EGLConfig {
            val attributes = intArrayOf(
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_NONE,
            )
            val result = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            checkEgl(EGL14.eglChooseConfig(display, attributes, 0, result, 0, 1, count, 0), "eglChooseConfig")
            return checkNotNull(result[0]) { "No RGBA8 GLES2 window with a 16-bit depth buffer" }
        }

        fun checkEgl(success: Boolean, operation: String) {
            check(success) { "$operation failed (EGL 0x${EGL14.eglGetError().toString(16)})" }
        }
    }
}
