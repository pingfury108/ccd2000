package com.ccd2000.ui

import android.net.Uri
import androidx.camera.core.ImageCapture
import androidx.lifecycle.ViewModel
import com.ccd2000.data.CameraProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class UiState(
    val profiles: List<CameraProfile> = emptyList(),
    val current: CameraProfile? = null,
    val flashMode: Int = ImageCapture.FLASH_MODE_AUTO,
    val capturing: Boolean = false,
    val syncing: Boolean = false,
    val lastPhotoUri: Uri? = null,
    val showGallery: Boolean = false,
    val viewingPhoto: Uri? = null,
    val message: String? = null,
)

class MainViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    fun setProfiles(profiles: List<CameraProfile>) {
        _uiState.update { it.copy(profiles = profiles, current = profiles.firstOrNull()) }
    }

    fun selectProfile(profile: CameraProfile) {
        _uiState.update { it.copy(current = profile) }
    }

    fun setFlashMode(mode: Int) {
        _uiState.update { it.copy(flashMode = mode) }
    }

    fun setCapturing(capturing: Boolean) {
        _uiState.update { it.copy(capturing = capturing) }
    }

    fun setSyncing(syncing: Boolean) {
        _uiState.update { it.copy(syncing = syncing) }
    }

    fun setLastPhoto(uri: Uri) {
        _uiState.update { it.copy(lastPhotoUri = uri) }
    }

    fun openGalleryView() {
        _uiState.update { it.copy(showGallery = true, viewingPhoto = null) }
    }

    fun closeGallery() {
        _uiState.update { it.copy(showGallery = false, viewingPhoto = null) }
    }

    fun viewPhoto(uri: Uri) {
        _uiState.update { it.copy(viewingPhoto = uri) }
    }

    fun closePhoto() {
        _uiState.update { it.copy(viewingPhoto = null) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(message = message) }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }
}
