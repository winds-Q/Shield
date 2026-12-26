package org.windsandroidapp.project.ui.convert

import android.content.Intent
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileConvertScreen(
    navController: NavHostController,
    viewModel: FileConvertViewModel = viewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) viewModel.onSourcePicked(uri)
    }
    val savePdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ConvertMode.WORD_TO_PDF.targetMime)
    ) { uri: Uri? -> if (uri != null) viewModel.saveResultTo(uri) }
    val saveDocxLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ConvertMode.PDF_TO_WORD.targetMime)
    ) { uri: Uri? -> if (uri != null) viewModel.saveResultTo(uri) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("文件格式转换") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = state.mode.ordinal) {
                ConvertMode.entries.forEach { mode ->
                    Tab(
                        selected = state.mode == mode,
                        onClick = { viewModel.setMode(mode) },
                        text = { Text(mode.label) }
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("1. 选择源文件", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = state.sourceName ?: "尚未选择文件",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            enabled = !state.isWorking,
                            onClick = {
                                val types = if (state.mode == ConvertMode.WORD_TO_PDF) {
                                    arrayOf(
                                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                        "application/octet-stream"
                                    )
                                } else {
                                    arrayOf("application/pdf")
                                }
                                pickLauncher.launch(types)
                            }
                        ) { Text(state.mode.sourceHint) }
                    }
                }

                Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("2. 开始转换", style = MaterialTheme.typography.titleSmall)
                        Button(
                            onClick = { viewModel.convert() },
                            enabled = state.sourceUri != null && !state.isWorking,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (state.isWorking) "转换中…" else "转换为 ${state.mode.targetExt.uppercase()}") }
                        if (state.isWorking) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            state.progressText?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                state.result?.let { result ->
                    Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("转换完成", style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary)
                            Text(result.displayName, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${result.pages} 页 · ${formatSize(result.sizeBytes)}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                result.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        if (state.mode == ConvertMode.WORD_TO_PDF) savePdfLauncher.launch(result.displayName)
                                        else saveDocxLauncher.launch(result.displayName)
                                    }
                                ) { Text("另存为…") }
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val uri = FileProvider.getUriForFile(
                                            context, "${context.packageName}.fileprovider", result.file
                                        )
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = state.mode.targetMime
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(send, "分享转换结果"))
                                    }
                                ) { Text("分享") }
                            }
                        }
                    }
                }

                Text(
                    text = if (state.mode == ConvertMode.WORD_TO_PDF) {
                        "说明：全程本机离线转换，仅支持 .docx。转换使用内置排版引擎，字体为系统字体，复杂版式（页眉页脚、文本框、艺术字）可能与 Word 原文不同。"
                    } else {
                        "说明：全程本机离线转换。文字型 PDF 会提取文字并重新分段（不保留原版式/表格/图片）；扫描件 PDF 会自动改为整页图片嵌入 Word。有密码的 PDF 暂不支持。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.getDefault(), "%.2f MB", bytes / (1024.0 * 1024.0))
}
