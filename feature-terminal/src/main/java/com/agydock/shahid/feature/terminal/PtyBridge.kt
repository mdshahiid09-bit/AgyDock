package com.agydock.shahid.feature.terminal

import android.os.ParcelFileDescriptor

object PtyBridge {
    init {
        System.loadLibrary("agydock_pty")
    }

    external fun createPtyProcess(
        cmd: Array<String>,
        cwd: String,
        envp: Array<String>,
        rows: Int,
        cols: Int
    ): IntArray

    external fun resizePty(masterFd: Int, rows: Int, cols: Int)

    external fun waitForExit(pid: Int): Int

    external fun killPtyProcess(pid: Int, masterFd: Int)

    fun wrapFd(fd: Int): ParcelFileDescriptor = ParcelFileDescriptor.adoptFd(fd)
}
