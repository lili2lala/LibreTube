package com.github.libretube.ktv.video

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.github.libretube.ktv.model.KtvHdmiResizeMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * OpenGL ES 2.0 multi-surface video frame broadcaster for single-decode synchronized dual-screen
 * playback (VGA touchscreen mini/fullscreen + HDMI external Presentation simultaneously).
 *
 * A single [ExoPlayer] renders into [inputSurface] backed by an external OES [SurfaceTexture].
 * On every decoded frame, this broadcaster renders the texture into every active registered
 * window [EGLSurface] with aspect-ratio-accurate FIT or ZOOM scaling and zero codec restarts
 * when switching between mini-window, touchscreen fullscreen, and dual-screen HDMI output.
 */
class KtvDualSurfaceVideoBroadcaster(
    private val onFallbackDirectSurfaceChanged: (Surface?) -> Unit = {}
) {
    enum class VideoTarget {
        HDMI,
        VGA_MINI,
        VGA_FULLSCREEN
    }

    private data class OutputSlot(
        var androidSurface: Surface,
        var eglSurface: EGLSurface,
        var width: Int,
        var height: Int,
        var resizeMode: KtvHdmiResizeMode,
        var active: Boolean
    )

    private val glThread = HandlerThread("KtvDualVideoGL").apply { start() }
    private val glHandler = Handler(glThread.looper)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var dummyPbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var programId: Int = 0
    private var oesTextureId: Int = 0
    private var aPositionLoc: Int = -1
    private var aTexCoordLoc: Int = -1
    private var uTexMatrixLoc: Int = -1
    private var uScaleLoc: Int = -1

    private var inputSurfaceTexture: SurfaceTexture? = null
    @Volatile
    private var inputSurface: Surface? = null
    @Volatile
    private var eglReady: Boolean = false
    @Volatile
    private var released: Boolean = false

    private var videoWidth: Int = 16
    private var videoHeight: Int = 9
    private var pixelWidthHeightRatio: Float = 1f
    private var hasFrame: Boolean = false

    private val stMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val outputs = EnumMap<VideoTarget, OutputSlot>(VideoTarget::class.java)
    private val fallbackSurfaces = EnumMap<VideoTarget, Pair<Surface, Boolean>>(VideoTarget::class.java)

    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_VERTICES.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_VERTICES)
            position(0)
        }

    private val texCoordBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_TEX_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_TEX_COORDS)
            position(0)
        }

    init {
        val initLatch = CountDownLatch(1)
        glHandler.post {
            try {
                eglReady = initializeEglAndGl()
            } catch (t: Throwable) {
                Log.e(TAG, "EGL initialization failed; falling back to single direct Surface mode", t)
                eglReady = false
            } finally {
                initLatch.countDown()
            }
        }
        runCatching { initLatch.await(1500, TimeUnit.MILLISECONDS) }
    }

    /**
     * Returns the single input [Surface] to attach to ExoPlayer when EGL broadcasting is active,
     * or the current highest-priority fallback [Surface] if EGL is unavailable.
     */
    fun getPlayerSurface(): Surface? {
        if (eglReady) return inputSurface
        return pickBestFallbackSurface()
    }

    fun isEglBroadcastingActive(): Boolean = eglReady

    fun setOutputSurface(
        target: VideoTarget,
        surface: Surface?,
        width: Int,
        height: Int,
        resizeMode: KtvHdmiResizeMode = KtvHdmiResizeMode.FIT,
        active: Boolean = true
    ) {
        if (released) return
        glHandler.post {
            if (released) return@post
            if (!eglReady) {
                if (surface != null && surface.isValid) {
                    fallbackSurfaces[target] = surface to active
                } else {
                    fallbackSurfaces.remove(target)
                }
                onFallbackDirectSurfaceChanged(pickBestFallbackSurface())
                return@post
            }

            destroySlotInternal(target)

            if (surface == null || !surface.isValid) {
                return@post
            }

            val config = eglConfig ?: return@post
            makeDummyCurrent()
            val windowSurface = runCatching {
                EGL14.eglCreateWindowSurface(
                    eglDisplay,
                    config,
                    surface,
                    intArrayOf(EGL14.EGL_NONE),
                    0
                )
            }.getOrElse {
                Log.w(TAG, "Failed to create EGL window surface for $target", it)
                EGL14.EGL_NO_SURFACE
            }

            if (windowSurface == null || windowSurface == EGL14.EGL_NO_SURFACE) {
                Log.w(TAG, "EGL window surface was invalid for $target")
                return@post
            }

            val slot = OutputSlot(
                androidSurface = surface,
                eglSurface = windowSurface,
                width = width.coerceAtLeast(1),
                height = height.coerceAtLeast(1),
                resizeMode = resizeMode,
                active = active
            )
            outputs[target] = slot

            if (active) {
                if (hasFrame) {
                    renderSlot(slot)
                } else {
                    clearSlotToBlack(slot)
                }
            }
            makeDummyCurrent()
        }
    }

    fun updateOutputSize(target: VideoTarget, width: Int, height: Int) {
        if (released || !eglReady) return
        glHandler.post {
            val slot = outputs[target] ?: return@post
            slot.width = width.coerceAtLeast(1)
            slot.height = height.coerceAtLeast(1)
            if (slot.active) {
                if (hasFrame) renderSlot(slot) else clearSlotToBlack(slot)
                makeDummyCurrent()
            }
        }
    }

    fun updateOutputResizeMode(target: VideoTarget, resizeMode: KtvHdmiResizeMode) {
        if (released || !eglReady) return
        glHandler.post {
            val slot = outputs[target] ?: return@post
            if (slot.resizeMode == resizeMode) return@post
            slot.resizeMode = resizeMode
            if (slot.active && hasFrame) {
                renderSlot(slot)
                makeDummyCurrent()
            }
        }
    }

    fun setTargetActive(target: VideoTarget, active: Boolean) {
        if (released) return
        glHandler.post {
            if (released) return@post
            if (!eglReady) {
                val existing = fallbackSurfaces[target]
                if (existing != null) {
                    fallbackSurfaces[target] = existing.first to active
                    onFallbackDirectSurfaceChanged(pickBestFallbackSurface())
                }
                return@post
            }
            val slot = outputs[target] ?: return@post
            if (slot.active == active) return@post
            slot.active = active
            if (active) {
                if (hasFrame) renderSlot(slot) else clearSlotToBlack(slot)
                makeDummyCurrent()
            }
        }
    }

    /**
     * Synchronously destroys the [EGLSurface] and releases the wrapper [Surface] on the GL thread
     * before the caller's TextureView destroys its underlying SurfaceTexture.
     */
    fun removeOutputSurfaceBlocking(target: VideoTarget) {
        if (released) return
        val latch = CountDownLatch(1)
        val posted = glHandler.post {
            try {
                if (!eglReady) {
                    val removed = fallbackSurfaces.remove(target)
                    onFallbackDirectSurfaceChanged(pickBestFallbackSurface())
                    runCatching { removed?.first?.release() }
                } else {
                    destroySlotInternal(target)
                }
            } finally {
                latch.countDown()
            }
        }
        if (posted) {
            runCatching { latch.await(500, TimeUnit.MILLISECONDS) }
        }
    }

    fun setVideoSize(width: Int, height: Int, pixelRatio: Float = 1f) {
        if (released || width <= 0 || height <= 0) return
        glHandler.post {
            videoWidth = width
            videoHeight = height
            pixelWidthHeightRatio = if (pixelRatio > 0f) pixelRatio else 1f
            if (eglReady && hasFrame) {
                renderAllActiveTargets()
            }
        }
    }

    fun clearFrames() {
        if (released) return
        glHandler.post {
            hasFrame = false
            if (!eglReady) return@post
            outputs.values.forEach { slot ->
                if (slot.active) {
                    clearSlotToBlack(slot)
                }
            }
            makeDummyCurrent()
        }
    }

    private fun pickBestFallbackSurface(): Surface? {
        val priority = listOf(VideoTarget.HDMI, VideoTarget.VGA_FULLSCREEN, VideoTarget.VGA_MINI)
        for (target in priority) {
            val pair = fallbackSurfaces[target]
            if (pair != null && pair.second && pair.first.isValid) {
                return pair.first
            }
        }
        return null
    }

    private fun initializeEglAndGl(): Boolean {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return false

        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false
        eglDisplay = display

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
            numConfigs[0] <= 0 || configs[0] == null
        ) {
            return false
        }
        val config = configs[0]!!
        eglConfig = config

        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            contextAttribs,
            0
        )
        if (context == null || context == EGL14.EGL_NO_CONTEXT) return false
        eglContext = context

        val pbufferAttribs = intArrayOf(
            EGL14.EGL_WIDTH, 1,
            EGL14.EGL_HEIGHT, 1,
            EGL14.EGL_NONE
        )
        val pbuffer = EGL14.eglCreatePbufferSurface(display, config, pbufferAttribs, 0)
        if (pbuffer == null || pbuffer == EGL14.EGL_NO_SURFACE) return false
        dummyPbufferSurface = pbuffer

        if (!makeDummyCurrent()) return false

        programId = createShaderProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        if (programId == 0) return false

        aPositionLoc = GLES20.glGetAttribLocation(programId, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(programId, "aTexCoord")
        uTexMatrixLoc = GLES20.glGetUniformLocation(programId, "uTexMatrix")
        uScaleLoc = GLES20.glGetUniformLocation(programId, "uScale")

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        oesTextureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MIN_FILTER,
            GLES20.GL_LINEAR
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MAG_FILTER,
            GLES20.GL_LINEAR
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_S,
            GLES20.GL_CLAMP_TO_EDGE
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_T,
            GLES20.GL_CLAMP_TO_EDGE
        )

        val st = SurfaceTexture(oesTextureId)
        st.setOnFrameAvailableListener({ onNewVideoFrameAvailable() }, glHandler)
        inputSurfaceTexture = st
        inputSurface = Surface(st)
        return true
    }

    private fun onNewVideoFrameAvailable() {
        if (released || !eglReady) return
        val st = inputSurfaceTexture ?: return
        if (!makeDummyCurrent()) return

        try {
            st.updateTexImage()
            st.getTransformMatrix(stMatrix)
            hasFrame = true
        } catch (t: Throwable) {
            Log.w(TAG, "updateTexImage failed", t)
            return
        }

        renderAllActiveTargets()
    }

    private fun renderAllActiveTargets() {
        if (outputs.isEmpty()) return
        val iterator = outputs.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val slot = entry.value
            if (!slot.active) continue
            if (!slot.androidSurface.isValid) {
                makeDummyCurrent()
                runCatching { EGL14.eglDestroySurface(eglDisplay, slot.eglSurface) }
                runCatching { slot.androidSurface.release() }
                iterator.remove()
                continue
            }
            renderSlot(slot)
        }
        makeDummyCurrent()
    }

    private fun renderSlot(slot: OutputSlot) {
        if (!EGL14.eglMakeCurrent(eglDisplay, slot.eglSurface, slot.eglSurface, eglContext)) {
            return
        }

        val surfaceW = slot.width.coerceAtLeast(1)
        val surfaceH = slot.height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, surfaceW, surfaceH)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        val videoAspect = if (videoWidth > 0 && videoHeight > 0) {
            (videoWidth.toFloat() * pixelWidthHeightRatio) / videoHeight.toFloat()
        } else {
            16f / 9f
        }
        val surfaceAspect = surfaceW.toFloat() / surfaceH.toFloat()

        var scaleX = 1f
        var scaleY = 1f
        if (slot.resizeMode == KtvHdmiResizeMode.ZOOM) {
            if (videoAspect > surfaceAspect) {
                scaleX = videoAspect / surfaceAspect
            } else {
                scaleY = surfaceAspect / videoAspect
            }
        } else {
            // FIT (letterbox / pillarbox preserving full frame without cropping)
            if (videoAspect > surfaceAspect) {
                scaleY = surfaceAspect / videoAspect
            } else {
                scaleX = videoAspect / surfaceAspect
            }
        }

        GLES20.glUseProgram(programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)

        GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, stMatrix, 0)
        GLES20.glUniform2f(uScaleLoc, scaleX, scaleY)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aPositionLoc)
        GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

        texCoordBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aTexCoordLoc)
        GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPositionLoc)
        GLES20.glDisableVertexAttribArray(aTexCoordLoc)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

        EGL14.eglSwapBuffers(eglDisplay, slot.eglSurface)
    }

    private fun clearSlotToBlack(slot: OutputSlot) {
        if (!slot.androidSurface.isValid) return
        if (!EGL14.eglMakeCurrent(eglDisplay, slot.eglSurface, slot.eglSurface, eglContext)) return
        GLES20.glViewport(0, 0, slot.width.coerceAtLeast(1), slot.height.coerceAtLeast(1))
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        EGL14.eglSwapBuffers(eglDisplay, slot.eglSurface)
    }

    private fun destroySlotInternal(target: VideoTarget) {
        val existing = outputs.remove(target) ?: return
        makeDummyCurrent()
        runCatching { EGL14.eglDestroySurface(eglDisplay, existing.eglSurface) }
        runCatching { existing.androidSurface.release() }
    }

    private fun makeDummyCurrent(): Boolean {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY ||
            eglContext == EGL14.EGL_NO_CONTEXT ||
            dummyPbufferSurface == EGL14.EGL_NO_SURFACE
        ) {
            return false
        }
        return EGL14.eglMakeCurrent(eglDisplay, dummyPbufferSurface, dummyPbufferSurface, eglContext)
    }

    private fun createShaderProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        if (vertexShader == 0) return 0
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        if (fragmentShader == 0) {
            GLES20.glDeleteShader(vertexShader)
            return 0
        }
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)
        if (linkStatus[0] != GLES20.GL_TRUE) {
            Log.e(TAG, "Program link failed: ${GLES20.glGetProgramInfoLog(program)}")
            GLES20.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            Log.e(TAG, "Shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    companion object {
        private const val TAG = "KtvDualVideoBroadcaster"

        private val QUAD_VERTICES = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )

        private val QUAD_TEX_COORDS = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )

        private const val VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            uniform vec2 uScale;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition.x * uScale.x, aPosition.y * uScale.y, 0.0, 1.0);
                vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """
    }
}
