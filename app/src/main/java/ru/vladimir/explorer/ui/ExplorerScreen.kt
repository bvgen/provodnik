package ru.vladimir.explorer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.vladimir.explorer.ExplorerViewModel
import ru.vladimir.explorer.FileItem
import ru.vladimir.explorer.FileOps
import ru.vladimir.explorer.SortBy
import java.io.File

private sealed interface DialogState {
    data object NewFolder : DialogState
    data class Rename(val file: File) : DialogState
    data object Delete : DialogState
    data class Properties(val item: FileItem) : DialogState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExplorerScreen(vm: ExplorerViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbar = remember { SnackbarHostState() }
    var dialog by remember { mutableStateOf<DialogState?>(null) }

    // Сообщения от модели — во всплывающую плашку.
    val msg = vm.message
    LaunchedEffect(msg) {
        if (msg != null) {
            vm.consumeMessage()
            snackbar.showSnackbar(msg)
        }
    }

    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }
    BackHandler(enabled = !drawerState.isOpen && vm.selectionMode) { vm.clearSelection() }
    BackHandler(enabled = !drawerState.isOpen && !vm.selectionMode && vm.searchActive) { vm.closeSearch() }
    BackHandler(enabled = !drawerState.isOpen && !vm.selectionMode && !vm.searchActive && vm.canGoUp()) {
        vm.goUp()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            Drawer(vm) { dir ->
                vm.open(dir)
                scope.launch { drawerState.close() }
            }
        },
    ) {
        Scaffold(
            topBar = {
                when {
                    vm.selectionMode -> SelectionBar(vm)
                    vm.searchActive -> SearchBar(vm)
                    else -> MainBar(
                        vm,
                        onMenu = { scope.launch { drawerState.open() } },
                        onNewFolder = { dialog = DialogState.NewFolder },
                    )
                }
            },
            bottomBar = {
                when {
                    vm.selectionMode -> SelectionActions(
                        vm,
                        onRename = { dialog = DialogState.Rename(it) },
                        onDelete = { dialog = DialogState.Delete },
                        onInfo = { dialog = DialogState.Properties(it) },
                        onShare = { shareFiles(ctx, vm.selection.map { File(it) }) },
                    )
                    vm.clipboard != null -> PasteBar(vm)
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Column(
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
            ) {
                if (vm.busyText != null || vm.searching || vm.loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Spacer(Modifier.height(4.dp))
                }
                vm.busyText?.let {
                    Text(
                        it,
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (!vm.searchActive) Breadcrumbs(vm)
                FileList(vm, onOpenFile = { openFile(ctx, it) })
            }
        }
    }

    when (val d = dialog) {
        null -> Unit
        DialogState.NewFolder -> NameDialog(
            title = "Новая папка",
            initial = "Новая папка",
            confirmText = "Создать",
            selectBaseName = false,
            onDismiss = { dialog = null },
            onConfirm = { vm.createFolder(it); dialog = null },
        )
        is DialogState.Rename -> NameDialog(
            title = "Переименовать",
            initial = d.file.name,
            confirmText = "Готово",
            selectBaseName = d.file.isFile,
            onDismiss = { dialog = null },
            onConfirm = { vm.rename(d.file, it); dialog = null },
        )
        DialogState.Delete -> {
            val sel = vm.selection
            DeleteDialog(
                count = sel.size,
                singleName = if (sel.size == 1) File(sel.first()).name else null,
                onDismiss = { dialog = null },
                onConfirm = { vm.deleteSelection(); dialog = null },
            )
        }
        is DialogState.Properties -> {
            var size by remember(d.item.path) { mutableStateOf<Pair<Long, Int>?>(null) }
            LaunchedEffect(d.item.path) {
                if (d.item.isDir) vm.requestFolderSize(d.item.file) { s, c -> size = s to c }
            }
            PropertiesDialog(d.item, size, onDismiss = { dialog = null })
        }
    }
}

// ---------------- Верхние панели ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainBar(vm: ExplorerViewModel, onMenu: () -> Unit, onNewFolder: () -> Unit) {
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    val isRoot = !vm.canGoUp()
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onMenu) { Icon(Icons.Filled.Menu, "Меню") }
        },
        title = {
            Text(
                if (isRoot) "Внутренняя память" else vm.currentDir.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = {
            IconButton(onClick = { vm.openSearch() }) { Icon(Icons.Filled.Search, "Поиск") }
            Box {
                IconButton(onClick = { sortMenu = true }) { Icon(Icons.Filled.SortByAlpha, "Сортировка") }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    listOf(
                        SortBy.NAME to "По имени",
                        SortBy.DATE to "По дате",
                        SortBy.SIZE to "По размеру",
                        SortBy.TYPE to "По типу",
                    ).forEach { (by, label) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = { vm.setSort(by); sortMenu = false },
                            trailingIcon = {
                                if (vm.sortBy == by) Icon(
                                    if (vm.descending) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
                                    null,
                                )
                            },
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { moreMenu = true }) { Icon(Icons.Filled.MoreVert, "Ещё") }
                DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Новая папка") },
                        leadingIcon = { Icon(Icons.Filled.CreateNewFolder, null) },
                        onClick = { moreMenu = false; onNewFolder() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (vm.showHidden) "Скрыть скрытые файлы" else "Показать скрытые файлы") },
                        leadingIcon = {
                            Icon(if (vm.showHidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, null)
                        },
                        onClick = { moreMenu = false; vm.toggleHidden() },
                    )
                    DropdownMenuItem(
                        text = { Text("Обновить") },
                        leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                        onClick = { moreMenu = false; vm.refresh() },
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(vm: ExplorerViewModel) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = { vm.clearSelection() }) { Icon(Icons.Filled.Close, "Снять выделение") }
        },
        title = { Text("Выбрано: ${vm.selection.size}") },
        actions = {
            IconButton(onClick = { vm.selectAll() }) { Icon(Icons.Filled.SelectAll, "Выбрать все") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(vm: ExplorerViewModel) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = { vm.closeSearch() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Закрыть поиск")
            }
        },
        title = {
            TextField(
                value = vm.searchQuery,
                onValueChange = { vm.updateQuery(it) },
                placeholder = { Text("Поиск в «${vm.currentDir.name}»", maxLines = 1) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus),
            )
        },
        actions = {
            if (vm.searchQuery.isNotEmpty()) {
                IconButton(onClick = { vm.updateQuery("") }) { Icon(Icons.Filled.Close, "Очистить") }
            }
        },
    )
}

// ---------------- Нижние панели ----------------

@Composable
private fun SelectionActions(
    vm: ExplorerViewModel,
    onRename: (File) -> Unit,
    onDelete: () -> Unit,
    onInfo: (FileItem) -> Unit,
    onShare: () -> Unit,
) {
    val single = vm.selection.singleOrNull()?.let { File(it) }
    val ctx = LocalContext.current
    var more by remember { mutableStateOf(false) }
    BottomAppBar {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            ActionButton(Icons.Filled.ContentCopy, "Копировать") { vm.copySelection(cut = false) }
            ActionButton(Icons.Filled.ContentCut, "Вырезать") { vm.copySelection(cut = true) }
            ActionButton(Icons.Filled.Delete, "Удалить", onDelete)
            ActionButton(Icons.Filled.Share, "Отправить", onShare)
            Box {
                ActionButton(Icons.Filled.MoreVert, "Ещё") { more = true }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(
                        enabled = single != null,
                        text = { Text("Переименовать") },
                        leadingIcon = { Icon(Icons.Filled.DriveFileRenameOutline, null) },
                        onClick = { more = false; single?.let(onRename) },
                    )
                    DropdownMenuItem(
                        enabled = single != null,
                        text = { Text("Свойства") },
                        leadingIcon = { Icon(Icons.Filled.Info, null) },
                        onClick = { more = false; single?.let { onInfo(FileOps.toItem(it)) } },
                    )
                    DropdownMenuItem(
                        enabled = single?.isFile == true,
                        text = { Text("Открыть с помощью…") },
                        leadingIcon = { Icon(Icons.Filled.OpenInNew, null) },
                        onClick = {
                            more = false
                            single?.let { openFile(ctx, it, forceChooser = true) }
                        },
                    )
                    if (vm.searchActive && single != null) {
                        DropdownMenuItem(
                            text = { Text("Показать в папке") },
                            leadingIcon = { Icon(Icons.Filled.Folder, null) },
                            onClick = { more = false; single.parentFile?.let { vm.open(it) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick) { Icon(icon, label) }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun PasteBar(vm: ExplorerViewModel) {
    val clip = vm.clipboard ?: return
    BottomAppBar {
        Icon(
            if (clip.cut) Icons.Filled.ContentCut else Icons.Filled.ContentCopy,
            null,
            Modifier.padding(start = 12.dp),
        )
        Text(
            (if (clip.cut) "Переместить: " else "Копировать: ") + clip.files.size,
            Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        )
        TextButton(onClick = { vm.cancelClipboard() }) { Text("Отмена") }
        TextButton(onClick = { vm.paste() }, enabled = vm.busyText == null && !vm.searchActive) {
            Icon(Icons.Filled.ContentPaste, null)
            Spacer(Modifier.width(6.dp))
            Text("Вставить сюда")
        }
    }
}

// ---------------- Путь и список ----------------

@Composable
private fun Breadcrumbs(vm: ExplorerViewModel) {
    val root = vm.storageRoots().firstOrNull { FileOps.isInside(vm.currentDir, it.dir) }?.dir
    val chain = ArrayList<File>()
    var f: File? = vm.currentDir
    while (f != null) {
        chain.add(0, f)
        if (root != null && f.absolutePath == root.absolutePath) break
        f = f.parentFile
    }
    val scroll = rememberScrollState()
    LaunchedEffect(vm.currentDir) { scroll.animateScrollTo(scroll.maxValue) }
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chain.forEachIndexed { i, dir ->
            val last = i == chain.lastIndex
            val label = if (i == 0 && root != null) "Память" else dir.name.ifEmpty { "/" }
            TextButton(onClick = { if (!last) vm.open(dir) }) {
                Text(
                    label,
                    fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (last) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!last) Icon(
                Icons.Filled.ChevronRight, null,
                Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    HorizontalDivider()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileList(vm: ExplorerViewModel, onOpenFile: (File) -> Unit) {
    val list = if (vm.searchActive) vm.searchResults else vm.items
    val key = vm.currentDir.absolutePath
    val state = rememberLazyListState()
    // Восстанавливаем прокрутку при возврате в папку.
    LaunchedEffect(key, vm.searchActive) {
        if (!vm.searchActive) state.scrollToItem(vm.scrollPositions[key] ?: 0)
    }
    LaunchedEffect(state.firstVisibleItemIndex) {
        if (!vm.searchActive) vm.scrollPositions[key] = state.firstVisibleItemIndex
    }

    if (list.isEmpty() && !vm.loading && !vm.searching) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                when {
                    vm.searchActive && vm.searchQuery.isBlank() -> "Введите часть имени файла"
                    vm.searchActive -> "Ничего не найдено"
                    else -> "Папка пуста"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    LazyColumn(state = state, contentPadding = PaddingValues(bottom = 16.dp)) {
        items(list, key = { it.path }) { item ->
            val selected = item.path in vm.selection
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(
                        if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        else Color.Transparent,
                    )
                    .combinedClickable(
                        onClick = {
                            when {
                                vm.selectionMode -> vm.toggleSelect(item)
                                item.isDir -> vm.open(item.file)
                                else -> onOpenFile(item.file)
                            }
                        },
                        onLongClick = { vm.toggleSelect(item) },
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    FileIcon(item)
                    if (selected) {
                        Surface(
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(18.dp)
                                .align(Alignment.BottomEnd),
                        ) {
                            Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.name,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (item.hidden) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.onSurface,
                    )
                    val details = buildString {
                        if (item.isDir) append("Объектов: ${item.childCount}")
                        else append(FileOps.formatSize(item.size))
                        append("  ·  ")
                        append(formatDate(item.modified))
                    }
                    Text(
                        details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (vm.searchActive) {
                        Text(
                            item.file.parent.orEmpty().removePrefix(vm.internalRoot.absolutePath).ifEmpty { "/" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

// ---------------- Боковое меню ----------------

@Composable
private fun Drawer(vm: ExplorerViewModel, onOpen: (File) -> Unit) {
    ModalDrawerSheet {
        Text(
            "Проводник",
            Modifier.padding(start = 28.dp, top = 24.dp, bottom = 12.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        val roots = vm.storageRoots()
        roots.forEachIndexed { i, r ->
            NavigationDrawerItem(
                label = { Text(r.title) },
                icon = { Icon(if (i == 0) Icons.Filled.PhoneAndroid else Icons.Filled.SdCard, null) },
                selected = vm.currentDir.absolutePath == r.dir.absolutePath,
                onClick = { onOpen(r.dir) },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp, horizontal = 28.dp))
        Text(
            "Быстрый доступ",
            Modifier.padding(start = 28.dp, bottom = 8.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val icons = mapOf(
            "Загрузки" to Icons.Filled.Download,
            "Камера (DCIM)" to Icons.Filled.CameraAlt,
            "Изображения" to Icons.Filled.Image,
            "Документы" to Icons.Filled.Description,
            "Музыка" to Icons.Filled.LibraryMusic,
            "Видео" to Icons.Filled.VideoLibrary,
        )
        vm.quickFolders().forEach { q ->
            NavigationDrawerItem(
                label = { Text(q.title) },
                icon = { Icon(icons[q.title] ?: Icons.Filled.Folder, null) },
                selected = vm.currentDir.absolutePath == q.dir.absolutePath,
                onClick = { onOpen(q.dir) },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}
