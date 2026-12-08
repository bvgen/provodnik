package ru.vladimir.reader

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

@Composable
fun HtmlView(html: String, key: String, prefs: Prefs, title: String, onBack: () -> Unit, onEdit: (() -> Unit)? = null) {
    var textZoom by remember { mutableIntStateOf(prefs.textZoom) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf("") }
    var webView by remember { mutableStateOf<WebView?>(null) }

    fun setZoom(z: Int) {
        textZoom = z.coerceIn(50, 300)
        prefs.textZoom = textZoom
    }

    Column(Modifier.fillMaxSize()) {
        if (!searching) {
            TopBar(title, onBack) {
                IconButton(onClick = { setZoom(textZoom - 15) }) { Icon(Icons.Filled.TextDecrease, "Мельче") }
                IconButton(onClick = { setZoom(textZoom + 15) }) { Icon(Icons.Filled.TextIncrease, "Крупнее") }
                IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "Поиск") }
                if (onEdit != null) IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "Редактировать") }
            }
        } else {
            TopBar("", onBack = {
                searching = false
                query = ""
                matches = ""
                webView?.clearMatches()
            }) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Найти в тексте") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { webView?.findAllAsync(query) }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                    ),
                )
                if (matches.isNotEmpty()) {
                    Text(matches, style = MaterialTheme.typography.labelMedium)
                }
                IconButton(onClick = { webView?.findNext(false) }) { Icon(Icons.Filled.KeyboardArrowUp, "Предыдущее") }
                IconButton(onClick = { webView?.findNext(true) }) { Icon(Icons.Filled.KeyboardArrowDown, "Следующее") }
            }
        }
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.apply {
                        javaScriptEnabled = false
                        blockNetworkLoads = true
                        allowFileAccess = false
                        allowContentAccess = false
                        builtInZoomControls = true
                        displayZoomControls = false
                        setSupportZoom(true)
                        loadWithOverviewMode = false
                        useWideViewPort = true
                    }
                    setFindListener { active, total, done ->
                        if (done) matches = if (total == 0) "0" else "${active + 1}/$total"
                    }
                    val startScroll = prefs.lastScroll(key)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                        override fun onPageFinished(view: WebView, url: String?) {
                            if (startScroll > 0f) {
                                view.postDelayed({
                                    val h = view.contentHeight * view.resources.displayMetrics.density
                                    view.scrollTo(0, (startScroll * h).toInt())
                                }, 250)
                            }
                        }
                    }
                    loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                    webView = this
                }
            },
            update = { it.settings.textZoom = textZoom },
            onRelease = { wv ->
                val h = wv.contentHeight * wv.resources.displayMetrics.density
                if (h > 0) prefs.setLastScroll(key, wv.scrollY / h)
                wv.destroy()
            },
        )
    }
}
