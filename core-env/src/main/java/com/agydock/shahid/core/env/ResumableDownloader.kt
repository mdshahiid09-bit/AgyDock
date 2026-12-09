package com.agydock.shahid.core.env

import android.os.Build
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class DownloadProgress(
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val progress: Float,
    val speedText: String
)

/**
 * Resumable HTTP downloader using `.part` files, HTTP Range resume, exponential backoff retries,
 * free-space validation, and SHA-256 verification.
 */
object ResumableDownloader {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    fun checkFreeSpace(targetDir: File, requiredBytes: Long): Boolean {
        val usable = targetDir.usableSpace
        return usable <= 0L || usable >= requiredBytes
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { fis ->
            var read: Int
            while (fis.read(buf).also { read = it } != -1) {
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun downloadWithResume(
        candidates: List<ResolvedArtifact>,
        destFile: File,
        expectedFallbackBytes: Long,
        onLog: (String) -> Unit,
        onProgress: (DownloadProgress) -> Unit
    ) {
        if (candidates.isEmpty()) {
            throw IOException("No reachable download mirrors found. Check your internet connection.")
        }

        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        var lastError: Throwable? = null

        for (artifact in candidates) {
            val expectedSize = artifact.contentLength.takeIf { it > 0 } ?: expectedFallbackBytes
            val parent = destFile.parentFile ?: destFile
            if (!checkFreeSpace(parent, expectedSize * 2)) {
                val neededMb = (expectedSize * 2) / (1024 * 1024)
                val availMb = parent.usableSpace / (1024 * 1024)
                throw IOException("Not enough free storage: need ~${neededMb} MB, have ${availMb} MB free.")
            }

            var attempt = 0
            while (attempt < 3) {
                attempt++
                try {
                    onLog("Trying ${artifact.label} (attempt $attempt/3): ${artifact.url}")
                    downloadSingleAttempt(artifact, partFile, expectedSize, onLog, onProgress)

                    // Verify SHA-256 if published
                    if (!artifact.expectedSha256.isNullOrBlank()) {
                        onLog("Verifying SHA-256 checksum...")
                        val actual = computeSha256(partFile)
                        if (!actual.equals(artifact.expectedSha256, ignoreCase = true)) {
                            partFile.delete()
                            throw IOException("Checksum mismatch for ${artifact.label}: expected ${artifact.expectedSha256.take(12)}..., got ${actual.take(12)}...")
                        }
                        onLog("SHA-256 verified.")
                    }

                    if (destFile.exists()) destFile.delete()
                    if (!partFile.renameTo(destFile)) {
                        partFile.copyTo(destFile, overwrite = true)
                        partFile.delete()
                    }
                    return
                } catch (e: Exception) {
                    lastError = e
                    onLog("Download error (${artifact.label}): ${friendlyError(e)}")
                    if (e.message?.contains("HTTP 404") == true) {
                        // Dead mirror: move to next mirror immediately
                        partFile.delete()
                        break
                    }
                    if (attempt < 3) {
                        val backoffMs = 1500L * attempt
                        onLog("Retrying in ${backoffMs / 1000.0}s...")
                        delay(backoffMs)
                    }
                }
            }
        }

        throw IOException(friendlyError(lastError ?: IOException("All download mirrors failed")))
    }

    private fun downloadSingleAttempt(
        artifact: ResolvedArtifact,
        partFile: File,
        expectedFallbackBytes: Long,
        onLog: (String) -> Unit,
        onProgress: (DownloadProgress) -> Unit
    ) {
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        val reqBuilder = Request.Builder()
            .url(artifact.url)
            .header("User-Agent", "AgyDock-Android/${Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64"}")
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 416) {
                // Range not satisfiable -> restart cleanly
                partFile.delete()
                throw IOException("Server rejected range (HTTP 416); restarting")
            }
            if (!resp.isSuccessful && resp.code != 206) {
                throw IOException("HTTP ${resp.code} from ${artifact.url}")
            }

            val isResume = resp.code == 206 && existingBytes > 0L
            if (!isResume && existingBytes > 0L) {
                onLog("Server ignored Range; restarting download from 0")
            } else if (isResume) {
                onLog("Resuming download from ${formatBytes(existingBytes)}")
            }

            val body = resp.body ?: throw IOException("Empty response body")
            val contentLen = body.contentLength()
            val totalBytes = when {
                isResume && contentLen > 0 -> existingBytes + contentLen
                contentLen > 0 -> contentLen
                else -> expectedFallbackBytes
            }

            var downloaded = if (isResume) existingBytes else 0L
            val startMs = System.currentTimeMillis()
            var lastUiMs = startMs
            val sessionStartBytes = downloaded
            val buffer = ByteArray(64 * 1024)

            FileOutputStream(partFile, isResume).use { out ->
                body.byteStream().use { input ->
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        out.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastUiMs > 120) {
                            val elapsedSec = ((now - startMs).coerceAtLeast(1)) / 1000.0
                            val speedBytes = ((downloaded - sessionStartBytes) / elapsedSec).toLong()
                            val fraction = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0.01f, 0.99f)
                            onProgress(
                                DownloadProgress(
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes,
                                    progress = fraction,
                                    speedText = "${formatBytes(speedBytes)}/s"
                                )
                            )
                            lastUiMs = now
                        }
                    }
                }
            }
        }
    }

    private fun friendlyError(e: Throwable): String {
        val msg = e.message ?: e.javaClass.simpleName
        return when {
            e is UnknownHostException -> "No internet or DNS resolution failed ($msg)"
            msg.contains("ENOSPC", ignoreCase = true) || msg.contains("No space left", ignoreCase = true) ->
                "Device storage is full"
            else -> msg
        }
    }

    internal fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
