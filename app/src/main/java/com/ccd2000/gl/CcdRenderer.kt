package com.ccd2000.gl

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.Surface
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import com.ccd2000.data.ShaderParams
import kotlinx.coroutines.CompletableDeferred
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * GL 线程上的 CCD 渲染器。
 * 预览:相机帧(OES 外部纹理) -> 色彩管线 -> 屏幕
 * 拍照:解码后的 Bitmap(2D 纹理) -> 同一色彩管线 -> FBO -> glReadPixels
 */
class CcdRenderer : GLSurfaceView.Renderer, SurfaceTexture.OnFrameAvailableListener {

    /** GL 上下文就绪后的回调(主线程),用于触发相机绑定 */
    var onGlReady: (() -> Unit)? = null

    @Volatile
    var glView: GLSurfaceView? = null

    private var programOes = 0
    private var program2d = 0
    private var oesTexId = 0
    private var lutTexId = 0

    private var surfaceTexture: SurfaceTexture? = null
    private var cameraSurface: Surface? = null
    private var pendingRequest: SurfaceRequest? = null
    private val glReady = CountDownLatch(1)

    private val texMatrix = FloatArray(16)
    private val flipYMatrix = FloatArray(16)

    @Volatile
    private var pendingLut: Bitmap? = null

    @Volatile
    private var params = ShaderParams()

    @Volatile
    private var frameAvailable = false

    // 来自 SurfaceRequest.transformationInfo,当前预览不做旋转,仅保留字段备查
    @Volatile
    private var rotationDegrees = 0

    private var noiseSeed = 0f
    private var surfaceWidth = 1
    private var surfaceHeight = 1

    private val quadPos: FloatBuffer = floatBufferOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val quadTex: FloatBuffer = floatBufferOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

    fun surfaceProvider(): Preview.SurfaceProvider = Preview.SurfaceProvider { request ->
        onSurfaceRequest(request)
    }

    private fun onSurfaceRequest(request: SurfaceRequest) {
        val st = surfaceTexture
        val surface = cameraSurface
        if (st == null || surface == null) {
            pendingRequest = request
            return
        }
        st.setDefaultBufferSize(request.resolution.width, request.resolution.height)
        val executor = mainExecutor()
        request.setTransformationInfoListener(executor) { info ->
            rotationDegrees = info.rotationDegrees
        }
        request.provideSurface(surface, executor) {
            request.clearTransformationInfoListener()
        }
    }

    fun setProfile(params: ShaderParams, lut: Bitmap) {
        this.params = params
        this.pendingLut = lut
        glView?.requestRender()
    }

    /** 拍照:在 GL 线程用同一管线离屏渲染全尺寸 Bitmap */
    suspend fun captureStill(src: Bitmap): Bitmap {
        glReady.await()
        val deferred = CompletableDeferred<Bitmap>()
        val view = glView ?: throw IllegalStateException("GLSurfaceView not attached")
        view.queueEvent {
            try {
                deferred.complete(renderOffscreen(src))
            } catch (t: Throwable) {
                deferred.completeExceptionally(t)
            }
        }
        return deferred.await()
    }

    override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
        programOes = GlUtil.buildProgram(Shaders.VERTEX, Shaders.FRAGMENT_OES)
        program2d = GlUtil.buildProgram(Shaders.VERTEX, Shaders.FRAGMENT_2D)
        oesTexId = GlUtil.createExternalTexture()
        lutTexId = GlUtil.createTexture2D()

        Matrix.setIdentityM(flipYMatrix, 0)
        Matrix.translateM(flipYMatrix, 0, 0f, 1f, 0f)
        Matrix.scaleM(flipYMatrix, 0, 1f, -1f, 1f)

        val st = SurfaceTexture(oesTexId)
        st.setOnFrameAvailableListener(this)
        surfaceTexture = st
        cameraSurface = Surface(st)
        glReady.countDown()

        pendingRequest?.let { onSurfaceRequest(it) }
        pendingRequest = null
        onGlReady?.invoke()
    }

    override fun onSurfaceChanged(unused: GL10?, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(unused: GL10?) {
        pendingLut?.let {
            GlUtil.uploadBitmap(lutTexId, it)
            pendingLut = null
        }

        val st = surfaceTexture ?: return
        if (frameAvailable) {
            st.updateTexImage()
            frameAvailable = false
            noiseSeed += 1f
        }
        st.getTransformMatrix(texMatrix)

        // 零旋转:buffer 原样上屏,仅应用 SurfaceTexture 的采样变换(翻转/裁剪校正)
        GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
        draw(programOes, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId, texMatrix, surfaceWidth, surfaceHeight)
    }

    override fun onFrameAvailable(st: SurfaceTexture) {
        frameAvailable = true
        glView?.requestRender()
    }

    private fun renderOffscreen(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height

        val srcTex = GlUtil.createTexture2D()
        GlUtil.uploadBitmap(srcTex, src)

        val outTex = GlUtil.createTexture2D()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, outTex)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)

        val fbos = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, outTex, 0)
        check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) {
            "framebuffer incomplete"
        }

        GLES30.glViewport(0, 0, w, h)
        draw(program2d, GLES30.GL_TEXTURE_2D, srcTex, flipYMatrix, w, h)
        GLES30.glFinish()

        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDeleteFramebuffers(1, fbos, 0)
        GLES30.glDeleteTextures(1, intArrayOf(srcTex, outTex), 0)
        GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)

        // glReadPixels 自下而上,翻转为正向 Bitmap
        val pixels = IntArray(w * h)
        buf.rewind()
        buf.asIntBuffer().get(pixels)
        val flipped = IntArray(w * h)
        for (row in 0 until h) {
            System.arraycopy(pixels, row * w, flipped, (h - 1 - row) * w, w)
        }
        return Bitmap.createBitmap(flipped, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun draw(program: Int, texTarget: Int, texId: Int, matrix: FloatArray, w: Int, h: Int) {
        GLES30.glUseProgram(program)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(texTarget, texId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uImageTexture"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lutTexId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uLutTexture"), 1)

        val p = params
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(program, "uTexMatrix"), 1, false, matrix, 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSaturation"), p.saturation)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uContrast"), p.contrast)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBloomIntensity"), p.bloomIntensity)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBloomThreshold"), p.bloomThreshold)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uNoiseIntensity"), p.noiseIntensity)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSharpenAmount"), p.sharpenAmount)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uNoiseSeed"), noiseSeed)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uTexelSize"), 1f / w, 1f / h)

        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, quadPos)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, quadTex)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    private fun mainExecutor(): Executor {
        var mainLooper = android.os.Handler(android.os.Looper.getMainLooper())
        return Executor { r -> mainLooper.post(r) }
    }

    private fun floatBufferOf(vararg values: Float): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply { put(values); position(0) }
}
