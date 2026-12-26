package org.windsandroidapp.project.ui.note

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import org.windsandroidapp.project.ShieldApp
import org.windsandroidapp.project.data.db.NoteEntity
import org.windsandroidapp.project.data.repository.FolderItem
import org.windsandroidapp.project.ui.common.DeleteFolderDialog
import org.windsandroidapp.project.ui.common.FolderBreadcrumbBar
import org.windsandroidapp.project.ui.common.FolderNameDialog
import org.windsandroidapp.project.ui.common.FolderRowCard
import org.windsandroidapp.project.ui.common.MoveToFolderDialog
import org.windsandroidapp.project.ui.navigation.Routes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteListScreen(
    navController: NavHostController,
    viewModel: NoteViewModel = viewModel()
) {
    val notes by viewModel.notes.collectAsState()
    val allFolders by viewModel.allFolders.collectAsState()
    val visibleFolders by viewModel.visibleFolders.collectAsState()
    val currentFolderId by viewModel.currentFolderId.collectAsState()
    val breadcrumbs by viewModel.breadcrumbs.collectAsState()
    val folderCounts by viewModel.folderCounts.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val isSearchActive by viewModel.isSearchActive.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    var deleteTarget by remember { mutableStateOf<NoteEntity?>(null) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var renameFolderTarget by remember { mutableStateOf<FolderItem?>(null) }
    var deleteFolderTarget by remember { mutableStateOf<FolderItem?>(null) }
    var moveNoteTarget by remember { mutableStateOf<NoteEntity?>(null) }

    BackHandler(enabled = currentFolderId != null && !isSearchActive) {
        viewModel.navigateUpFolder()
    }

    Scaffold(
        topBar = {
            if (isSearchActive) {
                TopAppBar(
                    title = {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { viewModel.setSearchQuery(it) },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("按标题或内容搜索笔记...") },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = { viewModel.setSearchActive(false) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "关闭搜索")
                                }
                            }
                        )
                    }
                )
            } else {
                TopAppBar(
                    title = { Text(breadcrumbs.lastOrNull()?.name ?: "加密笔记") },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (!viewModel.navigateUpFolder()) {
                                navController.popBackStack()
                            }
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        TextButton(onClick = { showCreateFolderDialog = true }) {
                            Text("+文件夹")
                        }
                        IconButton(onClick = { viewModel.setSearchActive(true) }) {
                            Icon(Icons.Filled.Search, contentDescription = "搜索笔记")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(onClick = { navController.navigate(Routes.noteEdit(folderId = currentFolderId)) }) {
                Icon(Icons.Filled.Add, contentDescription = "新增笔记")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            FolderBreadcrumbBar(
                breadcrumbs = breadcrumbs,
                rootLabel = "全部笔记",
                onNavigateTo = { viewModel.openFolder(it) },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
            if (visibleFolders.isEmpty() && notes.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("\uD83D\uDCDD", style = MaterialTheme.typography.displayLarge)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = when {
                            searchQuery.isNotBlank() -> "未找到匹配的笔记"
                            currentFolderId != null -> "当前文件夹暂无笔记"
                            else -> "还没有任何笔记"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(visibleFolders, key = { "folder_${it.id}" }) { folder ->
                        FolderRowCard(
                            folder = folder,
                            itemCount = folderCounts[folder.id] ?: 0,
                            onClick = { viewModel.openFolder(folder.id) },
                            onRename = { renameFolderTarget = folder },
                            onDelete = { deleteFolderTarget = folder },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                        )
                    }
                    items(notes, key = { "note_${it.id}" }) { note ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .clickable { navController.navigate(Routes.noteDetail(note.id)) },
                            elevation = CardDefaults.cardElevation(1.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = note.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = dateFormat.format(Date(note.updatedAt)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = { moveNoteTarget = note }) {
                                    Text("移动", style = MaterialTheme.typography.labelMedium)
                                }
                                IconButton(onClick = { deleteTarget = note }) {
                                    Icon(
                                        imageVector = Icons.Filled.Delete,
                                        contentDescription = "删除 ${note.title}",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateFolderDialog) {
        FolderNameDialog(
            title = "新建文件夹",
            confirmLabel = "创建",
            onConfirm = { name ->
                showCreateFolderDialog = false
                viewModel.createFolder(name) { res ->
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (res.isSuccess) "已创建文件夹「$name」" else "创建失败：${res.exceptionOrNull()?.message}"
                        )
                    }
                }
            },
            onDismiss = { showCreateFolderDialog = false }
        )
    }

    renameFolderTarget?.let { folder ->
        FolderNameDialog(
            title = "重命名文件夹",
            initialName = folder.name,
            confirmLabel = "保存",
            onConfirm = { newName ->
                renameFolderTarget = null
                viewModel.renameFolder(folder.id, newName) { res ->
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (res.isSuccess) "文件夹已重命名" else "重命名失败：${res.exceptionOrNull()?.message}"
                        )
                    }
                }
            },
            onDismiss = { renameFolderTarget = null }
        )
    }

    deleteFolderTarget?.let { folder ->
        DeleteFolderDialog(
            folderName = folder.name,
            onConfirm = {
                deleteFolderTarget = null
                viewModel.deleteFolder(folder.id) {
                    scope.launch { snackbarHostState.showSnackbar("已删除文件夹，内部笔记已移回上一级") }
                }
            },
            onDismiss = { deleteFolderTarget = null }
        )
    }

    moveNoteTarget?.let { target ->
        MoveToFolderDialog(
            itemTitle = target.title,
            currentFolderId = target.folderId,
            allFolders = allFolders,
            onSelect = { destFolderId ->
                moveNoteTarget = null
                viewModel.moveNoteToFolder(target.id, destFolderId) {
                    scope.launch { snackbarHostState.showSnackbar("已移动「${target.title}」") }
                }
            },
            onDismiss = { moveNoteTarget = null }
        )
    }

    deleteTarget?.let { note ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除笔记") },
            text = { Text("确定要删除「${note.title}」吗？此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    val deletedTitle = note.title
                    viewModel.deleteNote(note.id) {
                        scope.launch { snackbarHostState.showSnackbar("已删除「$deletedTitle」") }
                    }
                    deleteTarget = null
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteDetailScreen(
    navController: NavHostController,
    noteId: Long,
    viewModel: NoteViewModel = viewModel()
) {
    val context = LocalContext.current
    val detail by viewModel.selectedDetail.collectAsState()
    val repoVersion by ShieldApp.from(context).noteRepository.version.collectAsState()
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }

    LaunchedEffect(noteId, repoVersion) {
        if (noteId > 0L) viewModel.loadNoteDetail(noteId)
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.clearSelection() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(detail?.entity?.title ?: "笔记详情") },
                navigationIcon = {
                    IconButton(onClick = {
                        viewModel.clearSelection()
                        navController.popBackStack()
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                },
                actions = {
                    if (detail != null) {
                        IconButton(onClick = { navController.navigate(Routes.noteEdit(noteId)) }) {
                            Icon(Icons.Filled.Edit, contentDescription = "编辑笔记")
                        }
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "删除笔记",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        val item = detail
        if (item == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("正在加载...", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Text(
                    text = item.entity.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "最后修改：${dateFormat.format(Date(item.entity.updatedAt))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(
                    text = item.content.ifEmpty { "（无内容）" },
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
    }

    if (showDeleteConfirm && detail != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除笔记") },
            text = { Text("确定要删除「${detail!!.entity.title}」吗？此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    viewModel.deleteNote(noteId) {
                        navController.popBackStack()
                    }
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteEditScreen(
    navController: NavHostController,
    noteId: Long,
    initialFolderId: Long? = null,
    viewModel: NoteViewModel = viewModel()
) {
    val isEditMode = noteId > 0L
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var initialized by remember { mutableStateOf(false) }

    val loadedDetail by viewModel.selectedDetail.collectAsState()

    LaunchedEffect(noteId) {
        if (isEditMode) viewModel.loadNoteDetail(noteId)
    }

    LaunchedEffect(loadedDetail) {
        if (isEditMode && !initialized && loadedDetail != null && loadedDetail!!.entity.id == noteId) {
            title = loadedDetail!!.entity.title
            content = loadedDetail!!.content
            initialized = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isEditMode) "编辑笔记" else "新增笔记") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            if (isEditMode) {
                                viewModel.updateNote(noteId, title, content) {
                                    navController.popBackStack()
                                }
                            } else {
                                viewModel.createNote(title, content, folderId = initialFolderId) {
                                    navController.popBackStack()
                                }
                            }
                        },
                        enabled = title.isNotBlank()
                    ) { Text("保存") }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("标题 *") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                label = { Text("内容") },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }
    }
}
