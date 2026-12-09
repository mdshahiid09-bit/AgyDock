package com.agydock.shahid.core.env

import android.content.Context
import java.io.File

/**
 * Canonical filesystem layout inside app-private storage for the Linux environment.
 */
object EnvPaths {
    fun prefixDir(context: Context): File = File(context.filesDir, "usr")
    fun binDir(context: Context): File = File(prefixDir(context), "bin")
    fun libDir(context: Context): File = File(prefixDir(context), "lib")
    fun etcDir(context: Context): File = File(prefixDir(context), "etc")
    fun tmpDir(context: Context): File = File(prefixDir(context), "tmp")
    fun glibcDir(context: Context): File = File(prefixDir(context), "glibc")
    fun rootfsDir(context: Context): File = File(context.filesDir, "rootfs")
    fun homeDir(context: Context): File = File(context.filesDir, "home")
    fun projectsDir(context: Context): File = File(homeDir(context), "projects")
    fun localBinDir(context: Context): File = File(homeDir(context), ".local/bin")
    fun agyBinary(context: Context): File = File(localBinDir(context), "agy")

    fun prootBinary(context: Context): File? {
        val jniProot = File(context.applicationInfo.nativeLibraryDir, "libproot.so")
        if (jniProot.exists() && jniProot.canExecute()) return jniProot
        val binProot = File(binDir(context), "proot")
        if (binProot.exists() && binProot.canExecute()) return binProot
        return null
    }

    fun busyboxBinary(context: Context): File? {
        val jniBusybox = File(context.applicationInfo.nativeLibraryDir, "libbusybox.so")
        if (jniBusybox.exists() && jniBusybox.canExecute()) return jniBusybox
        val binBusybox = File(binDir(context), "busybox")
        if (binBusybox.exists() && binBusybox.canExecute()) return binBusybox
        return null
    }

    fun ensureBaseDirs(context: Context) {
        listOf(
            prefixDir(context),
            binDir(context),
            libDir(context),
            etcDir(context),
            tmpDir(context),
            homeDir(context),
            projectsDir(context),
            localBinDir(context)
        ).forEach { dir ->
            if (!dir.exists()) dir.mkdirs()
        }
    }
}
