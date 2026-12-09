package com.agydock.shahid.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import com.agydock.shahid.app.ui.theme.AgyDockTheme
import com.agydock.shahid.core.agy.AgyCliClient
import com.agydock.shahid.core.env.EnvPaths
import com.agydock.shahid.core.env.EnvSetupScreen
import com.agydock.shahid.core.env.LinuxEnvironmentManager
import com.agydock.shahid.feature.browser.BrowserScreen
import com.agydock.shahid.feature.browser.CustomTabHelper
import com.agydock.shahid.feature.chat.ChatScreen
import com.agydock.shahid.feature.editor.EditorScreen
import com.agydock.shahid.feature.terminal.TerminalScreen
import com.agydock.shahid.feature.usage.UsageScreen
import kotlinx.coroutines.launch
import java.io.File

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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("agydock_prefs", Context.MODE_PRIVATE) }

    var onboarded by remember {
        mutableStateOf(
            prefs.getBoolean("onboarded", false) && LinuxEnvironmentManager.isBaseInstalled(context)
        )
    }
    var showEnvSetupOverlay by remember { mutableStateOf(false) }
    var useTermuxTerminalUi by remember { mutableStateOf(prefs.getBoolean("termux_ui", false)) }
    var terminalFontSize by remember { mutableStateOf(prefs.getFloat("term_font_sp", 13f)) }
    var activeProjectDir by remember {
        mutableStateOf(prefs.getString("project_dir", EnvPaths.projectsDir(context).absolutePath)!!)
    }
    var selectedTab by remember { mutableStateOf(MainTab.Chat) }

    if (!onboarded) {
        OnboardingFlow(
            onFinished = { projectPath, _ ->
                activeProjectDir = projectPath
                prefs.edit()
                    .putBoolean("onboarded", true)
                    .putString("project_dir", projectPath)
                    .apply()
                onboarded = true
            }
        )
        return
    }

    if (showEnvSetupOverlay) {
        EnvSetupScreen(onSetupComplete = { showEnvSetupOverlay = false })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("AgyDock") })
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
            MainTab.Chat -> ChatScreen(currentProjectPath = activeProjectDir, modifier = modifier)
            MainTab.Editor -> EditorScreen(projectDir = File(activeProjectDir), modifier = modifier)
            MainTab.Terminal -> TerminalScreen(
                useTermuxStyle = useTermuxTerminalUi,
                projectDir = File(activeProjectDir),
                initialFontSizeSp = terminalFontSize,
                modifier = modifier
            )
            MainTab.Browser -> BrowserScreen(modifier = modifier)
            MainTab.Usage -> UsageScreen(
                onSignInClick = {
                    scope.launch {
                        AgyCliClient.runLoginFlow(context) { url ->
                            CustomTabHelper.openAuthTab(context, url)
                        }
                    }
                },
                modifier = modifier
            )
            MainTab.Settings -> SettingsScreen(
                useTermuxTerminalUi = useTermuxTerminalUi,
                onToggleTerminalUi = { enabled ->
                    useTermuxTerminalUi = enabled
                    prefs.edit().putBoolean("termux_ui", enabled).apply()
                },
                terminalFontSize = terminalFontSize,
                onTerminalFontSizeChange = { size ->
                    terminalFontSize = size
                    prefs.edit().putFloat("term_font_sp", size).apply()
                },
                activeProjectDir = activeProjectDir,
                onProjectChanged = { newDir ->
                    activeProjectDir = newDir
                    prefs.edit().putString("project_dir", newDir).apply()
                },
                onOpenEnvSetup = { showEnvSetupOverlay = true },
                modifier = modifier
            )
        }
    }
}
