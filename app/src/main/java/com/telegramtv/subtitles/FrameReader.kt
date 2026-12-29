package com.telegramtv.subtitles

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Receives decoded frames and copies out the part where subtitles are. It goes through the graphics
 * chip because many decoders use private formats that crash the app when read directly.
 *
 * Every call has to come from the thread that created it.
 */
class FrameReader : Closeable {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var target: EGLSurface = EGL14.EGL_NO_SURFACE
    private val thread = HandlerThread("subtitle frames").apply { start() }
    private val ready = Semaphore(0)
    private val transform = FloatArray(16)
    private var program = 0
    private var texture: SurfaceTexture? = null
    lateinit var surface: Surface
        private set

    init {
        try {
            openContext()
            program = GLES20.glCreateProgram().also { program ->
                GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
                GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
                GLES20.glLinkProgram(program)
                val linked = IntArray(1)
                GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
                check(linked[0] != 0)
            }
            val names = IntArray(1)
            GLES20.glGenTextures(1, names, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, names[0])
            for (side in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, side, GLES20.GL_CLAMP_TO_EDGE)
            }
            for (size in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, size, GLES20.GL_LINEAR)
            }
            texture = SurfaceTexture(names[0]).also {
                it.setOnFrameAvailableListener({ ready.release() }, Handler(thread.looper))
                surface = Surface(it)
            }
        } catch (e: IllegalStateException) {
            close()
            throw IOException("This device can't read frames from videos", e)
        }
    }

    /** Waits for the frame that was just sent to [surface]. */
    fun next(): Boolean {
        if (!ready.tryAcquire(2, TimeUnit.SECONDS)) return false
        texture!!.updateTexImage()
        texture!!.getTransformMatrix(transform)
        return true
    }

    /** The lowest [part] of the current frame in grey, [width] pixels wide. Subtitles are in the lowest 30%. */
    fun strip(width: Int, height: Int, part: Float = 0.3f): Strip {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "transform"), 1, false, transform, 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "part"), part)
        val corner = GLES20.glGetAttribLocation(program, "corner")
        GLES20.glEnableVertexAttribArray(corner)
        GLES20.glVertexAttribPointer(corner, 2, GLES20.GL_FLOAT, false, 0, corners)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        val rgba = ByteBuffer.allocateDirect(width * height * 4)
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rgba)
        val error = GLES20.glGetError()
        if (error != GLES20.GL_NO_ERROR) throw IOException("This device couldn't copy a frame ($error)")
        return Strip(width, height, ByteArray(width * height) { rgba.get(it * 4) })
    }

    override fun close() {
        if (::surface.isInitialized) surface.release()
        texture?.release()
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (target != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, target)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
            // No eglTerminate: the display is shared with the rest of the app.
        }
        thread.quitSafely()
    }

    private fun openContext() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1))
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0)
        val es2 = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, es2, 0)
        check(context != EGL14.EGL_NO_CONTEXT)
        val size = intArrayOf(EGL14.EGL_WIDTH, MAX_WIDTH, EGL14.EGL_HEIGHT, MAX_HEIGHT, EGL14.EGL_NONE)
        target = EGL14.eglCreatePbufferSurface(display, configs[0], size, 0)
        check(target != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, target, target, context))
    }

    private fun shader(type: Int, code: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, code)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        check(compiled[0] != 0) { GLES20.glGetShaderInfoLog(shader) }
        return shader
    }

    companion object {
        const val MAX_WIDTH = 1280
        const val MAX_HEIGHT = 1280

        private val corners = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }

        // Pixels are read back from the bottom row up, so the strip is drawn upside down.
        private const val VERTEX = """
            attribute vec2 corner;
            uniform mat4 transform;
            uniform float part;
            varying highp vec2 place;
            void main() {
                gl_Position = vec4(corner, 0.0, 1.0);
                place = (transform * vec4((corner.x + 1.0) / 2.0, part * 0.5 * (1.0 - corner.y), 0.0, 1.0)).xy;
            }
        """

        // Brightness on the scale that video uses, 16 to 235, which the subtitle thresholds expect.
        private const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            varying highp vec2 place;
            uniform samplerExternalOES frame;
            void main() {
                float grey = dot(texture2D(frame, place).rgb, vec3(0.2126, 0.7152, 0.0722));
                gl_FragColor = vec4(vec3(grey * 0.859 + 0.063), 1.0);
            }
        """
    }
}
