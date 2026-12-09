package com.agydock.shahid.core.env

import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class CommandResult(
    val exitCode: Int,
    val output: String,
    val durationMs: Long
)

data class EnvDiagnostics(
    val arch: String,
    val targetSdk: Int,
    val prefixExists: Boolean,
    val rootfsExists: Boolean,
    val glibcPresent: Boolean,
    val prootAvailable: Boolean,
    val agyInstalled: Boolean,
    val agyVersion: String?,
    val pathEnv: String
)

/**
 * Manages downloading, verifying, extracting, and executing commands inside AgyDock's
 * on-device Linux environment (Termux bootstrap + optional glibc rootfs via proot).
 */
object LinuxEnvironmentManager {

    // Official Termux bootstrap (arm64) & Ubuntu/Debian rootfs release URLs
    const val TERMUX_BOOTSTRAP_URL =
        "https://github.com/termux/termux-packages/releases/latest/download/bootstrap-aarch64.zip"
    const val UBUNTU_ROOTFS_URL =
        "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.1-base-arm64.tar.gz"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private val _installerState = MutableStateFlow<InstallerState>(InstallerState.Idle)
    val installerState: StateFlow<InstallerState> = _installerState.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    fun log(message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _logs.value = (_logs.value + "[$ts] $message").takeLast(400)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun isBaseInstalled(context: Context): Boolean {
        val bin = EnvPaths.binDir(context)
        val hasShell = File(bin, "sh").exists() ||
            File(bin, "bash").exists() ||
            File(bin, "dash").exists()
        val hasRootfsShell = File(EnvPaths.rootfsDir(context), "bin/bash").exists() ||
            File(EnvPaths.rootfsDir(context), "bin/sh").exists()
        return hasShell || hasRootfsShell
    }

    fun isRootfsInstalled(context: Context): Boolean {
        val rootfs = EnvPaths.rootfsDir(context)
        return File(rootfs, "bin/bash").exists() || File(rootfs, "usr/bin/env").exists()
    }

    fun isAgyInstalled(context: Context): Boolean {
        val agy = EnvPaths.agyBinary(context)
        if (agy.exists() && agy.length() > 0) return true
        val rootfsAgy = File(EnvPaths.rootfsDir(context), "root/.local/bin/agy")
        return rootfsAgy.exists() && rootfsAgy.length() > 0
    }

    suspend fun install(context: Context, option: EnvInstallOption): Boolean = withContext(Dispatchers.IO) {
        EnvPaths.ensureBaseDirs(context)
        val tmpDir = EnvPaths.tmpDir(context)
        val tempDownload = File(tmpDir, "env_download.tmp")
        if (tempDownload.exists()) tempDownload.delete()

        try {
            when (option) {
                is EnvInstallOption.MinimalBootstrap -> {
                    log("Starting minimal Termux bootstrap install...")
                    downloadFile(
                        url = TERMUX_BOOTSTRAP_URL,
                        dest = tempDownload,
                        label = "Termux Bootstrap (arm64)",
                        expectedFallbackBytes = 35L * 1024 * 1024
                    )
                    _installerState.value = InstallerState.Extracting("Extracting Termux bootstrap...", 0.1f, 0)
                    FileInputStream(tempDownload).use { fis ->
                        val count = ArchiveExtractor.extractTermuxBootstrapZip(fis, EnvPaths.prefixDir(context)) { n ->
                            _installerState.value = InstallerState.Extracting("Extracting Termux bootstrap...", 0.5f, n)
                        }
                        log("Extracted $count files into ${EnvPaths.prefixDir(context).absolutePath}")
                    }
                }

                is EnvInstallOption.AutoFull -> {
                    log("Starting full Linux environment install...")
                    // 1. Termux bootstrap base
                    downloadFile(
                        url = TERMUX_BOOTSTRAP_URL,
                        dest = tempDownload,
                        label = "Termux Bootstrap (arm64)",
                        expectedFallbackBytes = 35L * 1024 * 1024
                    )
                    _installerState.value = InstallerState.Extracting("Extracting base bootstrap...", 0.2f, 0)
                    FileInputStream(tempDownload).use { fis ->
                        ArchiveExtractor.extractTermuxBootstrapZip(fis, EnvPaths.prefixDir(context)) { n ->
                            _installerState.value = InstallerState.Extracting("Extracting base bootstrap...", 0.35f, n)
                        }
                    }
                    tempDownload.delete()

                    // 2. Ubuntu/Debian arm64 glibc rootfs
                    downloadFile(
                        url = UBUNTU_ROOTFS_URL,
                        dest = tempDownload,
                        label = "Ubuntu 24.04 arm64 rootfs",
                        expectedFallbackBytes = 35L * 1024 * 1024
                    )
                    _installerState.value = InstallerState.Extracting("Extracting Ubuntu arm64 rootfs...", 0.5f, 0)
                    val rootfsDir = EnvPaths.rootfsDir(context)
                    val count = ArchiveExtractor.extractTarArchive(
                        archiveFile = tempDownload,
                        targetDir = rootfsDir,
                        isXz = false,
                        isGz = true
                    ) { n ->
                        _installerState.value = InstallerState.Extracting("Extracting Ubuntu arm64 rootfs...", 0.8f, n)
                    }
                    configureRootfsDns(rootfsDir)
                    log("Extracted $count rootfs files into ${rootfsDir.absolutePath}")
                }

                is EnvInstallOption.LocalArchive -> {
                    val uri = Uri.parse(option.uriString)
                    log("Importing local archive from $uri")
                    _installerState.value = InstallerState.Extracting("Copying local archive...", 0.1f, 0)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tempDownload).use { out ->
                            input.copyTo(out, 64 * 1024)
                        }
                    } ?: error("Could not open selected archive")

                    val uriLower = option.uriString.lowercase(Locale.US)
                    val rootfsDir = EnvPaths.rootfsDir(context)
                    val count = when {
                        uriLower.endsWith(".tar.xz") || uriLower.endsWith(".txz") ->
                            ArchiveExtractor.extractTarArchive(tempDownload, rootfsDir, isXz = true, isGz = false)
                        uriLower.endsWith(".tar.gz") || uriLower.endsWith(".tgz") ->
                            ArchiveExtractor.extractTarArchive(tempDownload, rootfsDir, isXz = false, isGz = true)
                        else -> {
                            FileInputStream(tempDownload).use { fis ->
                                ArchiveExtractor.extractTermuxBootstrapZip(fis, EnvPaths.prefixDir(context))
                            }
                        }
                    }
                    if (rootfsDir.exists()) configureRootfsDns(rootfsDir)
                    log("Imported $count files from local archive")
                }
            }

            tempDownload.delete()
            _installerState.value = InstallerState.Completed("Linux environment is ready")
            true
        } catch (e: Exception) {
            tempDownload.delete()
            val msg = e.message ?: "Installation failed"
            log("Error: $msg")
            _installerState.value = InstallerState.Error(msg, canRetry = true)
            false
        }
    }

    private fun configureRootfsDns(rootfsDir: File) {
        val etcDir = File(rootfsDir, "etc")
        if (!etcDir.exists()) etcDir.mkdirs()
        val resolv = File(etcDir, "resolv.conf")
        if (!resolv.exists()) {
            resolv.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        }
    }

    private fun downloadFile(
        url: String,
        dest: File,
        label: String,
        expectedFallbackBytes: Long
    ) {
        if (dest.exists()) dest.delete()
        log("Downloading $label from $url")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "AgyDock-Android/${Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64"}")
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("Download failed (HTTP ${response.code}) for $label")
            }
            val body = response.body ?: error("Empty response body for $label")
            val total = body.contentLength().takeIf { it > 0 } ?: expectedFallbackBytes
            var downloaded = 0L
            val startMs = System.currentTimeMillis()
            var lastUiMs = startMs
            val buffer = ByteArray(64 * 1024)

            FileOutputStream(dest).use { out ->
                body.byteStream().use { input ->
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        out.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastUiMs > 120) {
                            val elapsedSec = ((now - startMs).coerceAtLeast(1)) / 1000.0
                            val speedBytes = (downloaded / elapsedSec).toLong()
                            val fraction = (downloaded.toFloat() / total.toFloat()).coerceIn(0.01f, 0.99f)
                            _installerState.value = InstallerState.Downloading(
                                label = label,
                                bytesDownloaded = downloaded,
                                totalBytes = total,
                                progress = fraction,
                                speedText = "${formatBytes(speedBytes)}/s"
                            )
                            lastUiMs = now
                        }
                    }
                }
            }
            log("Downloaded $label (${formatBytes(downloaded)})")
        }
    }

    suspend fun installAgyCli(context: Context): CommandResult = withContext(Dispatchers.IO) {
        _installerState.value = InstallerState.InstallingAgy("Installing Node.js & agy CLI...", 0.3f)
        val cmd = buildString {
            append("export HOME=\"${EnvPaths.homeDir(context).absolutePath}\" && ")
            append("mkdir -p \"\$HOME/.local/bin\" && ")
            append("if command -v apt-get >/dev/null 2>&1; then apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq curl bash git nodejs npm ca-certificates; fi && ")
            append("curl -fsSL https://antigravity.google/cli/install.sh | bash && ")
            append("\"\$HOME/.local/bin/agy\" --version")
        }
        val result = executeCommand(context, cmd, timeoutSeconds = 300) { line ->
            log(line)
        }
        if (result.exitCode == 0) {
            _installerState.value = InstallerState.Completed("agy installed: ${result.output.lines().lastOrNull().orEmpty()}")
        } else {
            _installerState.value = InstallerState.Error("agy install failed (exit ${result.exitCode}): ${result.output.takeLast(300)}")
        }
        result
    }

    suspend fun checkAgyVersion(context: Context): String? = withContext(Dispatchers.IO) {
        val agy = EnvPaths.agyBinary(context)
        if (!agy.exists()) return@withContext null
        val res = executeCommand(context, "\"${agy.absolutePath}\" --version", timeoutSeconds = 15)
        if (res.exitCode == 0) {
            res.output.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !it.startsWith("ERROR:") }
        } else {
            null
        }
    }

    fun collectDiagnostics(context: Context, agyVersion: String?): EnvDiagnostics {
        val path = buildPathEnv(context)
        return EnvDiagnostics(
            arch = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            targetSdk = context.applicationInfo.targetSdkVersion,
            prefixExists = EnvPaths.prefixDir(context).exists(),
            rootfsExists = isRootfsInstalled(context),
            glibcPresent = File(EnvPaths.glibcDir(context), "lib/ld-linux-aarch64.so.1").exists() ||
                File(EnvPaths.rootfsDir(context), "lib/aarch64-linux-gnu/libc.so.6").exists(),
            prootAvailable = EnvPaths.prootBinary(context) != null,
            agyInstalled = isAgyInstalled(context),
            agyVersion = agyVersion,
            pathEnv = path
        )
    }

    fun buildPathEnv(context: Context): String {
        val localBin = EnvPaths.localBinDir(context).absolutePath
        val bin = EnvPaths.binDir(context).absolutePath
        return "$localBin:$bin:$bin/applets:/usr/local/bin:/usr/bin:/bin:/system/bin"
    }

    fun buildProcessEnvironment(context: Context): Map<String, String> {
        val prefix = EnvPaths.prefixDir(context).absolutePath
        val home = EnvPaths.homeDir(context).absolutePath
        val tmp = EnvPaths.tmpDir(context).absolutePath
        return mapOf(
            "PREFIX" to prefix,
            "HOME" to home,
            "PATH" to buildPathEnv(context),
            "TMPDIR" to tmp,
            "TERM" to "xterm-256color",
            "LANG" to "en_US.UTF-8",
            "LC_ALL" to "en_US.UTF-8"
        )
    }

    fun resolveShellCommand(context: Context, command: String): List<String> {
        val proot = EnvPaths.prootBinary(context)
        val rootfs = EnvPaths.rootfsDir(context)
        if (proot != null && isRootfsInstalled(context)) {
            val home = EnvPaths.homeDir(context).absolutePath
            return listOf(
                proot.absolutePath,
                "-0",
                "-r", rootfs.absolutePath,
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-b", "$home:$home",
                "-w", home,
                "/bin/sh", "-c", command
            )
        }
        val bash = File(EnvPaths.binDir(context), "bash")
        val sh = File(EnvPaths.binDir(context), "sh")
        val shell = when {
            bash.exists() && bash.canExecute() -> bash.absolutePath
            sh.exists() && sh.canExecute() -> sh.absolutePath
            else -> "/system/bin/sh"
        }
        return listOf(shell, "-c", command)
    }

    suspend fun executeCommand(
        context: Context,
        command: String,
        workingDir: File = EnvPaths.projectsDir(context),
        timeoutSeconds: Long = 60,
        onLine: ((String) -> Unit)? = null
    ): CommandResult = withContext(Dispatchers.IO) {
        EnvPaths.ensureBaseDirs(context)
        val startMs = System.currentTimeMillis()
        val pb = ProcessBuilder(resolveShellCommand(context, command))
        if (workingDir.exists()) pb.directory(workingDir)
        pb.environment().apply {
            remove("LD_PRELOAD")
            putAll(buildProcessEnvironment(context))
        }
        pb.redirectErrorStream(true)

        try {
            val process = pb.start()
            val out = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    out.appendLine(line)
                    onLine?.invoke(line!!)
                }
            }
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            val duration = System.currentTimeMillis() - startMs
            if (!finished) {
                process.destroyForcibly()
                out.appendLine("[Timed out after ${timeoutSeconds}s]")
                CommandResult(124, out.toString().trim(), duration)
            } else {
                CommandResult(process.exitValue(), out.toString().trim(), duration)
            }
        } catch (e: Exception) {
            CommandResult(-1, e.message ?: "Execution error", System.currentTimeMillis() - startMs)
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
