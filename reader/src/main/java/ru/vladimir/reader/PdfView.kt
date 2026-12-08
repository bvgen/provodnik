package ru.vladimir.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val MAX_ZOOM = 5f

@Composable
fun PdfView(doc: PdfDoc, key: String, prefs: Prefs, title: String, onBack: () -> Unit) {
    val startPage = prefs.lastPage(key).coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = startPage)
    val hScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var zoom by remember { mutableFloatStateOf(1f) }
    var goTo by remember { mutableStateOf(false) }
    val page by remember { derivedStateOf { listState.firstVisibleItemIndex } }
    LaunchedEffect(page) { prefs.setLastPage(key, page) }

    fun applyZoom(newZoom: Float, focus: Offset) {
        val old = zoom
        val nz = newZoom.coerceIn(1f, MAX_ZOOM)
        val f = nz / old
        if (f == 1f) return
        val idx = listState.firstVisibleItemIndex
        val off = listState.firstVisibleItemScrollOffset
        val newX = ((hScroll.value + focus.x) * f - focus.x).roundToInt().coerceAtLeast(0)
        val newY = ((off + focus.y) * f - focus.y).roundToInt().coerceAtLeast(0)
        zoom = nz
        scope.launch {
            withFrameNanos { } // дождаться, пока страницы перестроятся под новый масштаб
            hScroll.scrollTo(newX)
            listState.scrollToItem(idx, newY)
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(title, onBack) {
            Text(
                "${page + 1} / ${doc.pageCount}",
                Modifier
                    .clickable { goTo = true }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge,
            )
            if (zoom > 1f) {
                IconButton(onClick = { applyZoom(1f, Offset.Zero) }) { Icon(Icons.Filled.ZoomOutMap, "Обычный масштаб") }
            }
        }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF404040))
                .clipToBounds(),
        ) {
            val baseWidth = maxWidth
            val basePx = with(LocalDensity.current) { baseWidth.toPx() }
            // Перерисовываем страницы не на каждый шаг жеста, а ступенями
            val step = when {
                zoom < 1.25f -> 1f
                zoom < 1.75f -> 1.5f
                zoom < 2.5f -> 2f
                else -> 3f
            }
            val renderPx = (basePx * step).roundToInt()
            val zoomNow by rememberUpdatedState(zoom)
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { p ->
                            applyZoom(if (zoomNow > 1.1f) 1f else 2.5f, p)
                        })
                    }
                    .pointerInput(Unit) {
                        // Щипок двумя пальцами — масштаб. Одним пальцем — обычная прокрутка.
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.count { it.pressed } >= 2) {
                                    val z = event.calculateZoom()
                                    if (z != 1f) applyZoom(zoomNow * z, event.calculateCentroid(useCurrent = true))
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                    .horizontalScroll(hScroll, enabled = zoom > 1f),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .width(baseWidth * zoom)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(doc.pageCount, key = { it }) { i ->
                        PdfPage(doc, i, renderPx)
                    }
                }
            }
        }
    }

    if (goTo) {
        GoToPageDialog(doc.pageCount, onDismiss = { goTo = false }) { p ->
            goTo = false
            scope.launch { listState.scrollToItem(p - 1) }
        }
    }
}

@Composable
private fun PdfPage(doc: PdfDoc, index: Int, renderPx: Int) {
    val bmp by produceState<Bitmap?>(null, index, renderPx) {
        value = doc.render(index, renderPx) ?: value
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(doc.ratios[index].coerceIn(0.05f, 20f))
            .background(Color.White),
    ) {
        bmp?.let {
            Image(
                it.asImageBitmap(), "Страница ${index + 1}",
                Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
            )
        }
    }
}

@Composable
private fun GoToPageDialog(count: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    val num = text.toIntOrNull()?.takeIf { it in 1..count }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Перейти к странице") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { v -> text = v.filter { it.isDigit() }.take(6) },
                label = { Text("Номер, от 1 до $count") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { num?.let(onGo) }),
            )
        },
        confirmButton = { TextButton(onClick = { num?.let(onGo) }, enabled = num != null) { Text("Перейти") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
