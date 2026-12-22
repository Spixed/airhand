package app.airhand.android.ui.session

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** 归一化设备坐标（NDC）矩形边界（OpenGL 坐标系：左下 `(-1,-1)`，右上 `(+1,+1)`）。 */
data class NdcRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/**
 * 将视图像素坐标的内容矩形映射到 OpenGL NDC 浮点坐标。
 * 视图宽高或矩形宽高非正数时返回 `null`。
 */
internal fun computeNdcRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    viewW: Int,
    viewH: Int,
): NdcRect? {
    if (viewW <= 0 || viewH <= 0 || right <= left || bottom <= top) return null
    val vw = viewW.toFloat()
    val vh = viewH.toFloat()
    return NdcRect(
        left = 2f * left / vw - 1f,
        top = 1f - 2f * top / vh,
        right = 2f * right / vw - 1f,
        bottom = 1f - 2f * bottom / vh,
    )
}

/**
 * 全屏固定 `SurfaceView` 的独立 OpenGL ES 2.0 渲染器（通过 `SurfaceTexture` OES 纹理显示解码画面）。
 *
 * * 全部 EGL14 / OpenGL ES 2.0 调用严格在独立的 `airhand-gl` 线程执行；
 * * 解码器输出到内部的 [decoderSurface]，每帧通过 `updateTexImage()` + `getTransformMatrix()`
 *   自动保留硬件解码器的 `crop-left/right/top/bottom` 裁剪信息（AV1 `<1080p` 无绿边）；
 * * 双指缩放/平移仅更新浮点 NDC 顶点并合并到单次绘制，无 `requestLayout` 与整像素抽动，
 *   远端静止时仍可按屏幕原生刷新率重绘最新纹理帧；
 * * `onSurfaceDestroyed` 先通知 `onDecoderSurface(null)` 再同步销毁 `EGLSurface`（最多等待 500ms），
 *   避免切后台/回前台竞态闪退或花屏；
 * * 若 EGL 初始化失败，自动回退为直接将 `holder.surface` 交给 `onDecoderSurface`。
 */
class GlSurfaceRenderer(
    private val onDecoderSurface: (Surface?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val glThread = HandlerThread("airhand-gl").apply { start() }
    private val glHandler = Handler(glThread.looper)

    private val released = AtomicBoolean(false)
    private val surfaceGen = AtomicInteger(0)
    private val drawPending = AtomicBoolean(false)
    private val frameAvailable = AtomicBoolean(false)

    @Volatile
    private var ndcRect: NdcRect? = null

    @Volatile
    private var targetFps = 60

    @Volatile
    private var currentWindowSurface: Surface? = null

    @Volatile
    private var eglFailed = false

    // 以下状态仅在 GL 线程读写
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var oesTextureId = 0
    private var aPositionLoc = -1
    private var aTexCoordLoc = -1
    private var uTexMatrixLoc = -1
    private var uTextureLoc = -1
    private var surfaceTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null
    private var hasFrame = false
    private var viewportW = 0
    private var viewportH = 0

    private val stMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val posCoords = FloatArray(8)
    private val posBuffer: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val texBuffer: FloatBuffer = ByteBuffer.allocateDirect(TEX_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(TEX_COORDS)
            position(0)
        }

    private val drawRunnable = Runnable {
        drawPending.set(false)
        renderFrame()
    }

    /**
     * 更新内容矩形（主线程可高频调用，内部合并绘制请求避免 120Hz 触摸积压）。
     */
    fun setContentRect(left: Float, top: Float, right: Float, bottom: Float, viewW: Int, viewH: Int) {
        val next = computeNdcRect(left, top, right, bottom, viewW, viewH) ?: return
        ndcRect = next
        if (!eglFailed) scheduleDraw()
    }

    /**
     * 更新目标帧率提示并透传给显示层 `holder.surface`（适配 LTPO 动态刷新率）。
     */
    fun setTargetFps(fps: Int) {
        val clamped = fps.coerceIn(1, 120)
        targetFps = clamped
        applyWindowFrameRate(currentWindowSurface, clamped)
    }

    private fun applyWindowFrameRate(surface: Surface?, fps: Int) {
        if (surface != null && surface.isValid && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                surface.setFrameRate(fps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            }
        }
    }

    fun onSurfaceCreated(holder: SurfaceHolder) {
        if (released.get()) return
        val windowSurface = holder.surface ?: return
        if (!windowSurface.isValid) return
        val gen = surfaceGen.incrementAndGet()
        currentWindowSurface = windowSurface
        applyWindowFrameRate(windowSurface, targetFps)
        if (eglFailed) {
            postDecoderSurface(windowSurface, gen)
            return
        }
        glHandler.post {
            if (surfaceGen.get() != gen || released.get() || !windowSurface.isValid) return@post
            try {
                ensureGlInitialized()
                destroyWindowSurfaceInternal()
                val cfg = eglConfig ?: error("EGLConfig missing")
                val surfaceAttrs = intArrayOf(EGL14.EGL_NONE)
                val ws = EGL14.eglCreateWindowSurface(eglDisplay, cfg, windowSurface, surfaceAttrs, 0)
                if (ws == null || ws === EGL14.EGL_NO_SURFACE) {
                    error("eglCreateWindowSurface failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
                }
                eglSurface = ws
                if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                    error("eglMakeCurrent failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
                }
                EGL14.eglSwapInterval(eglDisplay, 1)
                val frame = holder.surfaceFrame
                if (frame.width() > 0 && frame.height() > 0) {
                    viewportW = frame.width()
                    viewportH = frame.height()
                    GLES20.glViewport(0, 0, viewportW, viewportH)
                }
                if (surfaceGen.get() != gen || released.get()) {
                    destroyWindowSurfaceInternal()
                    return@post
                }
                postDecoderSurface(decoderSurface, gen)
                scheduleDraw()
            } catch (e: Exception) {
                Log.w(TAG, "EGL init failed, falling back to direct SurfaceView surface", e)
                releaseGlInternal()
                eglFailed = true
                if (surfaceGen.get() == gen && !released.get() && windowSurface.isValid) {
                    postDecoderSurface(windowSurface, gen)
                }
            }
        }
    }

    fun onSurfaceChanged(holder: SurfaceHolder, width: Int, height: Int) {
        if (released.get() || eglFailed || width <= 0 || height <= 0) return
        glHandler.post {
            if (released.get() || eglSurface === EGL14.EGL_NO_SURFACE) return@post
            viewportW = width
            viewportH = height
            GLES20.glViewport(0, 0, width, height)
            renderFrame()
        }
    }

    fun onSurfaceDestroyed(holder: SurfaceHolder) {
        val gen = surfaceGen.incrementAndGet()
        currentWindowSurface = null
        // 先在主线程同步解绑解码输出面（同时令队列内任何过期非空回调失效），再同步销毁 EGLSurface
        postDecoderSurface(null, gen)
        if (eglFailed || released.get()) return
        runOnGlSync {
            destroyWindowSurfaceInternal()
        }
    }

    fun release() {
        val gen = surfaceGen.incrementAndGet()
        currentWindowSurface = null
        if (!released.compareAndSet(false, true)) return
        postDecoderSurface(null, gen)
        runOnGlSync {
            glHandler.removeCallbacks(drawRunnable)
            drawPending.set(false)
            releaseGlInternal()
        }
        glThread.quitSafely()
    }

    private fun postDecoderSurface(surface: Surface?, gen: Int) {
        fun dispatch() {
            if (surface == null) {
                if (surfaceGen.get() == gen) onDecoderSurface(null)
            } else if (surfaceGen.get() == gen && !released.get()) {
                onDecoderSurface(surface)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dispatch()
        } else {
            main.post { dispatch() }
        }
    }

    private fun scheduleDraw() {
        if (released.get()) return
        if (drawPending.compareAndSet(false, true)) {
            glHandler.post(drawRunnable)
        }
    }

    private fun runOnGlSync(block: () -> Unit) {
        if (Looper.myLooper() == glThread.looper) {
            block()
            return
        }
        if (!glThread.isAlive) return
        val latch = CountDownLatch(1)
        val posted = glHandler.post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        if (posted) {
            runCatching { latch.await(SYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        }
    }

    private fun ensureGlInitialized() {
        if (eglDisplay !== EGL14.EGL_NO_DISPLAY && eglContext !== EGL14.EGL_NO_CONTEXT && decoderSurface != null) {
            return
        }
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display === EGL14.EGL_NO_DISPLAY) error("eglGetDisplay returned EGL_NO_DISPLAY")
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            error("eglInitialize failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
        }
        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
            error("eglChooseConfig failed")
        }
        val cfg = configs[0] ?: error("EGLConfig is null")
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val ctx = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (ctx == null || ctx === EGL14.EGL_NO_CONTEXT) {
            error("eglCreateContext failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
        }
        eglDisplay = display
        eglConfig = cfg
        eglContext = ctx

        // 用临时 pbuffer 确保在编译 shader 与创建 OES 纹理时存在 current context
        val pbufAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        val tempSurface = EGL14.eglCreatePbufferSurface(display, cfg, pbufAttribs, 0)
        if (tempSurface == null || tempSurface === EGL14.EGL_NO_SURFACE) {
            error("eglCreatePbufferSurface failed")
        }
        try {
            if (!EGL14.eglMakeCurrent(display, tempSurface, tempSurface, ctx)) {
                error("eglMakeCurrent(pbuffer) failed")
            }
            program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            aPositionLoc = GLES20.glGetAttribLocation(program, "aPosition")
            aTexCoordLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
            uTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")
            uTextureLoc = GLES20.glGetUniformLocation(program, "uTexture")

            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            oesTextureId = textures[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val st = SurfaceTexture(oesTextureId)
            st.setOnFrameAvailableListener({
                frameAvailable.set(true)
                scheduleDraw()
            }, glHandler)
            surfaceTexture = st
            decoderSurface = Surface(st)
            hasFrame = false
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, tempSurface)
        }
    }

    private fun renderFrame() {
        if (released.get() || eglDisplay === EGL14.EGL_NO_DISPLAY || eglSurface === EGL14.EGL_NO_SURFACE) return
        if (EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW) !== eglSurface) {
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return
        }
        if (frameAvailable.getAndSet(false)) {
            val st = surfaceTexture
            if (st != null) {
                runCatching {
                    st.updateTexImage()
                    st.getTransformMatrix(stMatrix)
                    hasFrame = true
                }.onFailure { e ->
                    Log.w(TAG, "updateTexImage failed: $e")
                }
            }
        }
        if (viewportW > 0 && viewportH > 0) {
            GLES20.glViewport(0, 0, viewportW, viewportH)
        }
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        val rect = ndcRect
        if (hasFrame && rect != null && program != 0 && oesTextureId != 0) {
            posCoords[0] = rect.left;  posCoords[1] = rect.bottom
            posCoords[2] = rect.right; posCoords[3] = rect.bottom
            posCoords[4] = rect.left;  posCoords[5] = rect.top
            posCoords[6] = rect.right; posCoords[7] = rect.top
            posBuffer.clear()
            posBuffer.put(posCoords)
            posBuffer.position(0)
            texBuffer.position(0)

            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES20.glUniform1i(uTextureLoc, 0)
            GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, stMatrix, 0)

            GLES20.glEnableVertexAttribArray(aPositionLoc)
            GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, posBuffer)
            GLES20.glEnableVertexAttribArray(aTexCoordLoc)
            GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, texBuffer)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(aPositionLoc)
            GLES20.glDisableVertexAttribArray(aTexCoordLoc)
        }

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun destroyWindowSurfaceInternal() {
        if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface !== EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
        }
    }

    private fun releaseGlInternal() {
        val hadCurrent = if (eglDisplay !== EGL14.EGL_NO_DISPLAY && eglContext !== EGL14.EGL_NO_CONTEXT) {
            if (eglSurface !== EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
            } else {
                false
            }
        } else {
            false
        }
        runCatching { decoderSurface?.release() }
        decoderSurface = null
        runCatching {
            surfaceTexture?.setOnFrameAvailableListener(null)
            surfaceTexture?.release()
        }
        surfaceTexture = null
        hasFrame = false

        if (hadCurrent) {
            if (oesTextureId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
            }
            if (program != 0) {
                GLES20.glDeleteProgram(program)
            }
        }
        oesTextureId = 0
        program = 0

        if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface !== EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext !== EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        eglConfig = null
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val prog = GLES20.glCreateProgram()
        if (prog == 0) {
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            error("glCreateProgram failed")
        }
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            val info = GLES20.glGetProgramInfoLog(prog)
            GLES20.glDeleteProgram(prog)
            error("glLinkProgram failed: $info")
        }
        return prog
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) error("glCreateShader($type) failed")
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val info = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("glCompileShader($type) failed: $info")
        }
        return shader
    }

    companion object {
        private const val TAG = "airhand"
        private const val SYNC_TIMEOUT_MS = 500L
        private val TEX_COORDS = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f,
        )
        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """
        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTexture;
            varying vec2 vTexCoord;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """
    }
}
