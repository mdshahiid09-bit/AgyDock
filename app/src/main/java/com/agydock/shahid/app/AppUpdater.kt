package com.agydock.shahid.app

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.agydock.shahid.core.env.EnvPaths
import com.agydock.shahid.core.env.ResumableDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class ReleaseUpdateInfo(
    val latestTag: String,
    val apkDownloadUrl: String?,
    val apkFileName: String?,
    val expectedSha256: String?,
    val releaseNotes: String,
    val isNewer: Boolean
)

object AppUpdater {
    private const val RELEASES_API =
        "https://api.github.com/repos/mdshahiid09-bit/AgyDock/releases/latest"

    private val client = OkHttpClient()

    suspend fun checkForUpdate(currentVersion: String): Result<ReleaseUpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(RELEASES_API)
                .header("Accept", "application/vnd.github+json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("GitHub API HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").trim()
                val notes = json.optString("body", "")
                val assets = json.optJSONArray("assets")
                var apkUrl: String? = null
                var apkName: String? = null
                var shaSumsUrl: String? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name", "")
                        val url = a.optString("browser_download_url", "")
                        if (name == "SHA256SUMS.txt" && url.isNotBlank()) {
                            shaSumsUrl = url
                        } else if (name.endsWith(".apk")) {
                            if (apkUrl == null || !name.contains("debug", ignoreCase = true)) {
                                apkUrl = url
                                apkName = name
                            }
                        }
                    }
                }
                val expectedSha = if (shaSumsUrl != null && apkName != null) {
                    fetchExpectedSha256(shaSumsUrl, apkName)
                } else null

                val cleanLatest = tag.removePrefix("v")
                val cleanCurrent = currentVersion.removeSuffix("-debug").removePrefix("v")
                val isNewer = cleanLatest.isNotBlank() && cleanLatest != cleanCurrent
                ReleaseUpdateInfo(tag, apkUrl, apkName, expectedSha, notes, isNewer)
            }
        }
    }

    private fun fetchExpectedSha256(shaSumsUrl: String, fileName: String): String? {
        return runCatching {
            val req = Request.Builder().url(shaSumsUrl).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val text = resp.body?.string().orEmpty()
                text.lineSequence().firstNotNullOfOrNull { line ->
                    val parts = line.trim().split(Regex("\\s+"), limit = 2)
                    if (parts.size == 2 && parts[1].removePrefix("*").trim() == fileName && parts[0].length == 64) {
                        parts[0].lowercase()
                    } else null
                }
            }
        }.getOrNull()
    }

    suspend fun downloadAndInstallApk(
        context: Context,
        url: String,
        expectedSha256: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            EnvPaths.ensureBaseDirs(context)
            val apkFile = File(EnvPaths.tmpDir(context), "agydock-update.apk")
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
                val body = resp.body ?: error("Empty APK body")
                FileOutputStream(apkFile).use { out ->
                    body.byteStream().copyTo(out)
                }
            }
            if (!expectedSha256.isNullOrBlank()) {
                val actual = ResumableDownloader.computeSha256(apkFile)
                if (!actual.equals(expectedSha256, ignoreCase = true)) {
                    apkFile.delete()
                    error("APK checksum mismatch (expected ${expectedSha256.take(12)}..., got ${actual.take(12)}...)")
                }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
        }
    }
}
