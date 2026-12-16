package com.dashkotlin.data

import com.google.gson.JsonParser
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Периодичность автоматической проверки обновлений на GitHub. */
enum class UpdateCheckInterval(val code: String, val intervalMillis: Long?) {
    EVERY_LAUNCH("every_launch", 0L),
    DAILY("daily", 24L * 60L * 60L * 1000L),
    WEEKLY("weekly", 7L * 24L * 60L * 60L * 1000L),
    MONTHLY("monthly", 30L * 24L * 60L * 60L * 1000L),
    NEVER("never", null);

    fun isDue(lastCheckedAt: Long, now: Long = System.currentTimeMillis()): Boolean {
        val interval = intervalMillis ?: return false
        if (interval == 0L) return true
        return lastCheckedAt <= 0L || now - lastCheckedAt >= interval
    }

    companion object {
        fun fromCode(code: String?): UpdateCheckInterval =
            entries.firstOrNull { it.code == code } ?: EVERY_LAUNCH
    }
}

data class UpdateSettings(
    val interval: UpdateCheckInterval = UpdateCheckInterval.EVERY_LAUNCH,
    val lastCheckedAt: Long = 0L
)

data class AppUpdateInfo(
    val version: String,
    val releaseName: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val downloadUrl: String,
    val assetName: String,
    val sizeBytes: Long,
    val sha256: String?
)

/** Проверка релизов на GitHub и скачивание APK из последнего релиза. */
class GithubUpdateClient(private val httpClient: OkHttpClient) {

    fun fetchLatestApkRelease(): AppUpdateInfo? {
        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "DashKotlin-Android")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("GitHub returned HTTP ${response.code}")
            }
            val body = response.body?.string()
                ?: throw IOException("Empty GitHub response")
            return parseLatestRelease(body)
        }
    }

    fun parseLatestRelease(json: String): AppUpdateInfo? {
        val root = JsonParser.parseString(json).asJsonObject
        fun String?.clean(): String = this?.trim().orEmpty()
        fun optString(name: String): String {
            val element = root.get(name) ?: return ""
            return if (element.isJsonNull) "" else element.asString.clean()
        }

        val tag = optString("tag_name")
        val assets = root.getAsJsonArray("assets") ?: return null
        val apkAssets = assets.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val obj = element.asJsonObject
            fun assetString(name: String): String {
                val value = obj.get(name) ?: return ""
                return if (value.isJsonNull) "" else value.asString.clean()
            }
            val name = assetString("name")
            val url = assetString("browser_download_url")
            if (name.isBlank() || url.isBlank() || !name.endsWith(".apk", ignoreCase = true)) {
                return@mapNotNull null
            }
            val digest = assetString("digest").removePrefix("sha256:").trim().ifBlank { null }
            Triple(name, url, digest)
        }
        val chosen = apkAssets.firstOrNull { it.first.startsWith("DashKotlin-", ignoreCase = true) }
            ?: apkAssets.firstOrNull()
            ?: return null

        val assetVersion = Regex("""DashKotlin-(\d+(?:\.\d+)*)\.apk""", RegexOption.IGNORE_CASE)
            .find(chosen.first)
            ?.groupValues
            ?.getOrNull(1)
        val version = assetVersion ?: tag.removePrefix("v").trim()

        val sizeElement = assets.firstOrNull { element ->
            element.isJsonObject &&
                element.asJsonObject.get("name")?.asString?.equals(chosen.first, ignoreCase = true) == true
        }?.asJsonObject?.get("size")
        val sizeBytes = try {
            sizeElement?.asLong ?: -1L
        } catch (_: Exception) {
            -1L
        }

        return AppUpdateInfo(
            version = version,
            releaseName = optString("name").ifBlank { tag },
            releaseNotes = optString("body"),
            releaseUrl = optString("html_url"),
            downloadUrl = chosen.second,
            assetName = chosen.first,
            sizeBytes = sizeBytes,
            sha256 = chosen.third
        )
    }

    suspend fun downloadApk(
        info: AppUpdateInfo,
        target: File,
        onProgress: (Float?) -> Unit
    ): File = suspendCancellableCoroutine { continuation ->
        target.parentFile?.mkdirs()
        val request = Request.Builder()
            .url(info.downloadUrl)
            .header("User-Agent", "DashKotlin-Android")
            .get()
            .build()
        val call: Call = httpClient.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!response.isSuccessful) {
                            throw IOException("GitHub returned HTTP ${response.code}")
                        }
                        val body = response.body
                            ?: throw IOException("Empty GitHub response")
                        val digest = MessageDigest.getInstance("SHA-256")
                        var downloaded = 0L
                        body.byteStream().use { input ->
                            target.outputStream().use { output ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    if (!continuation.isActive) return@use
                                    digest.update(buffer, 0, read)
                                    output.write(buffer, 0, read)
                                    downloaded += read.toLong()
                                    val total = body.contentLength()
                                    onProgress(
                                        if (total > 0) downloaded.toFloat() / total.toFloat() else null
                                    )
                                }
                            }
                        }
                        if (!continuation.isActive) {
                            target.delete()
                            return
                        }
                        if (info.sizeBytes > 0 && downloaded != info.sizeBytes) {
                            target.delete()
                            throw IOException("Downloaded APK has unexpected size")
                        }
                        val expectedDigest = info.sha256
                        if (!expectedDigest.isNullOrBlank()) {
                            val actualDigest = digest.digest()
                                .joinToString("") { "%02x".format(it) }
                            if (!actualDigest.equals(expectedDigest, ignoreCase = true)) {
                                target.delete()
                                throw IOException("Downloaded APK checksum mismatch")
                            }
                        }
                        if (continuation.isActive) {
                            continuation.resume(target)
                        }
                    }
                } catch (e: Exception) {
                    target.delete()
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                }
            }
        })
    }

    companion object {
        const val REPOSITORY = "blvckjxck/Dashkotlin"
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/$REPOSITORY/releases/latest"
        const val RELEASES_PAGE_URL = "https://github.com/$REPOSITORY/releases/latest"

        fun parseVersionParts(value: String): List<Int> {
            val match = Regex("""\d+(?:\.\d+)*""").find(value) ?: return emptyList()
            return match.value.split('.').mapNotNull { it.toIntOrNull() }
        }

        fun compareVersions(candidate: String, current: String): Int {
            val candidateParts = parseVersionParts(candidate)
            val currentParts = parseVersionParts(current)
            val length = maxOf(candidateParts.size, currentParts.size)
            for (index in 0 until length) {
                val candidatePart = candidateParts.getOrElse(index) { 0 }
                val currentPart = currentParts.getOrElse(index) { 0 }
                if (candidatePart != currentPart) {
                    return candidatePart.compareTo(currentPart)
                }
            }
            return 0
        }

        fun isNewerVersion(candidate: String, current: String): Boolean =
            compareVersions(candidate, current) > 0
    }
}
