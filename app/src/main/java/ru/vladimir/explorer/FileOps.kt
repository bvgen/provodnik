package ru.vladimir.explorer

import android.webkit.MimeTypeMap
import java.io.File
import java.text.DecimalFormat
import java.util.Locale

data class FileItem(
    val file: File,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val childCount: Int,
    val hidden: Boolean,
) {
    val path: String get() = file.absolutePath
}

enum class SortBy { NAME, DATE, SIZE, TYPE }

object FileOps {

    fun list(dir: File, showHidden: Boolean, sortBy: SortBy, descending: Boolean): List<FileItem> {
        val files = dir.listFiles() ?: return emptyList()
        val items = files
            .filter { showHidden || !it.name.startsWith(".") }
            .map { toItem(it) }
        return sort(items, sortBy, descending)
    }

    fun toItem(f: File): FileItem {
        val isDir = f.isDirectory
        return FileItem(
            file = f,
            name = f.name,
            isDir = isDir,
            size = if (isDir) 0 else f.length(),
            modified = f.lastModified(),
            childCount = if (isDir) (f.list()?.size ?: 0) else 0,
            hidden = f.name.startsWith("."),
        )
    }

    fun sort(items: List<FileItem>, sortBy: SortBy, descending: Boolean): List<FileItem> {
        val byField: Comparator<FileItem> = when (sortBy) {
            SortBy.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            SortBy.DATE -> compareBy { it.modified }
            SortBy.SIZE -> compareBy { if (it.isDir) it.childCount.toLong() else it.size }
            SortBy.TYPE -> compareBy<FileItem> { extension(it.name) }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        }
        val ordered = if (descending) byField.reversed() else byField
        // Папки всегда сверху.
        return items.sortedWith(compareByDescending<FileItem> { it.isDir }.then(ordered))
    }

    /** Рекурсивный поиск по имени. Останавливается после [limit] совпадений. */
    fun search(
        root: File,
        query: String,
        showHidden: Boolean,
        limit: Int = 2000,
        isCancelled: () -> Boolean,
    ): List<FileItem> {
        val q = query.trim().lowercase(Locale.getDefault())
        if (q.isEmpty()) return emptyList()
        val result = ArrayList<FileItem>()
        val stack = ArrayDeque<File>()
        stack.addLast(root)
        while (stack.isNotEmpty() && result.size < limit) {
            if (isCancelled()) break
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (c in children) {
                if (!showHidden && c.name.startsWith(".")) continue
                if (c.name.lowercase(Locale.getDefault()).contains(q)) {
                    result.add(toItem(c))
                    if (result.size >= limit) break
                }
                if (c.isDirectory) stack.addLast(c)
            }
        }
        return result
    }

    /** Имя, которое не занято в [dir]: "файл.txt" -> "файл (1).txt". */
    fun uniqueTarget(dir: File, name: String): File {
        var target = File(dir, name)
        if (!target.exists()) return target
        val dot = name.lastIndexOf('.')
        val hasExt = dot > 0 && !File(dir, name).isDirectory
        val base = if (hasExt) name.substring(0, dot) else name
        val ext = if (hasExt) name.substring(dot) else ""
        var i = 1
        while (target.exists()) {
            target = File(dir, "$base ($i)$ext")
            i++
        }
        return target
    }

    fun isInside(child: File, parent: File): Boolean {
        val c = child.canonicalPath
        val p = parent.canonicalPath
        return c == p || c.startsWith(p + File.separator)
    }

    /** Копирует файл или папку в [destDir]. Возвращает true при успехе. */
    fun copy(src: File, destDir: File): Boolean {
        if (src.isDirectory && isInside(destDir, src)) return false
        val target = uniqueTarget(destDir, src.name)
        return try {
            if (src.isDirectory) src.copyRecursively(target, overwrite = false)
            else {
                src.copyTo(target, overwrite = false)
                target.setLastModified(src.lastModified())
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Перемещает файл или папку в [destDir]. */
    fun move(src: File, destDir: File): Boolean {
        if (src.parentFile?.canonicalPath == destDir.canonicalPath) return true
        if (src.isDirectory && isInside(destDir, src)) return false
        val target = uniqueTarget(destDir, src.name)
        if (src.renameTo(target)) return true
        // Разные разделы: копируем и удаляем исходник.
        return try {
            val ok = if (src.isDirectory) src.copyRecursively(target, overwrite = false)
            else { src.copyTo(target); true }
            ok && src.deleteRecursively()
        } catch (e: Exception) {
            false
        }
    }

    fun delete(f: File): Boolean = f.deleteRecursively()

    fun rename(f: File, newName: String): File? {
        val clean = newName.trim()
        if (clean.isEmpty() || clean.contains('/') || clean == "." || clean == "..") return null
        val target = File(f.parentFile, clean)
        if (target.exists()) return null
        return if (f.renameTo(target)) target else null
    }

    fun createFolder(dir: File, name: String): Boolean {
        val clean = name.trim()
        if (clean.isEmpty() || clean.contains('/')) return false
        val f = File(dir, clean)
        return !f.exists() && f.mkdir()
    }

    fun folderSize(f: File): Pair<Long, Int> {
        var size = 0L
        var count = 0
        f.walkTopDown().forEach {
            if (it.isFile) {
                size += it.length(); count++
            }
        }
        return size to count
    }

    fun extension(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && dot < name.length - 1) name.substring(dot + 1).lowercase(Locale.ROOT) else ""
    }

    fun mimeType(name: String): String {
        val ext = extension(name)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
            "apk" -> "application/vnd.android.package-archive"
            "log", "md", "kt", "java", "json", "xml", "csv", "ini", "conf" -> "text/plain"
            else -> "*/*"
        }
    }

    private val sizeFormat = DecimalFormat("#,##0.#")

    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes Б"
        val units = arrayOf("КБ", "МБ", "ГБ", "ТБ")
        var v = bytes.toDouble() / 1024
        var u = 0
        while (v >= 1024 && u < units.size - 1) {
            v /= 1024; u++
        }
        return sizeFormat.format(v) + " " + units[u]
    }
}
