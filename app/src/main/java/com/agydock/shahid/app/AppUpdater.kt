package com.agydock.shahid.app

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.agydock.shahid.core.env.EnvPaths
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
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name", "")
                        if (name.endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url", null)
                            if (!name.contains("debug", ignoreCase = true)) break
                        }
                    }
                }
                val cleanLatest = tag.removePrefix("v")
                val cleanCurrent = currentVersion.removeSuffix("-debug").removePrefix("v")
                val isNewer = cleanLatest.isNotBlank() && cleanLatest != cleanCurrent
                ReleaseUpdateInfo(tag, apkUrl, notes, isNewer)
            }
        }
    }

    suspend fun downloadAndInstallApk(context: Context, url: String): Result<Unit> = withContext(Dispatchers.IO) {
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
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
        }
    }
}
