package org.windsandroidapp.project.ui.photoclean

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import org.windsandroidapp.project.tools.photoclean.CleanQuality
import org.windsandroidapp.project.tools.photoclean.CleanSize

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoCleanScreen(
    navController: NavHostController,
    viewModel: PhotoCleanViewModel = viewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingStartAfterPermission by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris -> viewModel.addPhotos(uris) }

    val nativePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val clip = data?.clipData
            val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri }
            else listOfNotNull(data?.data)
            viewModel.addPhotos(uris)
        }
    }

    val storagePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && pendingStartAfterPermission) viewModel.cleanAll()
        pendingStartAfterPermission = false
    }

    fun pickPhotos() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } else {
            val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            if (intent.resolveActivity(context.packageManager) != null) nativePicker.launch(intent)
            else photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }

    fun startClean() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pendingStartAfterPermission = true
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            viewModel.cleanAll()
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("隐私照片清理") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (state.items.isNotEmpty()) {
                        TextButton(onClick = { viewModel.clearAll() }, enabled = !state.isCleaning) { Text("清空列表") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "照片里可能藏着拍摄的 GPS 位置、手机型号、拍摄时间。发给陌生人或发布到网上前，先在这里清理。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(
                        onClick = { pickPhotos() },
                        enabled = !state.isCleaning,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (state.items.isEmpty()) "选择照片（可多选）" else "继续添加照片") }
                    if (state.isInspecting) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }

            if (state.items.isNotEmpty()) {
                Text("输出尺寸", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CleanSize.entries.forEach { s ->
                        FilterChip(
                            selected = state.size == s,
                            onClick = { viewModel.setSize(s) },
                            label = { Text(s.label) },
                            enabled = !state.isCleaning
                        )
                    }
                }
                Text("画质（仅 JPEG）", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CleanQuality.entries.forEach { q ->
                        FilterChip(
                            selected = state.quality == q,
                            onClick = { viewModel.setQuality(q) },
                            label = { Text(q.label) },
                            enabled = !state.isCleaning
                        )
                    }
                }

                Text("待处理照片（${state.items.size}）", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary)

                state.items.forEach { item ->
                    PhotoCleanCard(item = item, enabled = !state.isCleaning, onRemove = { viewModel.removeItem(item.uri) })
                }

                if (state.isCleaning) LinearProgressIndicator(Modifier.fillMaxWidth())
                Button(
                    onClick = { startClean() },
                    enabled = !state.isCleaning && !state.isInspecting,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (state.isCleaning) "处理中…" else "清理并保存到相册") }
            }

            Text(
                "说明：清理通过重新编码像素生成全新文件，原图不会被修改或删除；结果保存在相册 Pictures/ShieldClean。全程本机离线处理。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PhotoCleanCard(item: CleanItem, enabled: Boolean, onRemove: () -> Unit) {
    val s = item.summary
    Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = s?.displayName ?: "图片",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (enabled && item.status != CleanStatus.DONE) {
                    IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, contentDescription = "移除") }
                }
            }
            if (s != null) {
                Text(
                    "${s.width}×${s.height} · ${formatBytes(s.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (s.hasAnyPrivacyData) {
                    s.gps?.let { Text("位置信息：$it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    s.deviceModel?.let { Text("设备：$it", style = MaterialTheme.typography.bodySmall) }
                    s.takenAt?.let { Text("拍摄时间：$it", style = MaterialTheme.typography.bodySmall) }
                    s.software?.let { Text("软件：$it", style = MaterialTheme.typography.bodySmall) }
                } else {
                    Text("未检测到位置/设备/时间信息", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val statusText = when (item.status) {
                CleanStatus.PENDING -> null
                CleanStatus.WORKING -> "处理中…"
                CleanStatus.DONE -> item.message
                CleanStatus.FAILED -> "失败：${item.message}"
            }
            statusText?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.status == CleanStatus.FAILED) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> "大小未知"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
}
