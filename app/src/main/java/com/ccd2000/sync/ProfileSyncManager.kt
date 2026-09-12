package com.ccd2000.sync

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

@Serializable
data class RemoteIndex(
    val schemaVersion: Int = 1,
    val packVersion: Int,
    val profiles: List<RemoteProfile>,
)

@Serializable
data class RemoteProfile(
    val id: String,
    val profile: String,
    val profileSha256: String,
    val lut: String,
    val lutSha256: String,
)

/** 从 GitHub(jsDelivr CDN)同步相机包到 filesDir/profiles */
class ProfileSyncManager(private val context: Context) {

    sealed class Result {
        data object UpToDate : Result()
        data class Updated(val count: Int) : Result()
        data class Failed(val error: String) : Result()
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val rootDir: File get() = File(context.filesDir, "profiles")

    companion object {
        private const val SUPPORTED_SCHEMA = 1
        private val BASES = listOf(
            // jsDelivr @latest 解析到最新 git tag,不可变缓存
            "https://cdn.jsdelivr.net/gh/pingfury108/ccd2000@latest/profiles/",
            // 兜底:raw 按 main 分支,始终最新但国内不稳
            "https://raw.githubusercontent.com/pingfury108/ccd2000/main/profiles/",
        )
    }

    suspend fun sync(): Result = withContext(Dispatchers.IO) {
        var lastError = "unknown"
        for (base in BASES) {
            try {
                return@withContext syncFrom(base)
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
            }
        }
        Result.Failed(lastError)
    }

    private fun syncFrom(base: String): Result {
        val indexBytes = fetch(base + "index.json")
        val index = json.decodeFromString<RemoteIndex>(indexBytes.decodeToString())
        check(index.schemaVersion <= SUPPORTED_SCHEMA) { "相机包格式过新,请升级 App" }

        val localIndex = File(rootDir, "index.json")
        if (localIndex.exists()) {
            val local = runCatching {
                json.decodeFromString<RemoteIndex>(localIndex.readText())
            }.getOrNull()
            if (local != null && local.packVersion >= index.packVersion) return Result.UpToDate
        }

        // 全量下载到临时目录,全部校验通过后原子替换
        val tmp = File(context.filesDir, "profiles.tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        try {
            for (p in index.profiles) {
                val profileBytes = fetch(base + p.profile)
                check(sha256(profileBytes) == p.profileSha256) { "${p.id} profile 校验失败" }
                val lutBytes = fetch(base + p.lut)
                check(sha256(lutBytes) == p.lutSha256) { "${p.id} LUT 校验失败" }
                File(tmp, p.profile).apply { parentFile?.mkdirs(); writeBytes(profileBytes) }
                File(tmp, p.lut).apply { parentFile?.mkdirs(); writeBytes(lutBytes) }
            }
            File(tmp, "index.json").writeBytes(indexBytes)
            rootDir.deleteRecursively()
            check(tmp.renameTo(rootDir)) { "激活相机包失败" }
            return Result.Updated(index.profiles.size)
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun fetch(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.instanceFollowRedirects = true
        try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
