package com.agydock.shahid.core.env

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun EnvSetupScreen(
    onSetupComplete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by LinuxEnvironmentManager.installerState.collectAsState()
    val logs by LinuxEnvironmentManager.logs.collectAsState()

    var showDiagnostics by remember { mutableStateOf(false) }
    var agyVersion by remember { mutableStateOf<String?>(null) }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val ok = LinuxEnvironmentManager.install(context, EnvInstallOption.LocalArchive(uri.toString()))
                if (ok) {
                    LinuxEnvironmentManager.installAgyCli(context)
                    agyVersion = LinuxEnvironmentManager.checkAgyVersion(context)
                }
            }
        }
    }

    if (showDiagnostics) {
        DiagnosticsScreen(
            agyVersion = agyVersion,
            logs = logs,
            onBack = { showDiagnostics = false },
            modifier = modifier
        )
        return
    }

    val isBusy = state is InstallerState.Downloading ||
        state is InstallerState.Extracting ||
        state is InstallerState.InstallingAgy

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Linux Environment Setup", style = MaterialTheme.typography.headlineSmall)
        Text(
            "AgyDock runs the official Antigravity CLI (agy) inside an on-device Ubuntu arm64 environment under proot.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (state !is InstallerState.Idle) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (val s = state) {
                        is InstallerState.Downloading -> {
                            Text("Downloading ${s.label}", style = MaterialTheme.typography.titleSmall)
                            LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                            Text(
                                "${s.speedText} • ${(s.progress * 100).toInt()}% (${ResumableDownloader.formatBytes(s.bytesDownloaded)} / ${ResumableDownloader.formatBytes(s.totalBytes)})",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        is InstallerState.Extracting -> {
                            Text(s.label, style = MaterialTheme.typography.titleSmall)
                            LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                            Text("${s.filesExtracted} files extracted", style = MaterialTheme.typography.bodySmall)
                        }
                        is InstallerState.InstallingAgy -> {
                            Text(s.step, style = MaterialTheme.typography.titleSmall)
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        is InstallerState.Completed -> {
                            Text(s.summary, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            if (agyVersion != null) {
                                Text("agy version: $agyVersion", style = MaterialTheme.typography.bodySmall)
                            }
                            Button(onClick = onSetupComplete) {
                                Text("Continue")
                            }
                        }
                        is InstallerState.Error -> {
                            Text("Setup failed", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                            Text(s.message, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { showDiagnostics = true }) {
                                    Text("Diagnostics")
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch { LinuxEnvironmentManager.installAgyCli(context) }
                                    },
                                    enabled = !isBusy
                                ) {
                                    Text("Retry agy")
                                }
                            }
                        }
                        InstallerState.Idle -> Unit
                    }
                }
            }
        }

        SetupOptionCard(
            title = EnvInstallOption.AutoFull.title,
            subtitle = EnvInstallOption.AutoFull.subtitle,
            buttonText = "Auto-Download",
            enabled = !isBusy,
            onClick = {
                scope.launch {
                    val ok = LinuxEnvironmentManager.install(context, EnvInstallOption.AutoFull)
                    if (ok) {
                        LinuxEnvironmentManager.installAgyCli(context)
                        agyVersion = LinuxEnvironmentManager.checkAgyVersion(context)
                    }
                }
            }
        )

        SetupOptionCard(
            title = "Pick Local Archive",
            subtitle = "Choose a rootfs .zip, .tar.gz, or .tar.xz from device storage",
            buttonText = "Choose File",
            enabled = !isBusy,
            onClick = {
                pickerLauncher.launch(arrayOf("application/zip", "application/gzip", "application/x-xz", "*/*"))
            }
        )

        SetupOptionCard(
            title = EnvInstallOption.MinimalBootstrap.title,
            subtitle = EnvInstallOption.MinimalBootstrap.subtitle,
            buttonText = "Minimal Install",
            enabled = !isBusy,
            onClick = {
                scope.launch {
                    val ok = LinuxEnvironmentManager.install(context, EnvInstallOption.MinimalBootstrap)
                    if (ok) {
                        LinuxEnvironmentManager.installAgyCli(context)
                        agyVersion = LinuxEnvironmentManager.checkAgyVersion(context)
                    }
                }
            }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showDiagnostics = true }) {
                Text("Diagnostics")
            }
            OutlinedButton(
                onClick = { scope.launch { LinuxEnvironmentManager.resetEnvironment(context) } },
                enabled = !isBusy
            ) {
                Text("Reset Env")
            }
            OutlinedButton(onClick = onSetupComplete) {
                Text("Skip")
            }
        }

        if (logs.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text("Install Log", style = MaterialTheme.typography.titleSmall)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Text(
                    text = logs.takeLast(40).joinToString("\n"),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

@Composable
private fun SetupOptionCard(
    title: String,
    subtitle: String,
    buttonText: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onClick, enabled = enabled) {
                Text(buttonText)
            }
        }
    }
}

@Composable
fun DiagnosticsScreen(
    agyVersion: String?,
    logs: List<String>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var diag by remember { mutableStateOf<EnvDiagnostics?>(null) }

    LaunchedEffect(agyVersion) {
        diag = LinuxEnvironmentManager.collectDiagnostics(context, agyVersion)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Environment Diagnostics", style = MaterialTheme.typography.headlineSmall)
        diag?.let { d ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Architecture: ${d.arch}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Text("Android: ${d.androidVersion} | targetSdk: ${d.targetSdk}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Text("Free Space: ${d.freeSpaceMb} MB", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Text("Prefix: ${d.prefixExists} | Rootfs: ${d.rootfsExists} | glibc: ${d.glibcPresent}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Text("proot: ${d.prootAvailable} | busybox: ${d.busyboxAvailable} | DNS: ${d.dnsOk}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    Text("agy: ${d.agyInstalled} (${d.agyVersion ?: "not verified"})", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val report = diag?.toShareableReport(logs) ?: logs.takeLast(200).joinToString("\n")
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("AgyDock Diagnostics", report))
            }) { Text("Copy Report") }
            OutlinedButton(onClick = {
                scope.launch { LinuxEnvironmentManager.resetEnvironment(context) }
            }) { Text("Reset Env") }
            OutlinedButton(onClick = onBack) { Text("Back") }
        }
        if (logs.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = logs.takeLast(200).joinToString("\n"),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}
