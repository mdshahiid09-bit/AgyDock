package com.agydock.shahid.core.env

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class ResolvedArtifact(
    val url: String,
    val label: String,
    val expectedSha256: String? = null,
    val contentLength: Long = -1L
)

/**
 * Dynamically resolves official Ubuntu arm64 rootfs and Termux bootstrap download URLs
 * at runtime with HEAD verification and ordered fallback mirrors.
 */
object RootfsUrlResolver {

    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val UBUNTU_MIRRORS = listOf(
        "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/" to "Ubuntu 24.04 arm64 rootfs",
        "https://cdimage.ubuntu.com/ubuntu-base/releases/22.04/release/" to "Ubuntu 22.04 arm64 rootfs"
    )

    suspend fun resolveTermuxBootstrapCandidates(
        arch: String = "aarch64",
        onLog: (String) -> Unit = {}
    ): List<ResolvedArtifact> = withContext(Dispatchers.IO) {
        val candidates = mutableListOf<ResolvedArtifact>()

        // 1. GitHub Releases API: latest
        runCatching {
            val body = httpGetText("https://api.github.com/repos/termux/termux-packages/releases/latest")
            if (body != null) {
                extractTermuxAssetFromReleaseJson(body, arch)?.let { candidates.add(it) }
            }
        }.onFailure { onLog("GitHub latest API lookup failed: ${it.message}") }

        // 2. GitHub Releases API: recent releases list
        if (candidates.isEmpty()) {
            runCatching {
                val body = httpGetText("https://api.github.com/repos/termux/termux-packages/releases?per_page=5")
                if (body != null) {
                    val arr = jsonParser.parseToJsonElement(body).jsonArray
                    for (elem in arr) {
                        extractTermuxAssetFromReleaseJson(elem.toString(), arch)?.let {
                            candidates.add(it)
                        }
                    }
                }
            }.onFailure { onLog("GitHub releases list lookup failed: ${it.message}") }
        }

        // 3. Direct latest redirect fallback
        candidates.add(
            ResolvedArtifact(
                url = "https://github.com/termux/termux-packages/releases/latest/download/bootstrap-$arch.zip",
                label = "Termux Bootstrap ($arch) [latest redirect]"
            )
        )

        verifyCandidatesWithHead(candidates, onLog)
    }

    suspend fun resolveUbuntuRootfsCandidates(
        onLog: (String) -> Unit = {}
    ): List<ResolvedArtifact> = withContext(Dispatchers.IO) {
        val candidates = mutableListOf<ResolvedArtifact>()

        for ((baseUrl, label) in UBUNTU_MIRRORS) {
            runCatching {
                onLog("Checking mirror: $baseUrl")
                val html = httpGetText(baseUrl)
                if (html != null) {
                    val fileName = parseLatestUbuntuBaseFilename(html)
                    if (fileName != null) {
                        val shaMap = httpGetText("${baseUrl}SHA256SUMS")?.let { parseSha256Sums(it) }.orEmpty()
                        candidates.add(
                            ResolvedArtifact(
                                url = "$baseUrl$fileName",
                                label = "$label ($fileName)",
                                expectedSha256 = shaMap[fileName]
                            )
                        )
                    }
                }
            }.onFailure { onLog("Mirror check failed ($baseUrl): ${it.message}") }
        }

        verifyCandidatesWithHead(candidates, onLog)
    }

    internal fun parseLatestUbuntuBaseFilename(html: String): String? {
        val matches = Regex("""ubuntu-base-\d+\.\d+(?:\.\d+)?-base-arm64\.tar\.gz""")
            .findAll(html)
            .map { it.value }
            .distinct()
            .toList()
        if (matches.isEmpty()) return null
        return matches.maxWithOrNull { a, b -> compareVersionStrings(a, b) }
    }

    internal fun parseSha256Sums(content: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        content.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            val parts = trimmed.split(Regex("\\s+"), limit = 2)
            if (parts.size == 2 && parts[0].length == 64) {
                val name = parts[1].removePrefix("*").trim()
                map[name] = parts[0].lowercase()
            }
        }
        return map
    }

    internal fun extractTermuxAssetFromReleaseJson(jsonStr: String, arch: String): ResolvedArtifact? {
        val obj = jsonParser.parseToJsonElement(jsonStr).jsonObject
        val assets = obj["assets"]?.jsonArray ?: return null
        val targetName = "bootstrap-$arch.zip"
        for (elem in assets) {
            val asset = runCatching { elem.jsonObject }.getOrNull() ?: continue
            if (asset["name"]?.jsonPrimitive?.contentOrNull == targetName) {
                val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val size = asset["size"]?.jsonPrimitive?.longOrNull ?: -1L
                if (url.isNotBlank()) {
                    return ResolvedArtifact(
                        url = url,
                        label = "Termux Bootstrap ($arch)",
                        contentLength = size
                    )
                }
            }
        }
        return null
    }

    private fun verifyCandidatesWithHead(
        candidates: List<ResolvedArtifact>,
        onLog: (String) -> Unit
    ): List<ResolvedArtifact> {
        val verified = mutableListOf<ResolvedArtifact>()
        for (candidate in candidates) {
            val headLen = headContentLength(candidate.url)
            if (headLen != null) {
                verified.add(candidate.copy(contentLength = if (headLen > 0) headLen else candidate.contentLength))
            } else {
                onLog("HEAD check failed for ${candidate.url}, skipping")
            }
        }
        // If all HEAD requests failed (e.g. proxy blocks HEAD), still return candidates so GET can try
        return verified.ifEmpty { candidates }
    }

    private fun headContentLength(url: String): Long? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "AgyDock-Android/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.contentLength() ?: -1L else null
            }
        }.getOrNull()
    }

    private fun httpGetText(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "AgyDock-Android/1.0")
            .header("Accept", "application/vnd.github+json, text/html, text/plain")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }

    private fun compareVersionStrings(a: String, b: String): Int {
        val numsA = Regex("""\d+""").findAll(a).map { it.value.toIntOrNull() ?: 0 }.toList()
        val numsB = Regex("""\d+""").findAll(b).map { it.value.toIntOrNull() ?: 0 }.toList()
        for (i in 0 until maxOf(numsA.size, numsB.size)) {
            val va = numsA.getOrElse(i) { 0 }
            val vb = numsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return a.compareTo(b)
    }
}
