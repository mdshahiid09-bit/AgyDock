package com.agydock.shahid.core.env

import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Extracts Termux bootstrap ZIPs (including SYMLINKS.txt) and tar.gz / tar.xz Linux rootfs archives
 * with path-traversal protection and symlink restoration.
 */
object ArchiveExtractor {

    fun extractTermuxBootstrapZip(
        inputStream: InputStream,
        targetDir: File,
        onProgress: (filesExtracted: Int) -> Unit = {}
    ): Int {
        if (!targetDir.exists()) targetDir.mkdirs()
        val symlinks = mutableListOf<Pair<String, String>>()
        var count = 0

        ZipInputStream(BufferedInputStream(inputStream, 64 * 1024)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name.trimStart('/')
                if (name == "SYMLINKS.txt") {
                    val content = zip.bufferedReader().readText()
                    content.lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && it.contains("←") }
                        .forEach { line ->
                            val parts = line.split("←", limit = 2)
                            if (parts.size == 2) {
                                symlinks.add(parts[0] to parts[1])
                            }
                        }
                } else if (name.isNotEmpty()) {
                    val outFile = safeResolve(targetDir, name)
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            zip.copyTo(fos)
                        }
                        if (isExecutablePath(name)) {
                            outFile.setExecutable(true, false)
                        }
                        outFile.setReadable(true, false)
                        count++
                        if (count % 100 == 0) onProgress(count)
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        // Apply SYMLINKS.txt entries (target ← linkPath)
        for ((target, linkRel) in symlinks) {
            val linkFile = safeResolve(targetDir, linkRel.trimStart('/'))
            linkFile.parentFile?.mkdirs()
            if (linkFile.exists() || isSymlink(linkFile)) {
                linkFile.delete()
            }
            runCatching { Os.symlink(target, linkFile.absolutePath) }
        }

        onProgress(count)
        return count
    }

    fun extractTarArchive(
        archiveFile: File,
        targetDir: File,
        isXz: Boolean,
        isGz: Boolean,
        onProgress: (filesExtracted: Int) -> Unit = {}
    ): Int {
        if (!targetDir.exists()) targetDir.mkdirs()
        var count = 0

        FileInputStream(archiveFile).use { fis ->
            val buffered = BufferedInputStream(fis, 64 * 1024)
            val decompressed: InputStream = when {
                isXz -> XZCompressorInputStream(buffered)
                isGz -> GzipCompressorInputStream(buffered)
                else -> buffered
            }
            TarArchiveInputStream(decompressed).use { tar ->
                var entry: TarArchiveEntry? = tar.nextEntry
                while (entry != null) {
                    val name = entry.name.removePrefix("./").trimStart('/')
                    if (name.isNotEmpty() && name != ".") {
                        val outFile = safeResolve(targetDir, name)
                        when {
                            entry.isDirectory -> outFile.mkdirs()
                            entry.isSymbolicLink -> {
                                outFile.parentFile?.mkdirs()
                                if (outFile.exists() || isSymlink(outFile)) outFile.delete()
                                runCatching { Os.symlink(entry.linkName, outFile.absolutePath) }
                            }
                            entry.isLink -> {
                                val linkTarget = safeResolve(targetDir, entry.linkName.removePrefix("./").trimStart('/'))
                                outFile.parentFile?.mkdirs()
                                if (linkTarget.exists()) {
                                    runCatching { Os.link(linkTarget.absolutePath, outFile.absolutePath) }
                                }
                            }
                            else -> {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    tar.copyTo(fos)
                                }
                                val mode = entry.mode
                                if ((mode and 0b001001001) != 0 || isExecutablePath(name)) {
                                    outFile.setExecutable(true, false)
                                }
                                outFile.setReadable(true, false)
                                count++
                                if (count % 150 == 0) onProgress(count)
                            }
                        }
                    }
                    entry = tar.nextEntry
                }
            }
        }

        onProgress(count)
        return count
    }

    private fun safeResolve(root: File, relative: String): File {
        val rootNorm = root.toPath().toAbsolutePath().normalize()
        val resolved = rootNorm.resolve(relative).normalize()
        require(resolved.startsWith(rootNorm)) {
            "Blocked path traversal entry: $relative"
        }
        return resolved.toFile()
    }

    private fun isExecutablePath(name: String): Boolean {
        return name.startsWith("bin/") ||
            name.startsWith("usr/bin/") ||
            name.startsWith("usr/sbin/") ||
            name.startsWith("sbin/") ||
            name.startsWith("libexec/") ||
            name.contains(".so")
    }

    private fun isSymlink(file: File): Boolean {
        return try {
            val canon = if (file.parent == null) file else File(file.parentFile?.canonicalFile, file.name)
            canon.canonicalFile != canon.absoluteFile
        } catch (_: Exception) {
            false
        }
    }
}
