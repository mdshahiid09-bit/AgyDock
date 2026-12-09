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
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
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
    val androidVersion: String,
    val targetSdk: Int,
    val freeSpaceMb: Long,
    val prefixExists: Boolean,
    val rootfsExists: Boolean,
    val glibcPresent: Boolean,
    val prootAvailable: Boolean,
    val busyboxAvailable: Boolean,
    val dnsOk: Boolean,
    val agyInstalled: Boolean,
    val agyVersion: String?,
    val pathEnv: String
) {
    fun toShareableReport(logs: List<String>): String = buildString {
        appendLine("AgyDock Environment Diagnostics")
        appendLine("Arch: $arch | Android: $androidVersion | targetSdk: $targetSdk")
        appendLine("Free Space: ${freeSpaceMb} MB")
        appendLine("Prefix: $prefixExists | Rootfs: $rootfsExists | glibc: $glibcPresent")
        appendLine("proot: $prootAvailable | busybox: $busyboxAvailable | DNS: $dnsOk")
        appendLine("agy installed: $agyInstalled | agy version: ${agyVersion ?: "N/A"}")
        appendLine("PATH: $pathEnv")
        appendLine("--- Last ${logs.size} log lines ---")
        logs.takeLast(200).forEach { appendLine(it) }
    }
}

/**
 * Manages downloading, verifying, extracting, provisioning, and repairing AgyDock's
 * on-device Linux environment (Termux bootstrap + Ubuntu arm64 glibc rootfs under proot).
 */
object LinuxEnvironmentManager {

    const val AGY_INSTALLER_URL = "https://antigravity.google/cli/install.sh"

    private val _installerState = MutableStateFlow<InstallerState>(InstallerState.Idle)
    val installerState: StateFlow<InstallerState> = _installerState.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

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
        return hasShell || isRootfsInstalled(context)
    }

    fun isRootfsInstalled(context: Context): Boolean {
        val rootfs = EnvPaths.rootfsDir(context)
        return File(rootfs, "bin/bash").exists() ||
            File(rootfs, "bin/sh").exists() ||
            File(rootfs, "usr/bin/env").exists()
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

        try {
            when (option) {
                is EnvInstallOption.MinimalBootstrap -> {
                    val destZip = File(tmpDir, "bootstrap-aarch64.zip")
                    if (!isBaseInstalled(context)) {
                        log("Resolving Termux bootstrap mirrors...")
                        val candidates = RootfsUrlResolver.resolveTermuxBootstrapCandidates("aarch64", ::log)
                        ResumableDownloader.downloadWithResume(
                            candidates = candidates,
                            destFile = destZip,
                            expectedFallbackBytes = 35L * 1024 * 1024,
                            onLog = ::log
                        ) { p ->
                            _installerState.value = InstallerState.Downloading(
                                label = "Termux Bootstrap",
                                bytesDownloaded = p.bytesDownloaded,
                                totalBytes = p.totalBytes,
                                progress = p.progress,
                                speedText = p.speedText
                            )
                        }
                        _installerState.value = InstallerState.Extracting("Extracting Termux bootstrap...", 0.2f, 0)
                        FileInputStream(destZip).use { fis ->
                            val count = ArchiveExtractor.extractTermuxBootstrapZip(fis, EnvPaths.prefixDir(context)) { n ->
                                _installerState.value = InstallerState.Extracting("Extracting Termux bootstrap...", 0.7f, n)
                            }
                            log("Extracted $count bootstrap files.")
                        }
                        destZip.delete()
                    } else {
                        log("Termux bootstrap already present; skipping re-extract.")
                    }
                }

                is EnvInstallOption.AutoFull -> {
                    // Step 1: Termux bootstrap (idempotent)
                    val bootstrapZip = File(tmpDir, "bootstrap-aarch64.zip")
                    if (!File(EnvPaths.binDir(context), "sh").exists()) {
                        log("Resolving Termux bootstrap mirrors...")
                        val bootCandidates = RootfsUrlResolver.resolveTermuxBootstrapCandidates("aarch64", ::log)
                        ResumableDownloader.downloadWithResume(
                            candidates = bootCandidates,
                            destFile = bootstrapZip,
                            expectedFallbackBytes = 35L * 1024 * 1024,
                            onLog = ::log
                        ) { p ->
                            _installerState.value = InstallerState.Downloading(
                                label = "Termux Bootstrap",
                                bytesDownloaded = p.bytesDownloaded,
                                totalBytes = p.totalBytes,
                                progress = p.progress * 0.4f,
                                speedText = p.speedText
                            )
                        }
                        _installerState.value = InstallerState.Extracting("Extracting base bootstrap...", 0.42f, 0)
                        FileInputStream(bootstrapZip).use { fis ->
                            ArchiveExtractor.extractTermuxBootstrapZip(fis, EnvPaths.prefixDir(context))
                        }
                        bootstrapZip.delete()
                    }

                    // Step 2: Ubuntu arm64 glibc rootfs (dynamic URL + resume + SHA256)
                    val rootfsTar = File(tmpDir, "ubuntu-base-arm64.tar.gz")
                    if (!isRootfsInstalled(context)) {
                        log("Resolving Ubuntu arm64 rootfs mirrors...")
                        val ubuntuCandidates = RootfsUrlResolver.resolveUbuntuRootfsCandidates(::log)
                        ResumableDownloader.downloadWithResume(
                            candidates = ubuntuCandidates,
                            destFile = rootfsTar,
                            expectedFallbackBytes = 35L * 1024 * 1024,
                            onLog = ::log
                        ) { p ->
                            _installerState.value = InstallerState.Downloading(
                                label = "Ubuntu arm64 rootfs",
                                bytesDownloaded = p.bytesDownloaded,
                                totalBytes = p.totalBytes,
                                progress = 0.45f + (p.progress * 0.35f),
                                speedText = p.speedText
                            )
                        }
                        _installerState.value = InstallerState.Extracting("Extracting Ubuntu arm64 rootfs...", 0.82f, 0)
                        val rootfsDir = EnvPaths.rootfsDir(context)
                        val count = ArchiveExtractor.extractTarArchive(
                            archiveFile = rootfsTar,
                            targetDir = rootfsDir,
                            isXz = false,
                            isGz = true
                        ) { n ->
                            _installerState.value = InstallerState.Extracting("Extracting Ubuntu arm64 rootfs...", 0.90f, n)
                        }
                        rootfsTar.delete()
                        log("Extracted $count rootfs files.")
                    } else {
                        log("Ubuntu rootfs already extracted; resuming configuration.")
                    }

                    configureRootfs(context)
                    provisionRootfsPackages(context)
                }

                is EnvInstallOption.LocalArchive -> {
                    val uri = Uri.parse(option.uriString)
                    val localFile = File(tmpDir, "local_archive.tmp")
                    log("Streaming local archive from $uri...")
                    _installerState.value = InstallerState.Extracting("Reading local archive...", 0.1f, 0)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(localFile).use { out ->
                            input.copyTo(out, 64 * 1024)
                        }
                    } ?: error("Could not open selected archive")

                    val uriLower = option.uriString.lowercase(Locale.US)
                    val rootfsDir = EnvPaths.rootfsDir(context)
                    val count = when {
                        uriLower.endsWith(".tar.xz") || uriLower.endsWith(".txz") ->
                            ArchiveExtractor.extractTarArchive(localFile, rootfsDir, isXz = true, isGz = false)
                        uriLower.endsWith(".tar.gz") || uriLower.endsWith(".tgz") ->
                            ArchiveExtractor.extractTarArchive(localFile, rootfsDir, isXz = false, isGz = true)
                        else -> {
                            FileInputStream(localFile).use { fis ->
                                ArchiveExtractor.extractTermuxBootstrapZip(fis, EnvPaths.prefixDir(context))
                            }
                        }
                    }
                    localFile.delete()
                    if (isRootfsInstalled(context)) {
                        configureRootfs(context)
                        provisionRootfsPackages(context)
                    }
                    log("Imported $count files from local archive.")
                }
            }

            _installerState.value = InstallerState.Completed("Linux environment is ready")
            true
        } catch (e: Exception) {
            val msg = e.message ?: "Installation failed"
            log("Error: $msg")
            _installerState.value = InstallerState.Error(msg, canRetry = true)
            false
        }
    }

    fun configureRootfs(context: Context) {
        val rootfs = EnvPaths.rootfsDir(context)
        if (!rootfs.exists()) return
        val etcDir = File(rootfs, "etc").apply { mkdirs() }
        File(etcDir, "resolv.conf").writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        val hosts = File(etcDir, "hosts")
        if (!hosts.exists()) {
            hosts.writeText("127.0.0.1 localhost\n::1 localhost\n")
        }
        val tmp = File(rootfs, "tmp").apply { mkdirs() }
        tmp.setReadable(true, false)
        tmp.setWritable(true, false)
        tmp.setExecutable(true, false)
        log("Configured /etc/resolv.conf, /etc/hosts, and /tmp in rootfs.")
    }

    private suspend fun provisionRootfsPackages(context: Context) {
        val marker = File(EnvPaths.rootfsDir(context), ".agydock_provisioned_v1")
        if (marker.exists()) {
            log("Rootfs packages already provisioned.")
            return
        }
        if (!isRootfsInstalled(context)) return
        _installerState.value = InstallerState.InstallingAgy("Updating apt package index...", 0.91f)
        val cmd = "export DEBIAN_FRONTEND=noninteractive && " +
            "apt-get -o APT::Sandbox::User=root update && " +
            "apt-get -o APT::Sandbox::User=root install -y --no-install-recommends " +
            "curl git ca-certificates nodejs npm python3 openssh-client unzip"
        val res = EnvRunner.exec(context, cmd, timeoutSeconds = 600) { line ->
            log(line)
            if (line.isNotBlank()) {
                _installerState.value = InstallerState.InstallingAgy(line.take(90), 0.94f)
            }
        }
        if (res.exitCode == 0) {
            marker.writeText("ok\n")
            log("Provisioned base developer packages inside rootfs.")
        } else {
            log("Package provisioning exited ${res.exitCode} (continuing; can retry from Diagnostics).")
        }
    }

    suspend fun installAgyCli(context: Context): CommandResult = withContext(Dispatchers.IO) {
        _installerState.value = InstallerState.InstallingAgy("Checking agy installer URL...", 0.2f)
        val urlReachable = runCatching {
            val req = Request.Builder().url(AGY_INSTALLER_URL).head().build()
            probeClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        log("Installer URL reachable ($AGY_INSTALLER_URL): $urlReachable")

        _installerState.value = InstallerState.InstallingAgy("Installing official agy CLI...", 0.5f)
        val cmd = buildString {
            append("export HOME=\"${EnvPaths.homeDir(context).absolutePath}\" && ")
            append("mkdir -p \"\$HOME/.local/bin\" && ")
            append("curl -fsSL $AGY_INSTALLER_URL | bash && ")
            append("\"\$HOME/.local/bin/agy\" --version")
        }
        val result = EnvRunner.exec(context, cmd, timeoutSeconds = 300, onLine = ::log)
        if (result.exitCode == 0) {
            _installerState.value = InstallerState.Completed("agy installed: ${result.output.lines().lastOrNull().orEmpty()}")
        } else {
            _installerState.value = InstallerState.Error(
                "agy install failed (exit ${result.exitCode}): ${result.output.takeLast(300)}",
                canRetry = true
            )
        }
        result
    }

    suspend fun resetEnvironment(context: Context) = withContext(Dispatchers.IO) {
        log("Resetting Linux environment...")
        EnvPaths.prefixDir(context).deleteRecursively()
        EnvPaths.rootfsDir(context).deleteRecursively()
        EnvPaths.ensureBaseDirs(context)
        _installerState.value = InstallerState.Idle
        log("Environment cleared.")
    }

    suspend fun checkAgyVersion(context: Context): String? = withContext(Dispatchers.IO) {
        val agy = EnvPaths.agyBinary(context)
        if (!agy.exists()) return@withContext null
        val res = EnvRunner.exec(context, "\"${agy.absolutePath}\" --version", timeoutSeconds = 15)
        if (res.exitCode == 0) {
            res.output.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !it.startsWith("ERROR:") }
        } else {
            null
        }
    }

    suspend fun collectDiagnostics(context: Context, agyVersion: String?): EnvDiagnostics = withContext(Dispatchers.IO) {
        val dnsOk = runCatching { InetAddress.getByName("github.com").hostAddress != null }.getOrDefault(false)
        EnvDiagnostics(
            arch = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            targetSdk = context.applicationInfo.targetSdkVersion,
            freeSpaceMb = context.filesDir.usableSpace / (1024 * 1024),
            prefixExists = EnvPaths.prefixDir(context).exists(),
            rootfsExists = isRootfsInstalled(context),
            glibcPresent = File(EnvPaths.glibcDir(context), "lib/ld-linux-aarch64.so.1").exists() ||
                File(EnvPaths.rootfsDir(context), "lib/aarch64-linux-gnu/libc.so.6").exists(),
            prootAvailable = EnvPaths.prootBinary(context) != null,
            busyboxAvailable = EnvPaths.busyboxBinary(context) != null,
            dnsOk = dnsOk,
            agyInstalled = isAgyInstalled(context),
            agyVersion = agyVersion,
            pathEnv = EnvRunner.buildPathEnv(context)
        )
    }

    fun buildProcessEnvironment(context: Context): Map<String, String> =
        EnvRunner.buildProcessEnvironment(context)

    fun resolveShellCommand(context: Context, command: String): List<String> =
        EnvRunner.resolveShellCommand(context, command)

    suspend fun executeCommand(
        context: Context,
        command: String,
        workingDir: File = EnvPaths.projectsDir(context),
        timeoutSeconds: Long = 60,
        onLine: ((String) -> Unit)? = null
    ): CommandResult = EnvRunner.exec(context, command, workingDir, emptyMap(), timeoutSeconds, onLine)
}
