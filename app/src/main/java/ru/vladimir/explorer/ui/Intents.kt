package ru.vladimir.explorer.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import ru.vladimir.explorer.FileOps
import java.io.File

private fun uriFor(ctx: Context, f: File): Uri =
    FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)

fun openFile(ctx: Context, f: File, forceChooser: Boolean = false) {
    if (!forceChooser && f.name.endsWith(".apk", ignoreCase = true) &&
        !ctx.packageManager.canRequestPackageInstalls()
    ) {
        // Без этого разрешения система молча не открывает установщик
        Toast.makeText(
            ctx,
            "Разрешите проводнику устанавливать приложения и нажмите на файл ещё раз",
            Toast.LENGTH_LONG,
        ).show()
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: ActivityNotFoundException) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return
    }
    val uri = uriFor(ctx, f)
    val mime = if (forceChooser) "*/*" else FileOps.mimeType(f.name)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
    try {
        ctx.startActivity(if (forceChooser) Intent.createChooser(intent, "Открыть с помощью") else intent)
    } catch (e: ActivityNotFoundException) {
        if (!forceChooser) openFile(ctx, f, forceChooser = true)
        else Toast.makeText(ctx, "Нет приложения, чтобы открыть этот файл", Toast.LENGTH_SHORT).show()
    }
}

fun shareFiles(ctx: Context, files: List<File>) {
    val onlyFiles = files.filter { it.isFile }
    if (onlyFiles.isEmpty()) {
        Toast.makeText(ctx, "Папки отправить нельзя, выберите файлы", Toast.LENGTH_SHORT).show()
        return
    }
    val uris = ArrayList(onlyFiles.map { uriFor(ctx, it) })
    val mimes = onlyFiles.map { FileOps.mimeType(it.name) }.distinct()
    val type = if (mimes.size == 1) mimes[0] else "*/*"
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }
    intent.type = type
    intent.clipData = ClipData.newRawUri(null, uris[0]).apply {
        uris.drop(1).forEach { addItem(ClipData.Item(it)) }
    }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(intent, "Отправить"))
}
