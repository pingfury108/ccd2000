package com.ccd2000.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ccd2000.capture.PhotoLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val GalleryBg = Color(0xFF0E0E10)
private val GalleryDim = Color(0xFF8A8A92)

/** 应用内简易相册:网格 -> 全屏,覆盖在相机 UI 之上 */
@Composable
fun PhotoGalleryOverlay(
    viewing: Uri?,
    onView: (Uri) -> Unit,
    onClosePhoto: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val photos by produceState<List<Uri>?>(null) {
        value = withContext(Dispatchers.IO) { PhotoLibrary.queryPhotos(context) }
    }

    BackHandler {
        if (viewing != null) onClosePhoto() else onClose()
    }

    Box(Modifier.fillMaxSize().background(GalleryBg)) {
        val current = viewing
        if (current != null) {
            val list = photos.orEmpty()
            FullscreenPager(
                photos = list,
                initial = list.indexOf(current).coerceAtLeast(0),
                onClose = onClosePhoto,
            )
        } else {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "PHOTOS",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(Modifier.weight(1f))
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "close",
                        tint = GalleryDim,
                        modifier = Modifier.clickable(onClick = onClose),
                    )
                }

                val list = photos
                when {
                    list == null -> CenterText("加载中…")
                    list.isEmpty() -> CenterText("还没有照片")
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(list) { uri ->
                            GridThumb(uri, onView)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CenterText(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text = text, color = GalleryDim, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun GridThumb(uri: Uri, onView: (Uri) -> Unit) {
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            PhotoLibrary.decode(context, uri, 360)?.asImageBitmap()
        }
    }
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .background(Color(0xFF1C1C20))
            .clickable { onView(uri) },
    ) {
        thumb?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun FullscreenPager(photos: List<Uri>, initial: Int, onClose: () -> Unit) {
    if (photos.isEmpty()) {
        Box(Modifier.fillMaxSize().clickable(onClick = onClose))
        return
    }
    val pagerState = rememberPagerState(initialPage = initial) { photos.size }
    HorizontalPager(
        state = pagerState,
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onClose),
    ) { page ->
        FullscreenPhotoPage(photos[page])
    }
}

@Composable
private fun FullscreenPhotoPage(uri: Uri) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            PhotoLibrary.decode(context, uri, 1600)?.asImageBitmap()
        }
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(text = "加载中…", color = GalleryDim, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
        }
    }
}
