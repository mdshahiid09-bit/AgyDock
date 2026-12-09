package com.agydock.shahid.core.env

sealed class EnvInstallOption(val title: String, val subtitle: String) {
    data object AutoFull : EnvInstallOption(
        title = "Full Linux Environment (Recommended)",
        subtitle = "Downloads Termux bootstrap + Ubuntu/Debian arm64 glibc rootfs (~350 MB)"
    )
    data class LocalArchive(val uriString: String) : EnvInstallOption(
        title = "Local Archive from Storage",
        subtitle = "Install from a .zip, .tar.gz, or .tar.xz rootfs file"
    )
    data object MinimalBootstrap : EnvInstallOption(
        title = "Minimal Bootstrap Only",
        subtitle = "Downloads Termux arm64 base (~35 MB) without full glibc rootfs"
    )
}

sealed class InstallerState {
    data object Idle : InstallerState()
    data class Downloading(
        val label: String,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val progress: Float,
        val speedText: String
    ) : InstallerState()
    data class Extracting(
        val label: String,
        val progress: Float,
        val filesExtracted: Int
    ) : InstallerState()
    data class InstallingAgy(
        val step: String,
        val progress: Float
    ) : InstallerState()
    data class Completed(val summary: String) : InstallerState()
    data class Error(val message: String, val canRetry: Boolean = true) : InstallerState()
}
