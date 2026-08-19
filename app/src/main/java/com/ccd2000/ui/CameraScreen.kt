package com.ccd2000.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.opengl.GLSurfaceView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccd2000.capture.DotFont
import com.ccd2000.data.CameraProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val LcdFrame = Color(0xFF2B2B30)
private val LcdFrameEdge = Color(0xFF0D0D0F)
private val Back = Color(0xFF17171A)
private val Accent = Color(0xFFFF9900)
private val DimText = Color(0xFF8A8A92)

@Composable
fun CameraScreen(vm: MainViewModel, host: CameraHost) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(state.message) {
        state.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.consumeMessage()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Back)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        // 顶部:机型名 + 闪光灯
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = state.current?.name ?: "CCD2000",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = state.current?.let { "EST. ${it.releaseYear}" } ?: "",
                    color = DimText,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.weight(1f))
            // 闪光灯:图标按钮,循环 AUTO -> ON -> OFF
            Box(
                modifier = Modifier
                    .border(1.dp, Accent, RoundedCornerShape(4.dp))
                    .clickable { host.toggleFlash() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = when (state.flashMode) {
                        ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn
                        ImageCapture.FLASH_MODE_OFF -> Icons.Default.FlashOff
                        else -> Icons.Default.FlashAuto
                    },
                    contentDescription = "flash",
                    tint = Accent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // LCD 拟物预览框
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LcdFrame, RoundedCornerShape(6.dp))
                    .border(2.dp, LcdFrameEdge, RoundedCornerShape(6.dp))
                    .padding(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                        .background(Color.Black),
                ) {
                    AndroidView(
                        factory = { ctx -> host.createGlView(ctx) },
                        modifier = Modifier.fillMaxSize(),
                    )
                    PixelGridOverlay(Modifier.fillMaxSize())
                    LiveTimestampOverlay(
                        profile = state.current,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 机型切换条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.profiles.forEach { profile ->
                val selected = profile.id == state.current?.id
                Text(
                    text = profile.shortName,
                    color = if (selected) Color.Black else DimText,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .background(
                            if (selected) Accent else Color(0xFF26262B),
                            RoundedCornerShape(4.dp),
                        )
                        .clickable { host.selectProfile(profile) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // 底部:相册 | 快门 | 翻转镜头
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                GalleryButton(
                    uri = state.lastPhotoUri,
                    onClick = { host.openGallery() },
                )
            }
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .border(3.dp, Color(0xFF3A3A40), CircleShape)
                    .padding(7.dp)
                    .background(
                        if (state.capturing) Color(0xFF7A5200) else Accent,
                        CircleShape,
                    )
                    .alpha(if (state.capturing) 0.6f else 1f)
                    .clickable(enabled = !state.capturing) { host.capture() },
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Cameraswitch,
                    contentDescription = "switch camera",
                    tint = DimText,
                    modifier = Modifier
                        .size(30.dp)
                        .clickable { host.switchCamera() },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/** 最近拍摄缩略图,点击进相册;无照片时显示占位图标 */
@Composable
private fun GalleryButton(uri: Uri?, onClick: () -> Unit) {
    val context = LocalContext.current
    val thumbnail by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            uri?.let {
                runCatching {
                    context.contentResolver.openInputStream(it)?.use { ins ->
                        val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                        BitmapFactory.decodeStream(ins, null, opts)?.asImageBitmap()
                    }
                }.getOrNull()
            }
        }
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .border(1.dp, Color(0xFF3A3A40), RoundedCornerShape(6.dp))
            .background(Color(0xFF26262B), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = thumbnail
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "last photo",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                imageVector = Icons.Default.PhotoLibrary,
                contentDescription = "gallery",
                tint = DimText,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** 微弱像素网格,模拟早期 LCD 颗粒感 */
@Composable
private fun PixelGridOverlay(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.alpha(0.06f)) {
        val step = 6.dp.toPx()
        var x = 0f
        while (x < size.width) {
            drawLine(Color.Black, Offset(x, 0f), Offset(x, size.height), 1f)
            x += step
        }
        var y = 0f
        while (y < size.height) {
            drawLine(Color.Black, Offset(0f, y), Offset(size.width, y), 1f)
            y += step
        }
    }
}

/** 预览层实时时间戳 */
@Composable
private fun LiveTimestampOverlay(profile: CameraProfile?, modifier: Modifier = Modifier) {
    if (profile == null || !profile.timeStamp.enabled) return
    var tick by remember { mutableStateOf(0L) }
    LaunchedEffect(profile.id) {
        while (true) {
            tick = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    Canvas(modifier = modifier) {
        tick // 触发每秒重绘
        drawIntoCanvas { canvas ->
            DotFont.draw(
                canvas = canvas.nativeCanvas,
                text = DotFont.formatText(profile.timeStamp),
                colorHex = profile.timeStamp.colorHex,
                right = size.width * 0.94f,
                bottom = size.height * 0.95f,
                pitch = size.width * 0.011f,
            )
        }
    }
}

/** 相机权限申请门控 */
@Composable
fun rememberCameraPermissionGranted(): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted = it }
    return granted to { launcher.launch(Manifest.permission.CAMERA) }
}

/** GLSurfaceView 跟随生命周期 pause/resume */
@Composable
fun GlLifecycleEffect(view: GLSurfaceView?) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, view) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view?.onResume()
                Lifecycle.Event.ON_PAUSE -> view?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}
