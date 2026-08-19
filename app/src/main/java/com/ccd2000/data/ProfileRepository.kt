package com.ccd2000.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

class ProfileRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun loadProfiles(): List<CameraProfile> = withContext(Dispatchers.IO) {
        val dir = "camera_profiles"
        val files = context.assets.list(dir).orEmpty().filter { it.endsWith(".json") }.sorted()
        files.map { file ->
            val text = context.assets.open("$dir/$file").bufferedReader().use { it.readText() }
            json.decodeFromString<CameraProfile>(text)
        }
    }

    suspend fun loadLut(path: String): Bitmap = withContext(Dispatchers.IO) {
        context.assets.open(path).use { BitmapFactory.decodeStream(it) }
    }
}
