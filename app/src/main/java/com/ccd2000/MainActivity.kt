package com.ccd2000

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccd2000.ui.CameraHost
import com.ccd2000.ui.CameraScreen
import com.ccd2000.ui.GlLifecycleEffect
import com.ccd2000.ui.MainViewModel
import com.ccd2000.ui.rememberCameraPermissionGranted

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: MainViewModel = viewModel()
            val scope = rememberCoroutineScope()
            val lifecycleOwner = LocalLifecycleOwner.current
            val context = androidx.compose.ui.platform.LocalContext.current
            val host = remember { CameraHost(context, lifecycleOwner, scope, vm) }
            val (granted, requestPermission) = rememberCameraPermissionGranted()

            LaunchedEffect(granted) {
                if (granted) host.onPermissionGranted() else requestPermission()
            }

            GlLifecycleEffect(host.glView)
            CameraScreen(vm, host)
        }
    }
}
