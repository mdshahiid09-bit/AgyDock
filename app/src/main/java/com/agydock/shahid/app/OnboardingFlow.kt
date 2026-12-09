package com.agydock.shahid.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.agydock.shahid.core.agy.AgyCliClient
import com.agydock.shahid.core.agy.AgyDefaults
import com.agydock.shahid.core.agy.AgyModelInfo
import com.agydock.shahid.core.env.EnvPaths
import com.agydock.shahid.core.env.EnvSetupScreen
import com.agydock.shahid.feature.browser.CustomTabHelper
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun OnboardingFlow(
    onFinished: (selectedProjectDir: String, selectedModelId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(0) }
    var models by remember { mutableStateOf(AgyDefaults.fallbackModels) }
    var isOfflineModels by remember { mutableStateOf(true) }
    var selectedModel by remember { mutableStateOf(AgyDefaults.fallbackModels.first().id) }
    var projectName by remember { mutableStateOf("my-first-app") }
    var loginStatus by remember { mutableStateOf<String?>(null) }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    when (step) {
        0 -> {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Welcome to AgyDock", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Code from your phone using the official Antigravity CLI (agy) inside an on-device Linux environment.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Permissions", style = MaterialTheme.typography.titleMedium)
                        Text("• Notifications (background agent tasks)\n• Storage / All files access\n• Microphone (voice input)\n• Background foreground service")
                        Spacer(Modifier.height(6.dp))
                        Button(onClick = {
                            val perms = buildList {
                                add(Manifest.permission.RECORD_AUDIO)
                                add(Manifest.permission.READ_EXTERNAL_STORAGE)
                                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                            permLauncher.launch(perms.toTypedArray())
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                    )
                                }
                            }
                        }) { Text("Grant Permissions") }
                    }
                }
                Button(onClick = { step = 1 }, modifier = Modifier.fillMaxWidth()) {
                    Text("Next: Environment Setup")
                }
            }
        }
        1 -> {
            EnvSetupScreen(
                onSetupComplete = { step = 2 },
                modifier = modifier
            )
        }
        2 -> {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Sign in to Antigravity", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "AgyDock delegates authentication directly to the official agy CLI using Chrome Custom Tabs.",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (loginStatus != null) {
                    Text(loginStatus!!, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = {
                    loginStatus = "Starting agy login..."
                    scope.launch {
                        val ok = AgyCliClient.runLoginFlow(context) { url ->
                            CustomTabHelper.openAuthTab(context, url)
                        }
                        loginStatus = if (ok) "Login completed!" else "Login finished or skipped."
                    }
                }) { Text("Sign in with Google (Custom Tab)") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { step = 3 }) { Text("Continue") }
                    OutlinedButton(onClick = { step = 3 }) { Text("Skip") }
                }
            }
        }
        3 -> {
            LaunchedEffect(Unit) {
                val res = AgyCliClient.fetchModels(context)
                models = res.models
                isOfflineModels = res.isOfflineFallback
                if (models.isNotEmpty()) selectedModel = models.first().id
            }
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Choose Agent & Model", style = MaterialTheme.typography.headlineSmall)
                Text(
                    if (isOfflineModels) "Agent: Antigravity (agy) — offline fallback model list" else "Agent: Antigravity (agy)",
                    style = MaterialTheme.typography.titleMedium
                )
                models.forEach { m: AgyModelInfo ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selectedModel == m.id, onClick = { selectedModel = m.id })
                        Text(m.displayName)
                    }
                }
                Button(onClick = { step = 4 }, modifier = Modifier.fillMaxWidth()) {
                    Text("Next: Workspace")
                }
            }
        }
        4 -> {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Start Coding", style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(
                    value = projectName,
                    onValueChange = { projectName = it },
                    label = { Text("Project folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val dir = File(EnvPaths.projectsDir(context), projectName.trim().ifEmpty { "default" })
                        if (!dir.exists()) dir.mkdirs()
                        onFinished(dir.absolutePath, selectedModel)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Create / Open Project") }
            }
        }
    }
}
