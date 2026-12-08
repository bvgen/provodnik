package ru.vladimir.reader

import android.content.Context
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.vladimir.reader.convert.DocxEditor
import ru.vladimir.reader.convert.TxtConverter

/** Правка одного файла: текст для редактора и как превратить его обратно в байты файла. */
private abstract class EditSession {
    abstract val text: String
    abstract val mime: String
    /** Готовит содержимое файла. Второе значение — пояснение для человека (или null). */
    abstract fun build(edited: String): Pair<ByteArray, String?>
    abstract fun saved(bytes: ByteArray)
}

private class TxtSession(private var decoded: TxtConverter.Decoded) : EditSession() {
    override val text get() = decoded.editText
    override val mime = "text/plain"
    override fun build(edited: String): Pair<ByteArray, String?> {
        val (bytes, toUtf8) = decoded.encode(edited)
        return bytes to if (toUtf8) "В старой кодировке нет некоторых символов, файл сохранён в UTF-8" else null
    }
    override fun saved(bytes: ByteArray) { decoded = TxtConverter.decodeDetailed(bytes) }
}

private class DocxSession(bytes: ByteArray) : EditSession() {
    private var editor = DocxEditor.open(bytes)
    override val text get() = editor.text
    override val mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    override fun build(edited: String): Pair<ByteArray, String?> = editor.save(edited) to null
    override fun saved(bytes: ByteArray) { editor = DocxEditor.open(bytes) }
}

/**
 * Экран правки. [onClose] получает true, если файл был сохранён (тогда просмотр перечитывает его).
 */
@Composable
fun EditorScreen(t: Target, source: EditSource, onClose: (saved: Boolean) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val session by produceState<Result<EditSession>?>(null, source) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                when (source) {
                    is EditSource.Txt -> TxtSession(source.decoded)
                    is EditSource.Docx -> DocxSession(source.bytes)
                }
            }
        }
    }
    var editText by remember { mutableStateOf<EditText?>(null) }
    var dirty by remember { mutableStateOf(false) }
    var savedOnce by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var askClose by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<Pair<String, ByteArray?>?>(null) }
    var pendingCopy by remember { mutableStateOf<ByteArray?>(null) }

    val copyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(session?.getOrNull()?.mime ?: "*/*"),
    ) { uri: Uri? ->
        val bytes = pendingCopy
        pendingCopy = null
        if (uri != null && bytes != null) {
            scope.launch {
                try {
                    Documents.write(ctx, uri, bytes)
                    toast(ctx, "Копия сохранена")
                    dirty = false
                } catch (e: Exception) {
                    toast(ctx, "Не удалось сохранить копию: ${e.message}")
                }
            }
        }
    }

    fun save(thenClose: Boolean) {
        val s = session?.getOrNull() ?: return
        val text = editText?.text?.toString() ?: return
        saving = true
        scope.launch {
            var bytes: ByteArray? = null
            try {
                val (b, note) = withContext(Dispatchers.Default) { s.build(text) }
                bytes = b
                Documents.write(ctx, t.uri, b)
                withContext(Dispatchers.Default) { s.saved(b) }
                dirty = false
                savedOnce = true
                toast(ctx, note ?: "Сохранено")
                if (thenClose) onClose(true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                failed = "Это приложение не разрешило менять файл. Можно сохранить копию в другом месте." to bytes
            } catch (e: Exception) {
                failed = (e.message ?: "Не удалось сохранить") to bytes
            } finally {
                saving = false
            }
        }
    }

    fun tryClose() {
        if (dirty) askClose = true else onClose(savedOnce)
    }

    BackHandler(onBack = ::tryClose)

    Column(Modifier.fillMaxSize()) {
        TopBar("Правка: " + t.name, ::tryClose) {
            if (saving) {
                CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
            } else {
                IconButton(onClick = { save(false) }, enabled = dirty) { Icon(Icons.Filled.Save, "Сохранить") }
            }
        }
        val s = session
        when {
            s == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            s.isFailure -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("Этот файл не получается редактировать: ${s.exceptionOrNull()?.message ?: ""}")
            }
            else -> {
                val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
                val initial = s.getOrThrow().text
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .imePadding(),
                    factory = { c ->
                        EditText(c).apply {
                            setText(initial)
                            gravity = Gravity.TOP or Gravity.START
                            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                            isSingleLine = false
                            setHorizontallyScrolling(false)
                            background = null
                            setTextColor(textColor)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                            val pad = (12 * resources.displayMetrics.density).toInt()
                            setPadding(pad, pad, pad, pad)
                            addTextChangedListener(object : TextWatcher {
                                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                                override fun afterTextChanged(e: Editable?) { dirty = true }
                            })
                            editText = this
                        }
                    },
                )
            }
        }
    }

    if (askClose) {
        AlertDialog(
            onDismissRequest = { askClose = false },
            title = { Text("Сохранить изменения?") },
            confirmButton = {
                TextButton(onClick = { askClose = false; save(thenClose = true) }) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { askClose = false; onClose(savedOnce) }) { Text("Не сохранять") }
            },
        )
    }

    failed?.let { (message, bytes) ->
        AlertDialog(
            onDismissRequest = { failed = null },
            title = { Text("Не сохранилось") },
            text = { Text(message) },
            confirmButton = {
                if (bytes != null) {
                    TextButton(onClick = {
                        failed = null
                        pendingCopy = bytes
                        copyLauncher.launch(t.name)
                    }) { Text("Сохранить копию") }
                } else {
                    TextButton(onClick = { failed = null }) { Text("Понятно") }
                }
            },
            dismissButton = if (bytes != null) {
                { TextButton(onClick = { failed = null }) { Text("Отмена") } }
            } else null,
        )
    }
}

private fun toast(ctx: Context, text: String) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()
