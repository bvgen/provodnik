package ru.vladimir.explorer

import android.app.Application
import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class Clipboard(val files: List<File>, val cut: Boolean)

data class StorageRoot(val title: String, val dir: File)

class ExplorerViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val internalRoot: File = Environment.getExternalStorageDirectory()

    var currentDir by mutableStateOf(internalRoot)
        private set
    var items by mutableStateOf<List<FileItem>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var selection by mutableStateOf<Set<String>>(emptySet())
        private set
    var clipboard by mutableStateOf<Clipboard?>(null)
        private set
    var busyText by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    var sortBy by mutableStateOf(SortBy.valueOf(prefs.getString("sortBy", SortBy.NAME.name)!!))
        private set
    var descending by mutableStateOf(prefs.getBoolean("descending", false))
        private set
    var showHidden by mutableStateOf(prefs.getBoolean("showHidden", false))
        private set

    // Поиск
    var searchActive by mutableStateOf(false)
        private set
    var searchQuery by mutableStateOf("")
        private set
    var searchResults by mutableStateOf<List<FileItem>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    private var searchJob: Job? = null
    private var loadJob: Job? = null

    /** Позиции прокрутки по папкам, чтобы при возврате оказаться там же. */
    val scrollPositions = HashMap<String, Int>()

    val selectionMode: Boolean get() = selection.isNotEmpty()

    fun storageRoots(): List<StorageRoot> {
        val sm = getApplication<Application>().getSystemService(StorageManager::class.java)
        val ctx = getApplication<Application>()
        val roots = sm.storageVolumes.mapNotNull { v ->
            val dir = v.directory ?: return@mapNotNull null
            StorageRoot(v.getDescription(ctx) ?: dir.name, dir)
        }
        return roots.ifEmpty { listOf(StorageRoot("Внутренняя память", internalRoot)) }
    }

    fun quickFolders(): List<StorageRoot> = listOf(
        "Загрузки" to Environment.DIRECTORY_DOWNLOADS,
        "Камера (DCIM)" to Environment.DIRECTORY_DCIM,
        "Изображения" to Environment.DIRECTORY_PICTURES,
        "Документы" to Environment.DIRECTORY_DOCUMENTS,
        "Музыка" to Environment.DIRECTORY_MUSIC,
        "Видео" to Environment.DIRECTORY_MOVIES,
    ).map { (title, name) -> StorageRoot(title, File(internalRoot, name)) }
        .filter { it.dir.isDirectory }

    fun refresh() {
        val dir = currentDir
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            // Индикатор только если чтение папки заметно затянулось.
            val spinner = launch { delay(150); loading = true }
            val list = withContext(Dispatchers.IO) { FileOps.list(dir, showHidden, sortBy, descending) }
            spinner.cancel()
            loading = false
            if (dir == currentDir) {
                items = list
                val alive = list.map { it.path }.toSet()
                selection = selection.filter { it in alive }.toSet()
            }
        }
    }

    fun open(dir: File) {
        if (!dir.isDirectory) return
        if (!dir.canRead()) {
            message = "Нет доступа к папке"
            return
        }
        closeSearch()
        selection = emptySet()
        currentDir = dir
        items = emptyList()
        refresh()
    }

    /** Назад: на уровень вверх. false, если идти некуда. */
    fun goUp(): Boolean {
        val parent = currentDir.parentFile ?: return false
        val atRoot = storageRoots().any { it.dir.absolutePath == currentDir.absolutePath }
        if (atRoot || !parent.canRead()) return false
        open(parent)
        return true
    }

    fun canGoUp(): Boolean {
        val atRoot = storageRoots().any { it.dir.absolutePath == currentDir.absolutePath }
        return !atRoot && currentDir.parentFile?.canRead() == true
    }

    // ---------- Выделение ----------

    fun toggleSelect(item: FileItem) {
        selection = if (item.path in selection) selection - item.path else selection + item.path
    }

    fun selectAll() {
        val source = if (searchActive) searchResults else items
        selection = source.map { it.path }.toSet()
    }

    fun clearSelection() {
        selection = emptySet()
    }

    private fun selectedFiles(): List<File> = selection.map { File(it) }

    // ---------- Сортировка и вид ----------

    fun setSort(by: SortBy) {
        if (sortBy == by) descending = !descending else {
            sortBy = by; descending = by == SortBy.DATE || by == SortBy.SIZE
        }
        prefs.edit().putString("sortBy", sortBy.name).putBoolean("descending", descending).apply()
        items = FileOps.sort(items, sortBy, descending)
        searchResults = FileOps.sort(searchResults, sortBy, descending)
    }

    fun toggleHidden() {
        showHidden = !showHidden
        prefs.edit().putBoolean("showHidden", showHidden).apply()
        refresh()
    }

    // ---------- Операции ----------

    fun copySelection(cut: Boolean) {
        val files = selectedFiles()
        if (files.isEmpty()) return
        clipboard = Clipboard(files, cut)
        selection = emptySet()
        message = (if (cut) "Вырезано: " else "Скопировано: ") + files.size +
            ". Откройте нужную папку и нажмите «Вставить»."
    }

    fun cancelClipboard() {
        clipboard = null
    }

    fun paste() {
        val clip = clipboard ?: return
        val dest = currentDir
        runOp(if (clip.cut) "Перемещение…" else "Копирование…") {
            var ok = 0
            var fail = 0
            for (f in clip.files) {
                val success = if (clip.cut) FileOps.move(f, dest) else FileOps.copy(f, dest)
                if (success) ok++ else fail++
            }
            if (clip.cut) clipboard = null
            report(if (clip.cut) "Перемещено" else "Скопировано", ok, fail)
        }
    }

    fun deleteSelection() {
        val files = selectedFiles()
        selection = emptySet()
        runOp("Удаление…") {
            var ok = 0
            var fail = 0
            files.forEach { if (FileOps.delete(it)) ok++ else fail++ }
            if (searchActive) {
                val gone = files.map { it.absolutePath }.toSet()
                searchResults = searchResults.filter { it.path !in gone }
            }
            report("Удалено", ok, fail)
        }
    }

    fun rename(item: File, newName: String) {
        selection = emptySet()
        runOp(null) {
            val res = FileOps.rename(item, newName)
            message = if (res == null) "Не удалось переименовать (имя занято или недопустимо)" else null
            if (res != null && searchActive) {
                searchResults = searchResults.map { if (it.file == item) FileOps.toItem(res) else it }
            }
        }
    }

    fun createFolder(name: String) {
        val dir = currentDir
        runOp(null) {
            if (!FileOps.createFolder(dir, name)) message = "Не удалось создать папку"
        }
    }

    fun requestFolderSize(f: File, onResult: (Long, Int) -> Unit) {
        viewModelScope.launch {
            val (s, c) = withContext(Dispatchers.IO) { FileOps.folderSize(f) }
            onResult(s, c)
        }
    }

    private fun report(verb: String, ok: Int, fail: Int) {
        message = if (fail == 0) "$verb: $ok" else "$verb: $ok, с ошибкой: $fail"
    }

    private fun runOp(text: String?, block: suspend () -> Unit) {
        viewModelScope.launch {
            busyText = text
            try {
                withContext(Dispatchers.IO) { block() }
            } finally {
                busyText = null
            }
            refresh()
        }
    }

    fun consumeMessage() {
        message = null
    }

    fun showMessage(text: String) {
        message = text
    }

    // ---------- Поиск ----------

    fun openSearch() {
        selection = emptySet()
        searchActive = true
    }

    fun closeSearch() {
        searchJob?.cancel()
        searchActive = false
        searchQuery = ""
        searchResults = emptyList()
        searching = false
    }

    fun updateQuery(q: String) {
        searchQuery = q
        searchJob?.cancel()
        if (q.isBlank()) {
            searchResults = emptyList(); searching = false; return
        }
        val root = currentDir
        searchJob = viewModelScope.launch {
            delay(300) // ждём, пока пользователь допечатает
            searching = true
            val res = withContext(Dispatchers.IO) {
                FileOps.search(root, q, showHidden) { !isActive }
            }
            searchResults = FileOps.sort(res, sortBy, descending)
            searching = false
        }
    }
}
