package org.windsandroidapp.project.ui.password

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
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.windsandroidapp.project.ShieldApp
import org.windsandroidapp.project.auth.PinVerificationDialog
import org.windsandroidapp.project.auth.PinVerificationResult
import org.windsandroidapp.project.data.db.PasswordEntity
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
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordListScreen(
    navController: NavHostController,
    viewModel: PasswordViewModel = viewModel()
) {
    val passwords by viewModel.passwords.collectAsState()
    val allFolders by viewModel.allFolders.collectAsState()
    val visibleFolders by viewModel.visibleFolders.collectAsState()
    val currentFolderId by viewModel.currentFolderId.collectAsState()
    val breadcrumbs by viewModel.breadcrumbs.collectAsState()
    val folderCounts by viewModel.folderCounts.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val isSearchActive by viewModel.isSearchActive.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var showDeleteDialog by remember { mutableStateOf<PasswordEntity?>(null) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var renameFolderTarget by remember { mutableStateOf<FolderItem?>(null) }
    var deleteFolderTarget by remember { mutableStateOf<FolderItem?>(null) }
    var movePasswordTarget by remember { mutableStateOf<PasswordEntity?>(null) }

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
                            placeholder = { Text("按标题 / 用户名 / 网站搜索...") },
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
                    title = { Text(breadcrumbs.lastOrNull()?.name ?: "密码保险箱") },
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
                            Icon(Icons.Filled.Search, contentDescription = "搜索密码")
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
                onClick = { navController.navigate(Routes.passwordEdit(folderId = currentFolderId)) }
            ) {
                Icon(Icons.Filled.Add, contentDescription = "新增密码")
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
                rootLabel = "全部密码",
                onNavigateTo = { viewModel.openFolder(it) },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
            if (visibleFolders.isEmpty() && passwords.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "\uD83D\uDD12",
                        style = MaterialTheme.typography.displayLarge
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = when {
                            searchQuery.isNotBlank() -> "未找到匹配的密码"
                            currentFolderId != null -> "当前文件夹暂无密码"
                            else -> "还没有保存任何密码"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (searchQuery.isBlank()) {
                        Text(
                            text = "点击右下角 + 添加，或右上角新建文件夹",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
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
                    items(passwords, key = { "pw_${it.id}" }) { entity ->
                        PasswordCard(
                            entity = entity,
                            onClick = { navController.navigate(Routes.passwordDetail(entity.id)) },
                            onMove = { movePasswordTarget = it },
                            onDelete = { showDeleteDialog = it }
                        )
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
                    scope.launch { snackbarHostState.showSnackbar("已删除文件夹，内部密码已移回上一级") }
                }
            },
            onDismiss = { deleteFolderTarget = null }
        )
    }

    movePasswordTarget?.let { target ->
        MoveToFolderDialog(
            itemTitle = target.title,
            currentFolderId = target.folderId,
            allFolders = allFolders,
            onSelect = { destFolderId ->
                movePasswordTarget = null
                viewModel.movePasswordToFolder(target.id, destFolderId) {
                    scope.launch { snackbarHostState.showSnackbar("已移动「${target.title}」") }
                }
            },
            onDismiss = { movePasswordTarget = null }
        )
    }

    showDeleteDialog?.let { entity ->
        AlertDialog(
            onDismissRequest = { showDeleteDialog = null },
            title = { Text("删除密码") },
            text = { Text("确定要删除「${entity.title}」吗？此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    val deletedTitle = entity.title
                    viewModel.deletePassword(entity.id) {
                        scope.launch { snackbarHostState.showSnackbar("已删除「$deletedTitle」") }
                    }
                    showDeleteDialog = null
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun PasswordCard(
    entity: PasswordEntity,
    onClick: () -> Unit,
    onMove: (PasswordEntity) -> Unit,
    onDelete: (PasswordEntity) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entity.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (entity.username.isNotEmpty()) {
                    Text(
                        text = entity.username,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "••••••••",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = { onMove(entity) }) {
                Text("移动", style = MaterialTheme.typography.labelMedium)
            }
            IconButton(onClick = { onDelete(entity) }) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "删除 ${entity.title}",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordDetailScreen(
    navController: NavHostController,
    passwordId: Long,
    viewModel: PasswordViewModel = viewModel()
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val authManager = ShieldApp.from(context).authManager
    val detail by viewModel.selectedDetail.collectAsState()
    val requireAuth by viewModel.requireAuthForDetail.collectAsState()

    var showPassword by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var detailAuthorized by remember { mutableStateOf(false) }
    var showPinPrompt by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var lockoutRemainingMs by remember { mutableLongStateOf(0L) }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }

    LaunchedEffect(lockoutRemainingMs > 0L) {
        while (lockoutRemainingMs > 0L) {
            delay(500L)
            lockoutRemainingMs = authManager.getPinManager().getRemainingLockoutMs()
        }
    }

    LaunchedEffect(passwordId, requireAuth) {
        if (!requireAuth) {
            detailAuthorized = true
            viewModel.loadDetail(passwordId)
        } else if (!detailAuthorized) {
            if (authManager.canUseBiometric() && activity != null) {
                authManager.reauthenticateBiometric(
                    activity = activity,
                    title = "查看密码详情",
                    subtitle = "验证身份以查看敏感密码",
                    onSuccess = {
                        detailAuthorized = true
                        viewModel.loadDetail(passwordId)
                    },
                    onPinFallback = {
                        lockoutRemainingMs = authManager.getPinManager().getRemainingLockoutMs()
                        showPinPrompt = true
                    },
                    onError = {
                        scope.launch { snackbarHostState.showSnackbar(it) }
                    }
                )
            } else {
                lockoutRemainingMs = authManager.getPinManager().getRemainingLockoutMs()
                showPinPrompt = true
            }
        }
    }

    // Refresh detail whenever returning from edit screen
    val repoVersion by ShieldApp.from(context).passwordRepository.version.collectAsState()
    LaunchedEffect(repoVersion, detailAuthorized) {
        if (detailAuthorized && passwordId > 0L) {
            viewModel.loadDetail(passwordId)
        }
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.clearSelection() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(detail?.entity?.title ?: "密码详情") },
                navigationIcon = {
                    IconButton(onClick = {
                        viewModel.clearSelection()
                        navController.popBackStack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (detail != null && detailAuthorized) {
                        IconButton(onClick = { navController.navigate(Routes.passwordEdit(passwordId)) }) {
                            Icon(Icons.Filled.Edit, contentDescription = "编辑密码")
                        }
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "删除密码",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        if (!detailAuthorized) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("需要验证身份才能查看密码详情", style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = {
                    lockoutRemainingMs = authManager.getPinManager().getRemainingLockoutMs()
                    showPinPrompt = true
                }) {
                    Text("立即验证")
                }
            }
        } else if (detail == null) {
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
            val item = detail!!
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DetailFieldCard(label = "标题", value = item.entity.title)

                if (item.entity.username.isNotBlank()) {
                    DetailFieldCard(
                        label = "用户名 / 邮箱",
                        value = item.entity.username,
                        trailingContent = {
                            TextButton(onClick = {
                                viewModel.copySecretToClipboard("username", item.entity.username)
                                scope.launch { snackbarHostState.showSnackbar("用户名已复制（15 秒后自动清除）") }
                            }) { Text("复制") }
                        }
                    )
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    elevation = CardDefaults.cardElevation(1.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "密码",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (showPassword) item.password else "••••••••••••",
                                style = MaterialTheme.typography.bodyLarge,
                                fontFamily = if (showPassword) FontFamily.Monospace else FontFamily.Default,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { showPassword = !showPassword },
                                modifier = Modifier.semantics {
                                    contentDescription = if (showPassword) "隐藏密码" else "显示密码"
                                }
                            ) {
                                Text(if (showPassword) "隐藏" else "显示")
                            }
                            TextButton(
                                onClick = {
                                    viewModel.copySecretToClipboard("password", item.password)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("密码已复制，15 秒后自动清除剪贴板")
                                    }
                                },
                                modifier = Modifier.semantics { contentDescription = "复制密码" }
                            ) {
                                Text("复制")
                            }
                        }
                    }
                }

                if (item.entity.website.isNotBlank()) {
                    DetailFieldCard(label = "网站 / 应用", value = item.entity.website)
                }

                if (!item.notes.isNullOrBlank()) {
                    DetailFieldCard(label = "备注", value = item.notes)
                }

                HorizontalDivider()
                Text(
                    text = "创建时间：${dateFormat.format(Date(item.entity.createdAt))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "最后修改：${dateFormat.format(Date(item.entity.updatedAt))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showDeleteConfirm && detail != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除密码") },
            text = { Text("确定要删除「${detail!!.entity.title}」吗？此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    viewModel.deletePassword(passwordId) {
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

    if (showPinPrompt) {
        var isVerifyingPin by remember { mutableStateOf(false) }
        PinVerificationDialog(
            title = "验证身份查看密码",
            error = pinError,
            lockoutRemainingMs = lockoutRemainingMs,
            isVerifying = isVerifyingPin,
            canDismiss = true,
            onConfirm = { pin ->
                if (isVerifyingPin || pin.length != 6) return@PinVerificationDialog
                isVerifyingPin = true
                scope.launch {
                    val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        authManager.verifyPinOnly(pin)
                    }
                    isVerifyingPin = false
                    when (result) {
                        is PinVerificationResult.Success -> {
                            pinError = null
                            showPinPrompt = false
                            detailAuthorized = true
                            viewModel.loadDetail(passwordId)
                        }
                        is PinVerificationResult.WrongPin -> {
                            pinError = "PIN 错误，还剩 ${result.attemptsRemaining} 次机会"
                        }
                        is PinVerificationResult.LockedOut -> {
                            lockoutRemainingMs = result.remainingMs
                            pinError = null
                        }
                        is PinVerificationResult.InvalidInput -> {
                            pinError = "请输入完整的 6 位数字 PIN"
                        }
                        is PinVerificationResult.NotSet -> {
                            pinError = "PIN 未设置"
                        }
                    }
                }
            },
            onDismiss = {
                if (!isVerifyingPin) {
                    showPinPrompt = false
                    if (!detailAuthorized) navController.popBackStack()
                }
            }
        )
    }
}

@Composable
private fun DetailFieldCard(
    label: String,
    value: String,
    trailingContent: (@Composable () -> Unit)? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = value, style = MaterialTheme.typography.bodyLarge)
            }
            trailingContent?.invoke()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordEditScreen(
    navController: NavHostController,
    passwordId: Long,
    initialFolderId: Long? = null,
    viewModel: PasswordViewModel = viewModel()
) {
    val isEditMode = passwordId > 0L
    var title by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var website by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var showPasswordPlain by remember { mutableStateOf(false) }
    var initialized by remember { mutableStateOf(false) }
    var showGeneratorDialog by remember { mutableStateOf(false) }

    val loadedDetail by viewModel.selectedDetail.collectAsState()

    LaunchedEffect(passwordId) {
        if (isEditMode) {
            viewModel.loadDetail(passwordId)
        }
    }

    LaunchedEffect(loadedDetail) {
        if (isEditMode && !initialized && loadedDetail != null && loadedDetail!!.entity.id == passwordId) {
            val detail = loadedDetail!!
            title = detail.entity.title
            username = detail.entity.username
            password = detail.password
            website = detail.entity.website
            notes = detail.notes.orEmpty()
            initialized = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isEditMode) "编辑密码" else "新增密码") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            if (isEditMode) {
                                viewModel.updatePassword(passwordId, title, username, password, website, notes) {
                                    navController.popBackStack()
                                }
                            } else {
                                viewModel.createPassword(
                                    title, username, password, website, notes,
                                    folderId = initialFolderId
                                ) {
                                    navController.popBackStack()
                                }
                            }
                        },
                        enabled = title.isNotBlank() && password.isNotBlank()
                    ) { Text("保存") }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("标题 *") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("用户名/邮箱") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("密码 *") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = if (showPasswordPlain) VisualTransformation.None
                else PasswordVisualTransformation(),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { showPasswordPlain = !showPasswordPlain }) {
                            Text(if (showPasswordPlain) "隐藏" else "显示")
                        }
                        IconButton(onClick = { showGeneratorDialog = true }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "打开密码生成器")
                        }
                    }
                }
            )

            val strength = PasswordGenerator.estimateStrength(password)
            Row(
                modifier = Modifier.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "强度: ${PasswordGenerator.strengthLabel(strength)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(PasswordGenerator.strengthColor(strength))
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = website,
                onValueChange = { website = it },
                label = { Text("网站/应用") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("备注") },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
            )
        }
    }

    if (showGeneratorDialog) {
        PasswordGeneratorDialog(
            onUsePassword = { generated ->
                password = generated
                showGeneratorDialog = false
            },
            onDismiss = { showGeneratorDialog = false }
        )
    }
}

@Composable
private fun PasswordGeneratorDialog(
    onUsePassword: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var length by remember { mutableFloatStateOf(16f) }
    var includeLower by remember { mutableStateOf(true) }
    var includeUpper by remember { mutableStateOf(true) }
    var includeDigits by remember { mutableStateOf(true) }
    var includeSpecial by remember { mutableStateOf(true) }

    fun currentConfig() = PasswordGenerator.Config(
        length = length.roundToInt(),
        includeLowercase = includeLower,
        includeUppercase = includeUpper,
        includeDigits = includeDigits,
        includeSpecial = includeSpecial
    )

    var preview by remember { mutableStateOf(PasswordGenerator.generate(currentConfig())) }

    fun regenerate() {
        preview = PasswordGenerator.generate(currentConfig())
    }

    val enabledCount = listOf(includeLower, includeUpper, includeDigits, includeSpecial).count { it }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("强密码生成器") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(12.dp)
                    )
                }

                val strength = PasswordGenerator.estimateStrength(preview)
                Text(
                    text = "长度：${length.roundToInt()} 位  •  强度：${PasswordGenerator.strengthLabel(strength)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(PasswordGenerator.strengthColor(strength))
                )

                Slider(
                    value = length,
                    onValueChange = {
                        length = it
                        regenerate()
                    },
                    valueRange = 8f..32f,
                    steps = 23
                )

                GeneratorOptionRow("包含小写字母 (a-z)", includeLower, enabled = !includeLower || enabledCount > 1) {
                    includeLower = it; regenerate()
                }
                GeneratorOptionRow("包含大写字母 (A-Z)", includeUpper, enabled = !includeUpper || enabledCount > 1) {
                    includeUpper = it; regenerate()
                }
                GeneratorOptionRow("包含数字 (0-9)", includeDigits, enabled = !includeDigits || enabledCount > 1) {
                    includeDigits = it; regenerate()
                }
                GeneratorOptionRow("包含特殊字符 (!@#$...)", includeSpecial, enabled = !includeSpecial || enabledCount > 1) {
                    includeSpecial = it; regenerate()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onUsePassword(preview) }) {
                Text("生成并填入")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { regenerate() }) { Text("重新生成") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}

@Composable
private fun GeneratorOptionRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
    }
}
