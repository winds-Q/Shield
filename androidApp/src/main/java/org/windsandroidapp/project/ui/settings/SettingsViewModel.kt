package org.windsandroidapp.project.ui.settings

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.windsandroidapp.project.ShieldApp
import org.windsandroidapp.project.auth.PinVerificationResult
import org.windsandroidapp.project.backup.BackupManager

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val container = ShieldApp.from(application)
    private val configRepository = container.configRepository
    private val logRepository = container.networkLogRepository
    private val backupManager = container.backupManager

    private val _logRetentionDays = MutableStateFlow(30)
    val logRetentionDays: StateFlow<Int> = _logRetentionDays.asStateFlow()

    private val _requireAuthForPasswordDetail = MutableStateFlow(false)
    val requireAuthForPasswordDetail: StateFlow<Boolean> = _requireAuthForPasswordDetail.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    init {
        loadSettings()
    }

    fun loadSettings() {
        viewModelScope.launch(Dispatchers.IO) {
            _logRetentionDays.value = configRepository.getLogRetentionDays()
            _requireAuthForPasswordDetail.value = configRepository.isRequireAuthForPasswordDetail()
        }
    }

    fun setLogRetentionDays(days: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            configRepository.setLogRetentionDays(days)
            _logRetentionDays.value = days
            _statusMessage.value = "网络日志保留时长已设为 $days 天"
        }
    }

    fun setRequireAuthForPasswordDetail(required: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            configRepository.setRequireAuthForPasswordDetail(required)
            _requireAuthForPasswordDetail.value = required
            _statusMessage.value = if (required) "已开启查看密码详情二次验证" else "已关闭查看密码详情二次验证"
        }
    }

    fun cleanupExpiredLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            val days = configRepository.getLogRetentionDays()
            val deleted = logRepository.deleteOldLogs(
                System.currentTimeMillis() - days.toLong() * 24L * 60L * 60L * 1000L
            )
            _statusMessage.value = "已清理 $deleted 条过期日志（超过 $days 天）"
        }
    }

    fun clearAllLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = logRepository.deleteAllLogs()
            _statusMessage.value = "已清空全部 $deleted 条网络日志"
        }
    }

    fun generateBackupFileName(): String = backupManager.generateFileName()

    fun exportBackup(uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = withContext(Dispatchers.IO) {
                try {
                    val outputStream = getApplication<Application>()
                        .contentResolver.openOutputStream(uri)
                        ?: return@withContext BackupManager.BackupResult(false, "无法创建备份文件")
                    outputStream.use { out ->
                        val snapshot = container.database.exportSnapshot()
                        backupManager.exportBackup(snapshot, out)
                    }
                } catch (e: Exception) {
                    BackupManager.BackupResult(false, "导出失败: ${e.message}")
                }
            }
            _isBusy.value = false
            _statusMessage.value = result.message
        }
    }

    fun importBackup(uri: Uri, overwrite: Boolean) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = withContext(Dispatchers.IO) {
                try {
                    val inputStream = getApplication<Application>()
                        .contentResolver.openInputStream(uri)
                        ?: return@withContext BackupManager.BackupResult(false, "无法读取备份文件")
                    val decoded = inputStream.use { backupManager.importBackup(it) }
                    if (!decoded.success) return@withContext decoded

                    val payload = decoded.data
                        ?: return@withContext BackupManager.BackupResult(false, "备份数据为空")
                    container.database.importSnapshot(payload, overwrite = overwrite)
                    container.notifyAllRepositoriesChanged()
                    BackupManager.BackupResult(
                        success = true,
                        message = if (overwrite) "覆盖导入成功，应用即将自动锁定" else "合并导入成功，应用即将自动锁定"
                    )
                } catch (e: Exception) {
                    BackupManager.BackupResult(false, "导入失败: ${e.message}")
                }
            }
            _isBusy.value = false
            _statusMessage.value = result.message
            if (result.success) {
                // F-05 requirement: auto-lock app after restore completes
                container.authManager.lock()
            }
        }
    }

    fun changePin(currentPin: String, newPin: String): PinVerificationResult {
        val result = container.authManager.changePin(currentPin, newPin)
        if (result is PinVerificationResult.Success) {
            _statusMessage.value = "PIN 码修改成功"
        }
        return result
    }

    fun lockNow() {
        container.authManager.lock()
    }

    fun consumeStatusMessage() {
        _statusMessage.value = null
    }
}
