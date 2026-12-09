package com.agydock.shahid.app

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.agydock.shahid.core.agy.AgyCliClient
import com.agydock.shahid.core.agy.ChatSessionStore
import com.agydock.shahid.core.agy.McpServerConfig
import com.agydock.shahid.core.env.ArchiveExtractor
import com.agydock.shahid.core.env.EnvPaths
import com.agydock.shahid.core.env.ExecSpike
import com.agydock.shahid.core.env.ExecSpikeResult
import com.agydock.shahid.core.env.LinuxEnvironmentManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Composable
fun SettingsScreen(
    useTermuxTerminalUi: Boolean,
    onToggleTerminalUi: (Boolean) -> Unit,
    terminalFontSize: Float,
    onTerminalFontSizeChange: (Float) -> Unit,
    activeProjectDir: String,
    onProjectChanged: (String) -> Unit,
    onOpenEnvSetup: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mcpServers by remember { mutableStateOf<List<McpServerConfig>>(emptyList()) }
    var mcpName by remember { mutableStateOf("") }
    var mcpTarget by remember { mutableStateOf("") }
    var mcpIsUrl by remember { mutableStateOf(true) }
    var mcpTestStatus by remember { mutableStateOf<String?>(null) }

    var updateInfo by remember { mutableStateOf<ReleaseUpdateInfo?>(null) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var spikeResult by remember { mutableStateOf<ExecSpikeResult?>(null) }

    var newProjectName by remember { mutableStateOf("") }
    var projectStatus by remember { mutableStateOf<String?>(null) }
    var showCrashDialog by remember { mutableStateOf(false) }

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val targetDir = File(EnvPaths.projectsDir(context), "imported_${System.currentTimeMillis() % 10000}")
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        ArchiveExtractor.extractTermuxBootstrapZip(input, targetDir)
                    }
                    withContext(Dispatchers.Main) {
                        onProjectChanged(targetDir.absolutePath)
                        projectStatus = "Imported to ${targetDir.name}"
                    }
                }.onFailure {
                    withContext(Dispatchers.Main) { projectStatus = "Import failed: ${it.message}" }
                }
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val srcDir = File(activeProjectDir)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        ZipOutputStream(out).use { zos ->
                            srcDir.walkTopDown().filter { it.isFile }.forEach { f ->
                                val rel = f.relativeTo(srcDir).path
                                zos.putNextEntry(ZipEntry(rel))
                                FileInputStream(f).use { it.copyTo(zos) }
                                zos.closeEntry()
                            }
                        }
                    }
                    withContext(Dispatchers.Main) { projectStatus = "Exported ${srcDir.name}.zip" }
                }.onFailure {
                    withContext(Dispatchers.Main) { projectStatus = "Export failed: ${it.message}" }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        mcpServers = AgyCliClient.listMcpServers(context)
        spikeResult = ExecSpike.run(context)
    }

    if (showCrashDialog) {
        val crashText = remember {
            runCatching { CrashHandler.reportFile(context).readText() }.getOrDefault("No crash reports recorded.")
        }
        AlertDialog(
            onDismissRequest = { showCrashDialog = false },
            title = { Text("Last Crash Log") },
            text = {
                Text(
                    crashText.takeLast(2000),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = { showCrashDialog = false }) { Text("Close") }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        // Projects card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Project Workspace", style = MaterialTheme.typography.titleMedium)
                Text("Active: $activeProjectDir", style = MaterialTheme.typography.bodySmall)
                if (projectStatus != null) Text(projectStatus!!, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = newProjectName,
                    onValueChange = { newProjectName = it },
                    label = { Text("New / switch project name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val name = newProjectName.trim()
                        if (name.isNotEmpty()) {
                            val dir = File(EnvPaths.projectsDir(context), name).apply { mkdirs() }
                            onProjectChanged(dir.absolutePath)
                            projectStatus = "Active project: ${dir.name}"
                            newProjectName = ""
                        }
                    }) { Text("Open / Create") }
                    OutlinedButton(onClick = { importZipLauncher.launch(arrayOf("application/zip")) }) {
                        Text("Import ZIP")
                    }
                    OutlinedButton(onClick = { exportZipLauncher.launch("project.zip") }) {
                        Text("Export ZIP")
                    }
                }
            }
        }

        // Terminal UI & Font Size
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Termux-Style Terminal View", style = MaterialTheme.typography.titleMedium)
                        Text("High-contrast dark terminal surface", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = useTermuxTerminalUi, onCheckedChange = onToggleTerminalUi)
                }
                Text("Terminal Font Size: ${terminalFontSize.toInt()}sp", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = terminalFontSize,
                    onValueChange = onTerminalFontSizeChange,
                    valueRange = 9f..24f
                )
            }
        }

        // MCP Servers
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("MCP Servers", style = MaterialTheme.typography.titleMedium)
                if (mcpTestStatus != null) Text(mcpTestStatus!!, style = MaterialTheme.typography.bodySmall)
                mcpServers.forEach { s ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${s.name} (${s.type})", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Switch(
                            checked = s.enabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    AgyCliClient.setMcpServerEnabled(context, s.name, enabled)
                                    mcpServers = AgyCliClient.listMcpServers(context)
                                }
                            }
                        )
                        TextButton(onClick = {
                            scope.launch { mcpTestStatus = "${s.name}: ${AgyCliClient.testMcpServer(context, s)}" }
                        }) { Text("Test") }
                        IconButton(onClick = {
                            scope.launch {
                                AgyCliClient.removeMcpServer(context, s.name)
                                mcpServers = AgyCliClient.listMcpServers(context)
                            }
                        }) { Icon(Icons.Outlined.Delete, contentDescription = "Remove MCP server") }
                    }
                }
                OutlinedTextField(
                    value = mcpName,
                    onValueChange = { mcpName = it },
                    label = { Text("Server name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = mcpTarget,
                    onValueChange = { mcpTarget = it },
                    label = { Text(if (mcpIsUrl) "HTTPS URL" else "Command") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = mcpIsUrl, onCheckedChange = { mcpIsUrl = it })
                    Text(if (mcpIsUrl) "URL" else "Command")
                    Spacer(Modifier.weight(1f))
                    Button(onClick = {
                        if (mcpName.isNotBlank() && mcpTarget.isNotBlank()) {
                            scope.launch {
                                AgyCliClient.addMcpServer(context, mcpName.trim(), mcpTarget.trim(), mcpIsUrl)
                                mcpServers = AgyCliClient.listMcpServers(context)
                                mcpName = ""
                                mcpTarget = ""
                            }
                        }
                    }) { Text("Add MCP") }
                }
            }
        }

        // Auto-Update
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("App Updates", style = MaterialTheme.typography.titleMedium)
                Text("Current version: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
                if (updateStatus != null) Text(updateStatus!!, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        updateStatus = "Checking GitHub Releases..."
                        scope.launch {
                            AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME).onSuccess { info ->
                                updateInfo = info
                                updateStatus = if (info.isNewer) "Update available: ${info.latestTag}" else "Up to date (${info.latestTag})."
                            }.onFailure {
                                updateStatus = "Update check failed: ${it.message}"
                            }
                        }
                    }) { Text("Check for Updates") }

                    val apkUrl = updateInfo?.takeIf { it.isNewer }?.apkDownloadUrl
                    if (apkUrl != null) {
                        Button(onClick = {
                            updateStatus = "Downloading & verifying APK..."
                            scope.launch {
                                AppUpdater.downloadAndInstallApk(context, apkUrl, updateInfo?.expectedSha256).onFailure {
                                    updateStatus = "Install failed: ${it.message}"
                                }
                            }
                        }) { Text("Download & Install") }
                    }
                }
            }
        }

        // Diagnostics, Crash Log & Data Management
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Environment, Crash Logs & Data", style = MaterialTheme.typography.titleMedium)
                spikeResult?.let { res ->
                    Text(
                        text = "ABI: ${res.arch} | targetSdk: ${res.targetSdk} | Exec OK: ${res.allPassed}",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenEnvSetup) { Text("Repair Env") }
                    OutlinedButton(onClick = { showCrashDialog = true }) { Text("Crash Logs") }
                    OutlinedButton(onClick = {
                        ChatSessionStore.clearAll(context)
                        scope.launch { LinuxEnvironmentManager.resetEnvironment(context) }
                    }) { Text("Clear Data") }
                }
            }
        }
    }
}
