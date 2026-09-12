package com.ccd2000.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.ccd2000.sync.RemoteIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

/** 从本地下载目录(filesDir/profiles)读取相机包;无网首次启动时为空 */
class ProfileRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }
    private val rootDir: File get() = File(context.filesDir, "profiles")

    suspend fun loadProfiles(): List<CameraProfile> = withContext(Dispatchers.IO) {
        val indexFile = File(rootDir, "index.json")
        if (!indexFile.exists()) return@withContext emptyList()
        val index = runCatching {
            json.decodeFromString<RemoteIndex>(indexFile.readText())
        }.getOrNull() ?: return@withContext emptyList()

        // 以 index 的顺序为准
        index.profiles.mapNotNull { entry ->
            val f = File(rootDir, entry.profile)
            if (!f.exists()) return@mapNotNull null
            runCatching { json.decodeFromString<CameraProfile>(f.readText()) }.getOrNull()
        }
    }

    suspend fun loadLut(profile: CameraProfile): Bitmap = withContext(Dispatchers.IO) {
        File(rootDir, "${profile.id}/${profile.lutTexturePath}").inputStream().use {
            BitmapFactory.decodeStream(it)
        }
    }
}
