package ru.vladimir.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

@Composable
fun TopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 2.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
            if (title.isNotEmpty()) {
                Text(
                    title,
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            actions()
        }
    }
}

@Composable
fun HomeScreen(prefs: Prefs, onPick: () -> Unit, onOpenRecent: (Prefs.Recent) -> Unit) {
    var recents by remember { mutableStateOf(prefs.recents()) }
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(32.dp))
        Text("Читалка", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "PDF и Word (DOCX, DOC), а также RTF и TXT. Без рекламы и без интернета. " +
                "Файлы удобнее всего открывать прямо из проводника.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onPick, Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.FolderOpen, null)
            Spacer(Modifier.width(8.dp))
            Text("Открыть файл")
        }
        Spacer(Modifier.height(24.dp))
        if (recents.isNotEmpty()) {
            Text("Недавние", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                items(recents, key = { it.uri.toString() }) { r ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpenRecent(r) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val pdf = r.name.endsWith(".pdf", ignoreCase = true)
                        Icon(
                            if (pdf) Icons.Filled.PictureAsPdf else Icons.Filled.Description, null,
                            tint = if (pdf) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(r.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = {
                            prefs.removeRecent(r.uri)
                            recents = prefs.recents()
                        }) { Icon(Icons.Filled.Close, "Убрать из списка", Modifier.size(18.dp)) }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

private sealed interface UiState {
    data object Loading : UiState
    class Ready(val loaded: Loaded) : UiState
    class Error(val message: String) : UiState
}

@Composable
fun DocumentScreen(t: Target, prefs: Prefs, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var state by remember(t) { mutableStateOf<UiState>(UiState.Loading) }
    var version by remember(t) { mutableIntStateOf(0) }
    var editing by remember(t) { mutableStateOf(false) }
    LaunchedEffect(t, version) {
        state = try {
            UiState.Ready(Documents.load(ctx, t))
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            UiState.Error("Файл слишком большой, не хватило памяти")
        } catch (e: SecurityException) {
            UiState.Error("Нет доступа к файлу. Откройте его заново через проводник или кнопку «Открыть файл».")
        } catch (e: Exception) {
            UiState.Error(e.message ?: "Не удалось открыть файл")
        }
    }
    val current = state
    DisposableEffect(current) {
        onDispose {
            if (current is UiState.Ready) (current.loaded as? Loaded.Pdf)?.doc?.close()
        }
    }
    BackHandler(onBack = onClose)
    val docKey = t.uri.toString()
    when (current) {
        is UiState.Loading -> Column(Modifier.fillMaxSize()) {
            TopBar(t.name, onClose)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        is UiState.Error -> Column(Modifier.fillMaxSize()) {
            TopBar(t.name, onClose)
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Не получилось открыть файл", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Text(current.message, textAlign = TextAlign.Center)
                Spacer(Modifier.height(20.dp))
                Button(onClick = onClose) { Text("Закрыть") }
            }
        }
        is UiState.Ready -> when (val l = current.loaded) {
            is Loaded.Pdf -> PdfView(l.doc, docKey, prefs, t.name, onClose)
            is Loaded.Html -> {
                val edit = l.edit
                if (editing && edit != null) {
                    EditorScreen(t, edit) { saved ->
                        editing = false
                        if (saved) version++ // перечитать изменённый файл
                    }
                } else {
                    key(l) { // новый WebView, когда файл перечитан после сохранения
                        HtmlView(l.html, docKey, prefs, t.name, onClose, onEdit = edit?.let { { editing = true } })
                    }
                }
            }
        }
    }
}
