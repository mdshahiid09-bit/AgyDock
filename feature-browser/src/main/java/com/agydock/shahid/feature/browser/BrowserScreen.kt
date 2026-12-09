package com.agydock.shahid.feature.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.UUID

object CustomTabHelper {
    fun openAuthTab(context: Context, url: String) {
        val intent = CustomTabsIntent.Builder().build()
        intent.launchUrl(context, Uri.parse(url))
    }
}

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val url: String
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val tabs = remember { mutableStateListOf(BrowserTab(title = "Localhost", url = "http://127.0.0.1:3000")) }
    var selectedTabIdx by remember { mutableIntStateOf(0) }
    val webViews = remember { mutableStateMapOf<String, WebView>() }

    val activeTab = tabs.getOrNull(selectedTabIdx)
    var urlInput by remember(activeTab?.id, activeTab?.url) {
        mutableStateOf(activeTab?.url ?: "http://127.0.0.1:3000")
    }
    val bookmarks = remember {
        mutableStateListOf("http://127.0.0.1:3000", "http://127.0.0.1:8080", "http://127.0.0.1:5173", "https://antigravity.google")
    }
    val history = remember { mutableStateListOf<String>() }
    val consoleLogs = remember { mutableStateListOf<String>() }
    var showDevTools by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ScrollableTabRow(
                selectedTabIndex = selectedTabIdx.coerceIn(0, (tabs.size - 1).coerceAtLeast(0)),
                modifier = Modifier.weight(1f)
            ) {
                tabs.forEachIndexed { idx, tab ->
                    Tab(
                        selected = idx == selectedTabIdx,
                        onClick = { selectedTabIdx = idx },
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tab.title)
                                if (tabs.size > 1) {
                                    Spacer(Modifier.width(4.dp))
                                    IconButton(onClick = {
                                        webViews.remove(tab.id)?.destroy()
                                        tabs.removeAt(idx)
                                        if (selectedTabIdx >= tabs.size) selectedTabIdx = (tabs.size - 1).coerceAtLeast(0)
                                    }) { Icon(Icons.Outlined.Close, contentDescription = "Close") }
                                }
                            }
                        }
                    )
                }
            }
            IconButton(onClick = {
                tabs.add(BrowserTab(title = "Tab ${tabs.size + 1}", url = "http://127.0.0.1:8080"))
                selectedTabIdx = tabs.lastIndex
            }) { Icon(Icons.Outlined.Add, contentDescription = "New tab") }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    val target = if (urlInput.startsWith("http")) urlInput else "https://$urlInput"
                    val tab = activeTab ?: return@KeyboardActions
                    tabs[selectedTabIdx] = tab.copy(url = target)
                    webViews[tab.id]?.loadUrl(target)
                }),
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { activeTab?.let { webViews[it.id]?.reload() } }) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Reload")
            }
            IconButton(onClick = {
                if (urlInput !in bookmarks) bookmarks.add(urlInput)
            }) {
                Icon(Icons.Outlined.BookmarkAdd, contentDescription = "Bookmark")
            }
            IconButton(onClick = { showHistory = !showHistory }) {
                Icon(Icons.Outlined.History, contentDescription = "History")
            }
            IconButton(onClick = { showDevTools = !showDevTools }) {
                Icon(Icons.Outlined.BugReport, contentDescription = "DevTools Console")
            }
        }

        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            bookmarks.forEach { bm ->
                AssistChip(
                    onClick = {
                        val tab = activeTab ?: return@AssistChip
                        urlInput = bm
                        tabs[selectedTabIdx] = tab.copy(url = bm)
                        webViews[tab.id]?.loadUrl(bm)
                    },
                    label = { Text(bm.removePrefix("http://").removePrefix("https://")) }
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (activeTab != null) {
                AndroidView(
                    factory = { ctx ->
                        webViews.getOrPut(activeTab.id) {
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        if (url != null) {
                                            if (history.lastOrNull() != url) history.add(url)
                                            val idx = tabs.indexOfFirst { it.id == activeTab.id }
                                            if (idx >= 0) {
                                                tabs[idx] = tabs[idx].copy(
                                                    title = view?.title?.take(14) ?: "Page",
                                                    url = url
                                                )
                                            }
                                        }
                                    }
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                                        if (cm != null) {
                                            consoleLogs.add("[${cm.messageLevel()}] ${cm.message()}")
                                            if (consoleLogs.size > 200) consoleLogs.removeAt(0)
                                        }
                                        return true
                                    }
                                }
                                setDownloadListener { url, _, _, mimetype, _ ->
                                    val req = DownloadManager.Request(Uri.parse(url))
                                        .setMimeType(mimetype)
                                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                        .setDestinationInExternalPublicDir(
                                            Environment.DIRECTORY_DOWNLOADS,
                                            Uri.parse(url).lastPathSegment ?: "download"
                                        )
                                    val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                                    dm.enqueue(req)
                                }
                                loadUrl(activeTab.url)
                            }
                        }
                    },
                    update = { view ->
                        if (view.url != activeTab.url && view.url == null) {
                            view.loadUrl(activeTab.url)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        if (showHistory) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .padding(8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                LazyColumn(modifier = Modifier.padding(8.dp)) {
                    items(history.reversed()) { url ->
                        Text(
                            text = url,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    activeTab?.let { webViews[it.id]?.loadUrl(url) }
                                    showHistory = false
                                }
                                .padding(vertical = 3.dp)
                        )
                    }
                }
            }
        }

        if (showDevTools) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .padding(8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                LazyColumn(modifier = Modifier.padding(8.dp)) {
                    items(consoleLogs) { log ->
                        Text(log, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
