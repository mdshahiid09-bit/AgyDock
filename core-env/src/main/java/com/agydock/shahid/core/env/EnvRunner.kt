package com.agydock.shahid.core.env

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Single unified command runner (`EnvRunner.exec`) used by Terminal, agy, Git, Editor, and provisioning.
 * Runs inside the proot Ubuntu/Debian rootfs when installed, or Termux prefix / system shell as fallback.
 */
object EnvRunner {

    fun buildPathEnv(context: Context): String {
        val localBin = EnvPaths.localBinDir(context).absolutePath
        val bin = EnvPaths.binDir(context).absolutePath
        return "$localBin:/root/.local/bin:$bin:$bin/applets:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/system/bin"
    }

    fun buildProcessEnvironment(context: Context, extraEnv: Map<String, String> = emptyMap()): Map<String, String> {
        val prefix = EnvPaths.prefixDir(context).absolutePath
        val home = EnvPaths.homeDir(context).absolutePath
        val tmp = EnvPaths.tmpDir(context).absolutePath
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val prootLibDir = ensureProotLibLinks(context, nativeDir)
        val env = mutableMapOf(
            "PREFIX" to prefix,
            "HOME" to home,
            "PATH" to buildPathEnv(context),
            "TMPDIR" to tmp,
            "PROOT_TMP_DIR" to tmp,
            "PROOT_LOADER" to File(nativeDir, "libproot_loader.so").absolutePath,
            "PROOT_LOADER_32" to File(nativeDir, "libproot_loader32.so").absolutePath,
            "PROOT_NO_SECCOMP" to "1",
            "TERM" to "xterm-256color",
            "COLORTERM" to "truecolor",
            "LANG" to "C.UTF-8",
            "LC_ALL" to "C.UTF-8",
            "LD_LIBRARY_PATH" to "$prootLibDir:$nativeDir"
        )
        env.putAll(extraEnv)
        return env
    }

    private fun ensureProotLibLinks(context: Context, nativeDir: String): String {
        val dir = File(EnvPaths.prefixDir(context), "lib_proot").apply { mkdirs() }
        val tallocSrc = File(nativeDir, "libtalloc.so")
        val tallocLink = File(dir, "libtalloc.so.2")
        if (tallocSrc.exists() && !tallocLink.exists()) {
            runCatching { android.system.Os.symlink(tallocSrc.absolutePath, tallocLink.absolutePath) }
        }
        return dir.absolutePath
    }

    fun resolveShellCommand(context: Context, command: String): List<String> {
        val proot = EnvPaths.prootBinary(context)
        val rootfs = EnvPaths.rootfsDir(context)
        val prefix = EnvPaths.prefixDir(context)
        val home = EnvPaths.homeDir(context)

        if (proot != null && LinuxEnvironmentManager.isRootfsInstalled(context)) {
            val args = mutableListOf(
                proot.absolutePath,
                "--link2symlink",
                "-0",
                "-r", rootfs.absolutePath,
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-b", "${home.absolutePath}:${home.absolutePath}",
                "-b", "${home.absolutePath}:/root",
                "-b", "${EnvPaths.tmpDir(context).absolutePath}:/tmp"
            )
            val sdcard = Environment.getExternalStorageDirectory()
            if (sdcard != null && sdcard.exists()) {
                args.addAll(listOf("-b", "${sdcard.absolutePath}:/sdcard"))
            }
            if (prefix.exists()) {
                args.addAll(listOf("-b", "${prefix.absolutePath}:/data/data/com.termux/files/usr"))
            }
            val shellPath = if (File(rootfs, "bin/bash").exists()) "/bin/bash" else "/bin/sh"
            args.addAll(listOf("-w", home.absolutePath, shellPath, "-c", command))
            return args
        }

        // Fallback: Termux bootstrap under proot (binding com.agydock.shahid.app -> com.termux)
        if (proot != null && prefix.exists() && (File(prefix, "bin/bash").exists() || File(prefix, "bin/sh").exists())) {
            val termuxBin = if (File(prefix, "bin/bash").exists()) "/data/data/com.termux/files/usr/bin/bash"
            else "/data/data/com.termux/files/usr/bin/sh"
            return listOf(
                proot.absolutePath,
                "-b", "${prefix.absolutePath}:/data/data/com.termux/files/usr",
                "-b", "${home.absolutePath}:/data/data/com.termux/files/home",
                "-w", home.absolutePath,
                termuxBin, "-c", command
            )
        }

        // Direct fallback (busybox or /system/bin/sh)
        val bash = File(EnvPaths.binDir(context), "bash")
        val sh = File(EnvPaths.binDir(context), "sh")
        val busybox = EnvPaths.busyboxBinary(context)
        val shell = when {
            bash.exists() && bash.canExecute() -> bash.absolutePath
            sh.exists() && sh.canExecute() -> sh.absolutePath
            busybox != null -> busybox.absolutePath
            else -> "/system/bin/sh"
        }
        return if (shell == busybox?.absolutePath) listOf(shell, "sh", "-c", command) else listOf(shell, "-c", command)
    }

    suspend fun exec(
        context: Context,
        cmd: String,
        cwd: File = EnvPaths.projectsDir(context),
        env: Map<String, String> = emptyMap(),
        timeoutSeconds: Long = 120,
        onLine: ((String) -> Unit)? = null
    ): CommandResult = withContext(Dispatchers.IO) {
        EnvPaths.ensureBaseDirs(context)
        val startMs = System.currentTimeMillis()
        val pb = ProcessBuilder(resolveShellCommand(context, cmd))
        if (cwd.exists()) pb.directory(cwd)
        pb.environment().apply {
            remove("LD_PRELOAD")
            putAll(buildProcessEnvironment(context, env))
        }
        pb.redirectErrorStream(true)

        try {
            val process = pb.start()
            runCatching { process.outputStream.close() }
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
}
