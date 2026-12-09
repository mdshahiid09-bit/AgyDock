package com.agydock.shahid.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.agydock.shahid.app.ui.theme.AgyDockTheme
import com.agydock.shahid.core.env.ExecSpike
import com.agydock.shahid.core.env.ExecSpikeResult
import com.agydock.shahid.feature.browser.BrowserScreen
import com.agydock.shahid.feature.chat.ChatScreen
import com.agydock.shahid.feature.editor.EditorScreen
import com.agydock.shahid.feature.terminal.TerminalScreen
import com.agydock.shahid.feature.usage.UsageScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AgyDockTheme {
                AgyDockRootScreen()
            }
        }
    }
}

private enum class MainTab(val label: String, val icon: ImageVector) {
    Chat("Chat", Icons.Outlined.AutoAwesome),
    Editor("Editor", Icons.Outlined.Code),
    Terminal("Terminal", Icons.Outlined.Terminal),
    Browser("Browser", Icons.Outlined.Language),
    Usage("Usage", Icons.Outlined.BarChart),
    Settings("Settings", Icons.Outlined.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgyDockRootScreen() {
    var selectedTab by remember { mutableStateOf(MainTab.Settings) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AgyDock") }
            )
        },
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        val modifier = Modifier.padding(innerPadding)
        when (selectedTab) {
            MainTab.Chat -> ChatScreen(modifier)
            MainTab.Editor -> EditorScreen(modifier)
            MainTab.Terminal -> TerminalScreen(modifier)
            MainTab.Browser -> BrowserScreen(modifier)
            MainTab.Usage -> UsageScreen(modifier)
            MainTab.Settings -> SettingsSpikeScreen(modifier)
        }
    }
}

@Composable
private fun SettingsSpikeScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var spikeResult by remember { mutableStateOf<ExecSpikeResult?>(null) }
    var isRunning by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        isRunning = true
        spikeResult = ExecSpike.run(context)
        isRunning = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Environment & Exec Spike",
            style = MaterialTheme.typography.titleMedium
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                val res = spikeResult
                if (isRunning && res == null) {
                    Text("Running exec spike...")
                } else if (res != null) {
                    Text(
                        text = if (res.allPassed) "PASS: Shell & filesDir exec work" else "FAIL: Exec check failed",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (res.allPassed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("ABI: ${res.arch} | targetSdk: ${res.targetSdk}", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = res.output,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                isRunning = true
                                spikeResult = ExecSpike.run(context)
                                isRunning = false
                            }
                        },
                        enabled = !isRunning
                    ) {
                        Text("Re-run Exec Spike")
                    }
                }
            }
        }
    }
}
