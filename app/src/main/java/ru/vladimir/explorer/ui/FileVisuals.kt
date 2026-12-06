package ru.vladimir.explorer.ui

import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.vladimir.explorer.FileItem
import ru.vladimir.explorer.FileOps

private enum class Kind { FOLDER, IMAGE, VIDEO, AUDIO, PDF, ARCHIVE, APK, DOC, SHEET, CODE, OTHER }

private fun kindOf(item: FileItem): Kind {
    if (item.isDir) return Kind.FOLDER
    return when (FileOps.extension(item.name)) {
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif" -> Kind.IMAGE
        "mp4", "mkv", "avi", "mov", "webm", "3gp", "m4v" -> Kind.VIDEO
        "mp3", "flac", "ogg", "opus", "wav", "m4a", "aac", "amr" -> Kind.AUDIO
        "pdf" -> Kind.PDF
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz" -> Kind.ARCHIVE
        "apk", "apks", "xapk" -> Kind.APK
        "txt", "doc", "docx", "odt", "rtf", "md", "epub", "fb2" -> Kind.DOC
        "xls", "xlsx", "ods", "csv" -> Kind.SHEET
        "kt", "java", "py", "js", "html", "css", "json", "xml", "sh", "log", "ini", "conf" -> Kind.CODE
        else -> Kind.OTHER
    }
}

private fun iconFor(kind: Kind): Pair<ImageVector, Color> = when (kind) {
    Kind.FOLDER -> Icons.Filled.Folder to Color(0xFFF5B642)
    Kind.IMAGE -> Icons.Filled.Image to Color(0xFF4CAF50)
    Kind.VIDEO -> Icons.Filled.Movie to Color(0xFFE53935)
    Kind.AUDIO -> Icons.Filled.MusicNote to Color(0xFFAB47BC)
    Kind.PDF -> Icons.Filled.PictureAsPdf to Color(0xFFD32F2F)
    Kind.ARCHIVE -> Icons.Filled.FolderZip to Color(0xFF8D6E63)
    Kind.APK -> Icons.Filled.Android to Color(0xFF3DDC84)
    Kind.DOC -> Icons.Filled.Description to Color(0xFF42A5F5)
    Kind.SHEET -> Icons.Filled.TableChart to Color(0xFF2E7D32)
    Kind.CODE -> Icons.Filled.Code to Color(0xFF78909C)
    Kind.OTHER -> Icons.Filled.InsertDriveFile to Color(0xFF90A4AE)
}

private val thumbCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

private fun loadThumb(item: FileItem, kind: Kind): Bitmap? {
    val key = item.path + ":" + item.modified
    thumbCache.get(key)?.let { return it }
    val bmp = try {
        when (kind) {
            Kind.IMAGE -> ThumbnailUtils.createImageThumbnail(item.file, Size(128, 128), null)
            Kind.VIDEO -> ThumbnailUtils.createVideoThumbnail(item.file, Size(128, 128), null)
            else -> null
        }
    } catch (e: Exception) {
        null
    }
    if (bmp != null) thumbCache.put(key, bmp)
    return bmp
}

/** Значок файла; для фото и видео — миниатюра. */
@Composable
fun FileIcon(item: FileItem, modifier: Modifier = Modifier) {
    val kind = kindOf(item)
    val (icon, tint) = iconFor(kind)
    val thumb by produceState<ImageBitmap?>(null, item.path, item.modified) {
        value = if (kind == Kind.IMAGE || kind == Kind.VIDEO) {
            withContext(Dispatchers.IO) { loadThumb(item, kind)?.asImageBitmap() }
        } else null
    }
    Box(
        modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center,
    ) {
        val t = thumb
        if (t != null) {
            Image(t, null, Modifier.size(44.dp), contentScale = ContentScale.Crop)
        } else {
            Icon(icon, null, tint = tint, modifier = Modifier.size(26.dp))
        }
    }
}
