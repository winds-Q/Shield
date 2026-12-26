package org.windsandroidapp.project.ui.vault

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import org.windsandroidapp.project.data.repository.FolderItem
import org.windsandroidapp.project.data.repository.VaultCategory
import org.windsandroidapp.project.data.repository.VaultFileItem
import org.windsandroidapp.project.ui.common.DeleteFolderDialog
import org.windsandroidapp.project.ui.common.FolderBreadcrumbBar
import org.windsandroidapp.project.ui.common.FolderNameDialog
import org.windsandroidapp.project.ui.common.FolderRowCard
import org.windsandroidapp.project.ui.common.MoveToFolderDialog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultScreen(
    navController: NavHostController,
    viewModel: VaultViewModel = viewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var deleteTarget by remember { mutableStateOf<VaultFileItem?>(null) }
    var editTarget by remember { mutableStateOf<VaultFileItem?>(null) }
    var pendingExportItem by remember { mutableStateOf<VaultFileItem?>(null) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var renameFolderTarget by remember { mutableStateOf<FolderItem?>(null) }
    var deleteFolderTarget by remember { mutableStateOf<FolderItem?>(null) }
    var moveItemTarget by remember { mutableStateOf<VaultFileItem?>(null) }

    BackHandler(enabled = state.currentFolderId != null && !state.isSearchActive && state.activeItem == null) {
        viewModel.navigateUpFolder()
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.importFiles(uris)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val item = pendingExportItem
        pendingExportItem = null
        if (uri != null && item != null) {
            viewModel.exportItem(item, uri)
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        topBar = {
            if (state.isSearchActive) {
                TopAppBar(
                    title = {
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = { viewModel.setSearchQuery(it) },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("按文件名或备注搜索...") },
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
                    title = { Text(state.breadcrumbs.lastOrNull()?.name ?: "加密文件保险箱") },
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
                            Icon(Icons.Filled.Search, contentDescription = "搜索加密文件")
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
            FloatingActionButton(
                onClick = { importLauncher.launch(arrayOf("*/*")) }
            ) {
                Icon(Icons.Filled.Add, contentDescription = "导入文件到保险箱")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            // Privacy & storage summary card
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "已安全加密 ${state.totalCount} 个文件 · 共 ${formatVaultSize(state.totalSizeBytes)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "文件经分块 AES-256-GCM 加密并以随机名存于应用私有沙盒，系统文件管理与相册不可见。导入后请手动删除原文件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (state.isBusy) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                state.busyText?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }

            Spacer(Modifier.height(8.dp))

            // Category filter chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VaultCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = state.selectedCategory == cat,
                        onClick = { viewModel.selectCategory(cat) },
                        label = { Text(cat.label) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            FolderBreadcrumbBar(
                breadcrumbs = state.breadcrumbs,
                rootLabel = "全部文件",
                onNavigateTo = { viewModel.openFolder(it) },
                modifier = Modifier.padding(bottom = 8.dp)
            )

            if (state.visibleFolders.isEmpty() && state.items.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("\uD83D\uDDC4\uFE0F", style = MaterialTheme.typography.displayLarge)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = when {
                            state.totalCount == 0 && state.allFolders.isEmpty() -> "还没有存入任何私密文件"
                            state.currentFolderId != null -> "当前文件夹暂无匹配文件"
                            else -> "当前筛选下没有匹配文件"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.totalCount == 0 && state.currentFolderId == null) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "点击右下角 + 导入文件，或右上角新建文件夹分类管理",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(state.visibleFolders, key = { "folder_${it.id}" }) { folder ->
                        FolderRowCard(
                            folder = folder,
                            itemCount = state.folderCounts[folder.id] ?: 0,
                            onClick = { viewModel.openFolder(folder.id) },
                            onRename = { renameFolderTarget = folder },
                            onDelete = { deleteFolderTarget = folder }
                        )
                    }
                    val showFolderTag = state.selectedCategory != VaultCategory.ALL || state.searchQuery.isNotBlank()
                    items(state.items, key = { "file_${it.entity.id}" }) { item ->
                        val folderPath = if (showFolderTag) {
                            item.entity.folderId?.let { state.folderPaths[it] }
                        } else null
                        VaultFileCard(
                            item = item,
                            thumbnail = state.videoThumbnails[item.entity.id],
                            folderPath = folderPath,
                            onClick = { viewModel.openItem(item) },
                            onMove = { moveItemTarget = item },
                            onDelete = { deleteTarget = item }
                        )
                    }
                }
            }
        }
    }

    // In-app secure preview & action bottom sheet
    val activeItem = state.activeItem
    if (activeItem != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { viewModel.closePreview() },
            sheetState = sheetState
        ) {
            VaultPreviewSheetContent(
                item = activeItem,
                previewContent = state.previewContent,
                onPrevPdfPage = { idx -> viewModel.goToPdfPage(idx - 1) },
                onNextPdfPage = { idx -> viewModel.goToPdfPage(idx + 1) },
                onEditMeta = { editTarget = activeItem },
                onExport = {
                    pendingExportItem = activeItem
                    exportLauncher.launch(activeItem.displayName)
                },
                onOpenExternal = {
                    viewModel.prepareExternalUri(activeItem) { uri, mime ->
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mime)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        val chooser = Intent.createChooser(intent, "选择应用打开（锁屏后自动清理临时文件）")
                        runCatching { context.startActivity(chooser) }
                    }
                },
                onDelete = { deleteTarget = activeItem }
            )
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("彻底删除加密文件") },
            text = { Text("确定要从保险箱永久删除「${target.displayName}」吗？密文将被抹除且无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    viewModel.deleteItem(target)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }

    editTarget?.let { target ->
        EditVaultMetaDialog(
            item = target,
            onSave = { name, notes ->
                viewModel.updateItemMetadata(target.entity.id, name, notes)
                editTarget = null
            },
            onDismiss = { editTarget = null }
        )
    }

    if (showCreateFolderDialog) {
        FolderNameDialog(
            title = "新建文件夹",
            confirmLabel = "创建",
            onConfirm = { name ->
                showCreateFolderDialog = false
                viewModel.createFolder(name)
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
                viewModel.renameFolder(folder.id, newName)
            },
            onDismiss = { renameFolderTarget = null }
        )
    }

    deleteFolderTarget?.let { folder ->
        DeleteFolderDialog(
            folderName = folder.name,
            onConfirm = {
                deleteFolderTarget = null
                viewModel.deleteFolder(folder.id)
            },
            onDismiss = { deleteFolderTarget = null }
        )
    }

    moveItemTarget?.let { target ->
        MoveToFolderDialog(
            itemTitle = target.displayName,
            currentFolderId = target.entity.folderId,
            allFolders = state.allFolders,
            onSelect = { destFolderId ->
                moveItemTarget = null
                viewModel.moveItemToFolder(target.entity.id, destFolderId)
            },
            onDismiss = { moveItemTarget = null }
        )
    }
}

@Composable
private fun VaultFileCard(
    item: VaultFileItem,
    thumbnail: Bitmap?,
    folderPath: String? = null,
    onClick: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (item.category == VaultCategory.VIDEO && thumbnail != null) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription = "视频缩略图",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.28f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            } else {
                Text(
                    text = categoryEmoji(item.category),
                    style = MaterialTheme.typography.headlineSmall
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.category.label} · ${formatVaultSize(item.entity.sizeBytes)} · ${dateFormat.format(Date(item.entity.updatedAt))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!folderPath.isNullOrBlank()) {
                    Text(
                        text = "\uD83D\uDCC1 $folderPath",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!item.notes.isNullOrBlank()) {
                    Text(
                        text = item.notes,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            TextButton(onClick = onMove) {
                Text("移动", style = MaterialTheme.typography.labelMedium)
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "删除 ${item.displayName}",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun VaultPreviewSheetContent(
    item: VaultFileItem,
    previewContent: VaultPreviewContent?,
    onPrevPdfPage: (Int) -> Unit,
    onNextPdfPage: (Int) -> Unit,
    onEditMeta: () -> Unit,
    onExport: () -> Unit,
    onOpenExternal: () -> Unit,
    onDelete: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${item.category.label} · ${formatVaultSize(item.entity.sizeBytes)} · ${dateFormat.format(Date(item.entity.createdAt))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onEditMeta) {
                Icon(Icons.Filled.Edit, contentDescription = "编辑名称或备注")
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "删除文件", tint = MaterialTheme.colorScheme.error)
            }
        }

        if (!item.notes.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "备注：${item.notes}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        HorizontalDivider()

        // Secure in-app preview area
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp, max = 380.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center
        ) {
            when (previewContent) {
                null, is VaultPreviewContent.Loading -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(8.dp))
                        Text("正在内存中安全解密…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                is VaultPreviewContent.ImagePreview -> {
                    Image(
                        bitmap = previewContent.bitmap.asImageBitmap(),
                        contentDescription = item.displayName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .padding(8.dp)
                    )
                }
                is VaultPreviewContent.VideoPreview -> {
                    InAppVideoPlayer(
                        videoFile = previewContent.tempFile,
                        title = item.displayName
                    )
                }
                is VaultPreviewContent.TextPreview -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        Text(
                            text = previewContent.text,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        if (previewContent.truncated) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "（内容较长，仅预览前 512KB；完整内容请点击下方导出）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                is VaultPreviewContent.PdfPreview -> {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Image(
                            bitmap = previewContent.pageBitmap.asImageBitmap(),
                            contentDescription = "PDF 第 ${previewContent.pageIndex + 1} 页",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 310.dp)
                        )
                        if (previewContent.pageCount > 1) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                TextButton(
                                    enabled = previewContent.pageIndex > 0,
                                    onClick = { onPrevPdfPage(previewContent.pageIndex) }
                                ) { Text("上一页") }
                                Text(
                                    text = "${previewContent.pageIndex + 1} / ${previewContent.pageCount}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                TextButton(
                                    enabled = previewContent.pageIndex < previewContent.pageCount - 1,
                                    onClick = { onNextPdfPage(previewContent.pageIndex) }
                                ) { Text("下一页") }
                            }
                        }
                    }
                }
                is VaultPreviewContent.Unsupported -> {
                    Text(
                        text = previewContent.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onExport,
                modifier = Modifier.weight(1f)
            ) {
                Text("另存为导出")
            }
            OutlinedButton(
                onClick = onOpenExternal,
                modifier = Modifier.weight(1f)
            ) {
                Text("其他应用打开")
            }
        }
    }
}

@Composable
private fun EditVaultMetaDialog(
    item: VaultFileItem,
    onSave: (String, String?) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(item.displayName) }
    var notes by remember { mutableStateOf(item.notes.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑文件信息") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("文件名 *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("备注（可选，加密存储）") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onSave(name, notes) }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun InAppVideoPlayer(
    videoFile: File,
    title: String
) {
    var isFullscreen by remember { mutableStateOf(false) }
    var resumePositionMs by remember { mutableIntStateOf(0) }

    if (!isFullscreen) {
        VideoPlayerSurface(
            videoFile = videoFile,
            initialPositionMs = resumePositionMs,
            isFullscreen = false,
            title = title,
            onToggleFullscreen = { posMs ->
                resumePositionMs = posMs
                isFullscreen = true
            }
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("正在全屏播放…", style = MaterialTheme.typography.bodySmall)
        }
        Dialog(
            onDismissRequest = { isFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color.Black
            ) {
                VideoPlayerSurface(
                    videoFile = videoFile,
                    initialPositionMs = resumePositionMs,
                    isFullscreen = true,
                    title = title,
                    onToggleFullscreen = { posMs ->
                        resumePositionMs = posMs
                        isFullscreen = false
                    }
                )
            }
        }
    }
}

@Composable
private fun VideoPlayerSurface(
    videoFile: File,
    initialPositionMs: Int,
    isFullscreen: Boolean,
    title: String,
    onToggleFullscreen: (Int) -> Unit
) {
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var durationMs by remember { mutableIntStateOf(0) }
    var positionMs by remember { mutableIntStateOf(initialPositionMs) }
    var isUserSeeking by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(videoViewRef, isPlaying, isUserSeeking) {
        while (true) {
            val vv = videoViewRef
            if (vv != null && !isUserSeeking) {
                runCatching {
                    val dur = vv.duration
                    if (dur > 0) durationMs = dur
                    positionMs = vv.currentPosition.coerceAtLeast(0)
                    isPlaying = vv.isPlaying
                }
            }
            delay(300)
        }
    }

    DisposableEffect(videoFile, isFullscreen) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
            videoViewRef = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isFullscreen) Modifier.fillMaxSize() else Modifier)
            .background(if (isFullscreen) Color.Black else MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (isFullscreen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { onToggleFullscreen(positionMs) }) {
                    Text("退出全屏", color = Color.White)
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (isFullscreen) Modifier.weight(1f) else Modifier.height(240.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            if (errorText != null) {
                Text(
                    text = errorText!!,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoPath(videoFile.absolutePath)
                            setOnPreparedListener { mp ->
                                durationMs = mp.duration.coerceAtLeast(0)
                                if (initialPositionMs > 0) {
                                    seekTo(initialPositionMs)
                                }
                                start()
                                isPlaying = true
                            }
                            setOnCompletionListener {
                                isPlaying = false
                                positionMs = durationMs
                            }
                            setOnErrorListener { _, _, _ ->
                                errorText = "内置播放器暂不支持此视频编码，请点击下方「其他应用打开」"
                                true
                            }
                            videoViewRef = this
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Playback controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Slider(
                value = if (durationMs > 0) positionMs.coerceIn(0, durationMs).toFloat() else 0f,
                onValueChange = { value ->
                    isUserSeeking = true
                    positionMs = value.toInt()
                },
                onValueChangeFinished = {
                    videoViewRef?.seekTo(positionMs)
                    isUserSeeking = false
                },
                valueRange = 0f..(durationMs.coerceAtLeast(1).toFloat()),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = {
                            val vv = videoViewRef ?: return@TextButton
                            if (vv.isPlaying) {
                                vv.pause()
                                isPlaying = false
                            } else {
                                if (durationMs > 0 && positionMs >= durationMs - 200) {
                                    vv.seekTo(0)
                                }
                                vv.start()
                                isPlaying = true
                            }
                        }
                    ) {
                        Text(
                            text = if (isPlaying) "⏸ 暂停" else "▶ 播放",
                            color = if (isFullscreen) Color.White else MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = "${formatVideoTime(positionMs)} / ${formatVideoTime(durationMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isFullscreen) Color.LightGray else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { onToggleFullscreen(positionMs) }) {
                    Text(
                        text = if (isFullscreen) "缩小" else "全屏",
                        color = if (isFullscreen) Color.White else MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

private fun formatVideoTime(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
}

private fun categoryEmoji(category: VaultCategory): String = when (category) {
    VaultCategory.IMAGE -> "\uD83D\uDDBC\uFE0F"
    VaultCategory.VIDEO -> "\uD83C\uDFAC"
    VaultCategory.PDF -> "\uD83D\uDCC5"
    VaultCategory.DOCUMENT -> "\uD83D\uDCC4"
    VaultCategory.TEXT -> "\uD83D\uDCDD"
    else -> "\uD83D\uDCE6"
}

private fun formatVaultSize(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.getDefault(), "%.2f MB", bytes / (1024.0 * 1024.0))
}
