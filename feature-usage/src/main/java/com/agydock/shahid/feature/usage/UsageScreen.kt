package com.agydock.shahid.feature.usage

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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.agydock.shahid.core.agy.AgyCliClient
import com.agydock.shahid.core.agy.AgyDefaults
import com.agydock.shahid.core.agy.AgyModelInfo
import com.agydock.shahid.core.agy.UsageReport
import kotlinx.coroutines.launch

@Composable
fun UsageScreen(
    onSignInClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<UsageReport?>(null) }
    var models by remember { mutableStateOf<List<AgyModelInfo>>(AgyDefaults.fallbackModels) }
    var isOfflineModels by remember { mutableStateOf(true) }
    var isLoading by remember { mutableStateOf(false) }

    fun refresh(force: Boolean) {
        scope.launch {
            isLoading = true
            report = AgyCliClient.fetchUsage(context, forceRefresh = force)
            val mRes = AgyCliClient.fetchModels(context)
            models = mRes.models
            isOfflineModels = mRes.isOfflineFallback
            isLoading = false
        }
    }

    LaunchedEffect(Unit) {
        refresh(force = false)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Usage & Quota", style = MaterialTheme.typography.headlineSmall)
            IconButton(onClick = { refresh(force = true) }, enabled = !isLoading) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh usage")
            }
        }

        if (isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        val current = report
        if (current != null) {
            when {
                current.isSignedOut -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Account Status: Signed Out", style = MaterialTheme.typography.titleMedium)
                            Text("Sign in with your Google account via agy to view live quota and use cloud models.")
                            Button(onClick = onSignInClick) {
                                Text("Sign In with agy")
                            }
                        }
                    }
                }
                current.error != null -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Could not load usage", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(4.dp))
                            Text(current.error.orEmpty(), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                else -> {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Account Status: Signed In", style = MaterialTheme.typography.titleMedium)
                            if (current.description.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(current.description, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    current.groups.forEach { group ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(group.name, style = MaterialTheme.typography.titleMedium)
                                group.buckets.forEach { bucket ->
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(bucket.name, style = MaterialTheme.typography.bodyMedium)
                                            Text("${bucket.remainingPercent}%", style = MaterialTheme.typography.labelLarge)
                                        }
                                        LinearProgressIndicator(
                                            progress = { bucket.remainingFraction.toFloat().coerceIn(0f, 1f) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Text(
                                            text = "Resets: ${bucket.resetTimeIso}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Available Models card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (isOfflineModels) "Available Models (offline fallback)" else "Available Models",
                    style = MaterialTheme.typography.titleMedium
                )
                models.forEach { model ->
                    Text("• ${model.displayName} (${model.id})", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
