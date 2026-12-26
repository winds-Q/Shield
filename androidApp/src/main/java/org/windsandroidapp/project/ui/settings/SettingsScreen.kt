package org.windsandroidapp.project.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.windsandroidapp.project.ShieldApp
import org.windsandroidapp.project.auth.PinVerificationDialog
import org.windsandroidapp.project.auth.PinVerificationResult

private enum class PendingSensitiveAction {
    EXPORT_BACKUP,
    IMPORT_BACKUP
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    navController: NavHostController,
    viewModel: SettingsViewModel = viewModel()
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val authManager = ShieldApp.from(context).authManager

    val logRetentionDays by viewModel.logRetentionDays.collectAsState()
    val requireAuthForPasswordDetail by viewModel.requireAuthForPasswordDetail.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var pendingAction by remember { mutableStateOf<PendingSensitiveAction?>(null) }
    var showPinDialog by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var lockoutRemainingMs by remember { mutableLongStateOf(0L) }

    var showImportModeDialog by remember { mutableStateOf(false) }
    var pendingImportOverwrite by remember { mutableStateOf(false) }
    var showClearLogsDialog by remember { mutableStateOf(false) }
    var showChangePinDialog by remember { mutableStateOf(false) }

    LaunchedEffect(statusMessage) {
        statusMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeStatusMessage()
        }
    }

    LaunchedEffect(lockoutRemainingMs > 0L) {
        while (lockoutRemainingMs > 0L) {
            delay(500L)
            lockoutRemainingMs = authManager.getPinManager().getRemainingLockoutMs()
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportBackup(uri)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importBackup(uri, overwrite = pendingImportOverwrite)
        }
    }

    fun executeAuthorizedAction(action: PendingSensitiveAction) {
        when (action) {
            PendingSensitiveAction.EXPORT_BACKUP -> {
                exportLauncher.launch(viewModel.generateBackupFileName())
            }
            PendingSensitiveAction.IMPORT_BACKUP -> {
                showImportModeDialog = true
            }
        }
    }

    fun requestAuthAndRun(action: PendingSensitiveAction, title: String, subtitle: String) {
        pendingAction = action
        if (authManager.canUseBiometric() && activity != null) {
            authManager.reauthenticateBiometric(
                activity = activity,
                title = title,
                subtitle = subtitle,
                onSuccess = {
                    val act = pendingAction
                    pendingAction = null
                    if (act != null) executeAuthorizedAction(act)
                },
                onPinFallback = {
                    pinError = null
                    lockoutRemainingMs = authManager.getPinManager().getRemainingLockoutMs()
                    showPinDialog = true
                },
                onError = { msg ->
                    pendingAction = null
                    scope.launch { snackbarHostState.showSnackbar("身份验证失败：$msg") }
                }
            )
        } else {
            pinError = null
            lockoutRemainingMs = authManager.getPinManager().getRemainingLockoutMs()
            showPinDialog = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            if (isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
            }

            // Security settings
            Text(
                text = "安全设置",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                elevation = CardDefaults.cardElevation(1.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("查看密码详情二次验证", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "打开任意密码详情前再次要求生物识别或 PIN",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = requireAuthForPasswordDetail,
                            onCheckedChange = { viewModel.setRequireAuthForPasswordDetail(it) }
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    TextButton(
                        onClick = { showChangePinDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("修改 6 位 PIN 码", modifier = Modifier.weight(1f))
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    TextButton(
                        onClick = { viewModel.lockNow() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("立即锁定应用", modifier = Modifier.weight(1f))
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Encrypted backup & restore
            Text(
                text = "加密备份与恢复",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                elevation = CardDefaults.cardElevation(1.dp)
            ) {
                Column {
                    TextButton(
                        onClick = {
                            requestAuthAndRun(
                                action = PendingSensitiveAction.EXPORT_BACKUP,
                                title = "导出加密备份",
                                subtitle = "导出密码库、笔记库与配置前请验证身份"
                            )
                        },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("导出加密备份 (.shield)", modifier = Modifier.weight(1f))
                    }
                    HorizontalDivider()
                    TextButton(
                        onClick = {
                            requestAuthAndRun(
                                action = PendingSensitiveAction.IMPORT_BACKUP,
                                title = "导入恢复备份",
                                subtitle = "恢复 .shield 备份文件前请验证身份"
                            )
                        },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("导入恢复备份 (.shield)", modifier = Modifier.weight(1f))
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Network log retention & cleanup
            Text(
                text = "网络监控日志管理",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                elevation = CardDefaults.cardElevation(1.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("自动保留时长", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(7, 30, 90).forEach { days ->
                            FilterChip(
                                selected = logRetentionDays == days,
                                onClick = { viewModel.setLogRetentionDays(days) },
                                label = { Text("$days 天") }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider()
                    TextButton(
                        onClick = { viewModel.cleanupExpiredLogs() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("立即清理过期日志", modifier = Modifier.weight(1f))
                    }
                    TextButton(
                        onClick = { showClearLogsDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "清空全部网络日志",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // About
            Text(
                text = "关于",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                elevation = CardDefaults.cardElevation(1.dp)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Shield v1.0", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "业务数据完全离线的个人安全工具。网络监控采用纯本地 VPN 透明转发（路线 A），不经过任何第三方服务器。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    // PIN fallback verification dialog for backup/restore
    if (showPinDialog && pendingAction != null) {
        var isVerifyingPin by remember { mutableStateOf(false) }
        PinVerificationDialog(
            title = if (pendingAction == PendingSensitiveAction.EXPORT_BACKUP) "验证 PIN 以导出备份"
            else "验证 PIN 以导入备份",
            error = pinError,
            lockoutRemainingMs = lockoutRemainingMs,
            isVerifying = isVerifyingPin,
            canDismiss = true,
            onConfirm = { enteredPin ->
                if (isVerifyingPin || enteredPin.length != 6) return@PinVerificationDialog
                isVerifyingPin = true
                scope.launch {
                    val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        authManager.verifyPinOnly(enteredPin)
                    }
                    isVerifyingPin = false
                    when (result) {
                        is PinVerificationResult.Success -> {
                            pinError = null
                            showPinDialog = false
                            val act = pendingAction
                            pendingAction = null
                            if (act != null) executeAuthorizedAction(act)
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
                    showPinDialog = false
                    pendingAction = null
                }
            }
        )
    }

    // Merge vs Overwrite choice dialog (F-05 requirement)
    if (showImportModeDialog) {
        AlertDialog(
            onDismissRequest = { showImportModeDialog = false },
            title = { Text("选择导入方式") },
            text = {
                Text("合并导入将保留现有数据并自动去重；覆盖导入将清空现有密码、笔记与配置后再恢复。导入成功后应用将自动锁定。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showImportModeDialog = false
                    pendingImportOverwrite = false
                    importLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                }) { Text("合并导入") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showImportModeDialog = false
                        pendingImportOverwrite = true
                        importLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                    }) { Text("覆盖导入", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { showImportModeDialog = false }) { Text("取消") }
                }
            }
        )
    }

    if (showClearLogsDialog) {
        AlertDialog(
            onDismissRequest = { showClearLogsDialog = false },
            title = { Text("清空网络日志") },
            text = { Text("确定要删除全部网络监控日志吗？此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    showClearLogsDialog = false
                    viewModel.clearAllLogs()
                }) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearLogsDialog = false }) { Text("取消") }
            }
        )
    }

    if (showChangePinDialog) {
        ChangePinDialog(
            onConfirm = { currentPin, newPin ->
                viewModel.changePin(currentPin, newPin)
            },
            onDismiss = { showChangePinDialog = false }
        )
    }
}

@Composable
private fun ChangePinDialog(
    onConfirm: (currentPin: String, newPin: String) -> PinVerificationResult,
    onDismiss: () -> Unit
) {
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改 PIN 码") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = currentPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) currentPin = it },
                    label = { Text("当前 6 位 PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) newPin = it },
                    label = { Text("新 6 位 PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) confirmPin = it },
                    label = { Text("确认新 PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = currentPin.length == 6 && newPin.length == 6 && confirmPin.length == 6,
                onClick = {
                    if (newPin != confirmPin) {
                        error = "两次输入的新 PIN 不一致"
                        return@TextButton
                    }
                    when (val res = onConfirm(currentPin, newPin)) {
                        is PinVerificationResult.Success -> onDismiss()
                        is PinVerificationResult.WrongPin -> error = "当前 PIN 错误，还剩 ${res.attemptsRemaining} 次机会"
                        is PinVerificationResult.LockedOut -> error = "已锁定，请 ${(res.remainingMs + 999) / 1000} 秒后重试"
                        is PinVerificationResult.InvalidInput -> error = "请输入完整的 6 位数字 PIN"
                        is PinVerificationResult.NotSet -> error = "PIN 未设置"
                    }
                }
            ) { Text("确认修改") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
