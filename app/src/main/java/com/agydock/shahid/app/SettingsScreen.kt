package com.agydock.shahid.app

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import com.agydock.shahid.core.agy.McpServerConfig
import com.agydock.shahid.core.env.ExecSpike
import com.agydock.shahid.core.env.ExecSpikeResult
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    useTermuxTerminalUi: Boolean,
    onToggleTerminalUi: (Boolean) -> Unit,
    onOpenEnvSetup: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mcpServers by remember { mutableStateOf<List<McpServerConfig>>(emptyList()) }
    var mcpName by remember { mutableStateOf("") }
    var mcpTarget by remember { mutableStateOf("") }
    var mcpIsUrl by remember { mutableStateOf(true) }

    var updateInfo by remember { mutableStateOf<ReleaseUpdateInfo?>(null) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var spikeResult by remember { mutableStateOf<ExecSpikeResult?>(null) }

    LaunchedEffect(Unit) {
        mcpServers = AgyCliClient.listMcpServers(context)
        spikeResult = ExecSpike.run(context)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        // Terminal UI choice
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Termux-Style Terminal View", style = MaterialTheme.typography.titleMedium)
                    Text("High-contrast dark terminal surface", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = useTermuxTerminalUi, onCheckedChange = onToggleTerminalUi)
            }
        }

        // MCP Servers (basic v1)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("MCP Servers", style = MaterialTheme.typography.titleMedium)
                mcpServers.forEach { s ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${s.name} (${s.type}): ${s.target}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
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
                    Text(if (mcpIsUrl) "URL transport" else "Stdio command")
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
                                updateStatus = if (info.isNewer) "Update available: ${info.latestTag}" else "You are on the latest version (${info.latestTag})."
                            }.onFailure {
                                updateStatus = "Update check failed: ${it.message}"
                            }
                        }
                    }) { Text("Check for Updates") }

                    val apkUrl = updateInfo?.takeIf { it.isNewer }?.apkDownloadUrl
                    if (apkUrl != null) {
                        Button(onClick = {
                            updateStatus = "Downloading APK..."
                            scope.launch {
                                AppUpdater.downloadAndInstallApk(context, apkUrl).onFailure {
                                    updateStatus = "Install failed: ${it.message}"
                                }
                            }
                        }) { Text("Download & Install") }
                    }
                }
            }
        }

        // Linux Environment & Exec Diagnostics
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Linux Environment & Exec Diagnostics", style = MaterialTheme.typography.titleMedium)
                spikeResult?.let { res ->
                    Text(
                        text = "ABI: ${res.arch} | targetSdk: ${res.targetSdk} | Exec OK: ${res.allPassed}",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Button(onClick = onOpenEnvSetup) {
                    Text("Repair / Reinstall Environment")
                }
            }
        }
    }
}
