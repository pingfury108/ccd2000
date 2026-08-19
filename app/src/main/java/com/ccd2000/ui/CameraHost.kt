package com.ccd2000.ui

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.LifecycleOwner
import com.ccd2000.camera.CameraController
import com.ccd2000.capture.DotFont
import com.ccd2000.capture.PhotoSaver
import com.ccd2000.data.CameraProfile
import com.ccd2000.data.ProfileRepository
import com.ccd2000.gl.CcdRenderer
import android.view.OrientationEventListener
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 单屏应用的装配点:相机 + GL 渲染 + 落盘,替代 Hilt 手动接线 */
class CameraHost(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val scope: CoroutineScope,
    private val vm: MainViewModel,
) {
    private val renderer = CcdRenderer()
    private val controller = CameraController(context)
    private val repo = ProfileRepository(context)
    private val lutCache = mutableMapOf<String, Bitmap>()

    var glView by mutableStateOf<GLSurfaceView?>(null)
        private set

    private var cameraBound = false
    private var permissionGranted = false

    private val orientationListener = object : OrientationEventListener(context) {
        override fun onOrientationChanged(orientation: Int) {
            if (orientation == ORIENTATION_UNKNOWN) return
            // 量化为 0/90/180/270(90 = 手机左转横握)
            val q = ((orientation + 45) / 90 % 4) * 90
            // 预览无需补偿(UI 锁竖屏,恒定 rotationDegrees 即正);
            // 仅同步 ImageCapture 方向,保证存盘照片 EXIF 跟随物理朝向
            controller.updateCaptureRotation(
                when (q) {
                    90 -> Surface.ROTATION_90
                    180 -> Surface.ROTATION_180
                    270 -> Surface.ROTATION_270
                    else -> Surface.ROTATION_0
                },
            )
        }
    }

    init {
        if (orientationListener.canDetectOrientation()) orientationListener.enable()
        renderer.onGlReady = { ensureCameraBound() }
        scope.launch {
            val profiles = repo.loadProfiles()
            vm.setProfiles(profiles)
            profiles.firstOrNull()?.let { selectProfile(it) }
        }
    }

    fun createGlView(ctx: Context): GLSurfaceView {
        glView?.let { return it }
        val view = GLSurfaceView(ctx).apply {
            setEGLContextClientVersion(3)
            setPreserveEGLContextOnPause(true)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
        renderer.glView = view
        glView = view
        return view
    }

    fun onPermissionGranted() {
        permissionGranted = true
        ensureCameraBound()
    }

    private fun ensureCameraBound() {
        if (cameraBound || !permissionGranted) return
        cameraBound = true
        scope.launch {
            try {
                controller.bind(lifecycleOwner, renderer.surfaceProvider())
            } catch (t: Throwable) {
                cameraBound = false
                vm.showMessage("相机初始化失败: ${t.message}")
            }
        }
    }

    fun selectProfile(profile: CameraProfile) {
        vm.selectProfile(profile)
        scope.launch {
            val lut = lutCache.getOrPut(profile.lutTexturePath) { repo.loadLut(profile.lutTexturePath) }
            renderer.setProfile(profile.params, lut)
        }
    }

    fun toggleFlash() {
        vm.setFlashMode(controller.toggleFlash())
    }

    fun capture() {
        val profile = vm.uiState.value.current ?: return
        vm.setCapturing(true)
        scope.launch {
            try {
                val raw = controller.takePicture()
                val processed = renderer.captureStill(raw)
                raw.recycle()
                val stamped = DotFont.stampOn(processed, profile.timeStamp)
                PhotoSaver.saveJpeg(context, stamped)
                vm.showMessage("已保存到相册")
            } catch (t: Throwable) {
                vm.showMessage("拍照失败: ${t.message}")
            } finally {
                vm.setCapturing(false)
            }
        }
    }
}
