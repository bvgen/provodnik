package ru.vladimir.explorer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import ru.vladimir.explorer.FileItem
import ru.vladimir.explorer.FileOps
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirmText: String,
    selectBaseName: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val dot = initial.lastIndexOf('.')
    val end = if (selectBaseName && dot > 0) dot else initial.length
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, end))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(
                enabled = value.text.isNotBlank(),
                onClick = { onConfirm(value.text) },
            ) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
fun DeleteDialog(count: Int, singleName: String?, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Удалить?") },
        text = {
            Text(
                if (singleName != null) "«$singleName» будет удалён без возможности восстановления."
                else "Объектов: $count. Они будут удалены без возможности восстановления.",
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Удалить", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

private val dateFormat = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("ru"))

fun formatDate(ms: Long): String = dateFormat.format(Date(ms))

@Composable
fun PropertiesDialog(item: FileItem, folderSize: Pair<Long, Int>?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name) },
        text = {
            Column {
                Prop("Путь", item.path)
                if (item.isDir) {
                    Prop(
                        "Размер",
                        folderSize?.let { "${FileOps.formatSize(it.first)} (файлов: ${it.second})" } ?: "считаю…",
                    )
                } else {
                    Prop("Размер", "${FileOps.formatSize(item.size)} (${item.size} байт)")
                    Prop("Тип", FileOps.mimeType(item.name))
                }
                Prop("Изменён", formatDate(item.modified))
                val f = item.file
                Prop("Права", buildString {
                    append(if (f.canRead()) "чтение" else "нет чтения")
                    append(if (f.canWrite()) ", запись" else ", только чтение")
                })
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun Prop(label: String, value: String) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    Text(value, style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(10.dp))
}
