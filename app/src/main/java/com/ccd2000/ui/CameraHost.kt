package com.ccd2000.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.LifecycleOwner
import com.ccd2000.camera.CameraController
import com.ccd2000.capture.PhotoSaver
import com.ccd2000.data.CameraProfile
import com.ccd2000.data.ProfileRepository
import com.ccd2000.gl.CcdRenderer
import com.ccd2000.sync.ProfileSyncManager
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
    private val syncManager = ProfileSyncManager(context)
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
        loadLatestPhoto()
        syncProfiles()
    }

    /** 同步远端相机包并加载;首次无网时列表为空,由 UI 提供重试入口 */
    fun syncProfiles() {
        scope.launch {
            vm.setSyncing(true)
            val result = syncManager.sync()
            val profiles = repo.loadProfiles()
            vm.setProfiles(profiles)
            vm.setSyncing(false)
            profiles.firstOrNull()?.let { selectProfile(it) }
            when (result) {
                is ProfileSyncManager.Result.Updated ->
                    vm.showMessage("相机包已同步(${result.count} 台相机)")
                is ProfileSyncManager.Result.Failed ->
                    if (profiles.isEmpty()) vm.showMessage("相机包同步失败: ${result.error}")
                ProfileSyncManager.Result.UpToDate -> Unit
            }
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
            val lut = lutCache.getOrPut(profile.id) { repo.loadLut(profile) }
            renderer.setProfile(profile.params, lut)
        }
    }

    fun toggleFlash() {
        vm.setFlashMode(controller.toggleFlash())
    }

    fun switchCamera() {
        scope.launch {
            try {
                controller.switchCamera()
            } catch (t: Throwable) {
                vm.showMessage("切换镜头失败: ${t.message}")
            }
        }
    }

    fun openGallery() {
        android.util.Log.i("CameraHost", "openGallery, last=${vm.uiState.value.lastPhotoUri}")
        val uri = vm.uiState.value.lastPhotoUri
        if (uri != null && tryViewPhoto(uri)) return
        // 回退:直接拉起系统相册应用
        for (pkg in listOf("com.miui.gallery", "com.google.android.apps.photos", "com.android.gallery3d")) {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                context.startActivity(intent)
                return
            }
        }
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
        }.onFailure { vm.showMessage("无法打开相册") }
    }

    private fun tryViewPhoto(uri: Uri): Boolean = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "image/jpeg")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
        )
    }.onFailure {
        android.util.Log.w("CameraHost", "tryViewPhoto failed", it)
    }.isSuccess

    /** 启动时加载相册 CCD2000 目录里最新一张照片 */
    private fun loadLatestPhoto() {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val uri = runCatching { queryLatestPhoto() }.getOrNull() ?: return@launch
            vm.setLastPhoto(uri)
        }
    }

    private fun queryLatestPhoto(): Uri? {
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Images.Media._ID)
        val where = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        } else {
            "${MediaStore.Images.Media.DATA} LIKE ?"
        }
        return context.contentResolver.query(
            collection, projection, where, arrayOf("%CCD2000%"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { c ->
            if (c.moveToFirst()) ContentUris.withAppendedId(collection, c.getLong(0)) else null
        }
    }

    fun capture() {
        val profile = vm.uiState.value.current ?: return
        vm.setCapturing(true)
        scope.launch {
            try {
                val raw = controller.takePicture()
                val processed = renderer.captureStill(raw)
                raw.recycle()
                val uri = PhotoSaver.saveJpeg(context, processed)
                vm.setLastPhoto(uri)
                vm.showMessage("已保存到相册")
            } catch (t: Throwable) {
                vm.showMessage("拍照失败: ${t.message}")
            } finally {
                vm.setCapturing(false)
            }
        }
    }
}
