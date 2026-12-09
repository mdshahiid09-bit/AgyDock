package com.agydock.shahid.core.env

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class ExecSpikeResult(
    val systemShellOk: Boolean,
    val appDataExecOk: Boolean,
    val output: String,
    val arch: String,
    val targetSdk: Int,
    val nativeLibDir: String,
    val error: String? = null
) {
    val allPassed: Boolean get() = systemShellOk && appDataExecOk
}

/**
 * Verifies that AgyDock can execute shell commands and directly invoke executable files
 * from app-private storage (enabled by targetSdk 28 on Android 10+).
 */
object ExecSpike {

    suspend fun run(context: Context): ExecSpikeResult = withContext(Dispatchers.IO) {
        EnvPaths.ensureBaseDirs(context)
        val tmpDir = EnvPaths.tmpDir(context)
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val targetSdk = context.applicationInfo.targetSdkVersion
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"

        val systemResult = runCommand(listOf("/system/bin/sh", "-c", "echo ok && uname -m"))

        val spikeScript = File(tmpDir, "exec_spike.sh")
        val appDataResult = try {
            spikeScript.writeText("#!/system/bin/sh\necho ok\nuname -m\n")
            spikeScript.setReadable(true, false)
            spikeScript.setExecutable(true, false)
            runCommand(listOf(spikeScript.absolutePath))
        } catch (e: Exception) {
            CommandOutcome(-1, "", e.message ?: "exec failed")
        } finally {
            spikeScript.delete()
        }

        val combined = buildString {
            appendLine("[system /system/bin/sh] exit=${systemResult.exitCode}")
            appendLine(systemResult.output.ifBlank { "(no output)" })
            appendLine("[filesDir exec] exit=${appDataResult.exitCode}")
            appendLine(appDataResult.output.ifBlank { "(no output)" })
            if (appDataResult.error != null) appendLine("error=${appDataResult.error}")
        }.trim()

        ExecSpikeResult(
            systemShellOk = systemResult.exitCode == 0 && systemResult.output.contains("ok"),
            appDataExecOk = appDataResult.exitCode == 0 && appDataResult.output.contains("ok"),
            output = combined,
            arch = abi,
            targetSdk = targetSdk,
            nativeLibDir = nativeDir,
            error = appDataResult.error ?: systemResult.error
        )
    }

    private data class CommandOutcome(
        val exitCode: Int,
        val output: String,
        val error: String? = null
    )

    private fun runCommand(command: List<String>): CommandOutcome {
        return try {
            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            val out = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val finished = process.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                CommandOutcome(124, out, "Timed out")
            } else {
                CommandOutcome(process.exitValue(), out)
            }
        } catch (e: Exception) {
            CommandOutcome(-1, "", e.message ?: e.javaClass.simpleName)
        }
    }
}
