package org.windsandroidapp.project.ui.idphoto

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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdPhotoScreen(
    navController: NavHostController,
    viewModel: IdPhotoViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // Persist camera output URI in both rememberSaveable and ViewModel so it survives
    // Activity recreation caused by MIUI/OEM system camera orientation changes
    var pendingCameraUriStr by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSavePrintSheet by rememberSaveable { mutableStateOf<Boolean?>(null) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUriStr?.let { Uri.parse(it) } ?: viewModel.consumePendingCameraUri()
        pendingCameraUriStr = null
        viewModel.setPendingCameraUri(null)
        if (success && uri != null) {
            viewModel.loadFromUri(uri)
        } else if (success) {
            scope.launch { snackbarHostState.showSnackbar("未获取到拍照文件，请重试") }
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val uri = IdPhotoProcessor.createTempCameraUri(context)
            pendingCameraUriStr = uri.toString()
            viewModel.setPendingCameraUri(uri)
            cameraLauncher.launch(uri)
        } else {
            scope.launch { snackbarHostState.showSnackbar("未授予相机权限，可改用「从相册选图」") }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.loadFromUri(uri)
        }
    }

    val nativeGalleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data
            if (uri != null) {
                viewModel.loadFromUri(uri)
            }
        }
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val asSheet = pendingSavePrintSheet
        pendingSavePrintSheet = null
        if (granted && asSheet != null) {
            viewModel.saveToGallery(asPrintSheet = asSheet)
        } else if (!granted) {
            scope.launch { snackbarHostState.showSnackbar("需要存储权限才能保存到系统相册") }
        }
    }

    fun launchCamera() {
        val hasCameraPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCameraPerm) {
            val uri = IdPhotoProcessor.createTempCameraUri(context)
            pendingCameraUriStr = uri.toString()
            viewModel.setPendingCameraUri(uri)
            cameraLauncher.launch(uri)
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun launchGallery() {
        // On Android 13+ use the built-in system Photo Picker; on Android 7-12 (e.g., MIUI)
        // launch ACTION_PICK directly into the native Gallery app instead of DocumentsUI file browser.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } else {
            val pickIntent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply {
                type = "image/*"
            }
            if (pickIntent.resolveActivity(context.packageManager) != null) {
                nativeGalleryLauncher.launch(pickIntent)
            } else {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
        }
    }

    fun requestSave(asPrintSheet: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingSavePrintSheet = asPrintSheet
                legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return
            }
        }
        viewModel.saveToGallery(asPrintSheet = asPrintSheet)
    }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeStatusMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("离线证件照") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (state.hasPhoto) {
                        TextButton(onClick = { launchCamera() }) { Text("重拍") }
                        TextButton(onClick = { launchGallery() }) { Text("换图") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        if (!state.hasPhoto && !state.isAnalyzing) {
            IdPhotoEmptyState(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                onTakePhoto = { launchCamera() },
                onPickGallery = { launchGallery() }
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Live preview area
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    elevation = CardDefaults.cardElevation(2.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // Preview mode switcher: Single vs 6-inch print sheet
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = !state.previewPrintSheet,
                                onClick = { viewModel.setPreviewPrintSheet(false) },
                                label = { Text("单张电子照") }
                            )
                            val sheetLayout = IdPhotoCropMath.computeSixInchSheetLayout(state.selectedSpec)
                            FilterChip(
                                selected = state.previewPrintSheet,
                                onClick = { viewModel.setPreviewPrintSheet(true) },
                                label = { Text("6寸排版 (${sheetLayout.totalPhotos}张)") }
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        val previewModifier = if (state.previewPrintSheet) {
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1.5f)
                        } else {
                            Modifier
                                .height(280.dp)
                                .aspectRatio(state.selectedSpec.aspectRatio)
                        }

                        Box(
                            modifier = previewModifier
                                .clip(MaterialTheme.shapes.medium)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            val bmp = state.previewBitmap
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "证件照预览",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            if (state.isAnalyzing || state.isRendering) {
                                Surface(
                                    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.Center,
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        CircularProgressIndicator(color = Color.White)
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = if (state.isAnalyzing) "端侧 AI 离线抠图中..." else "生成中...",
                                            color = Color.White,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "${state.selectedSpec.displayName} · ${state.selectedSpec.sizeMmLabel} · " +
                                "${state.selectedSpec.widthPx}×${state.selectedSpec.heightPx} px (300 DPI)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "适用：${state.selectedSpec.usageHint}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Spec selector
                SectionHeader("选择尺寸规格")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IdPhotoSpec.entries.forEach { spec ->
                        FilterChip(
                            selected = state.selectedSpec == spec,
                            onClick = { viewModel.selectSpec(spec) },
                            label = { Text("${spec.displayName} (${spec.sizeMmLabel})") }
                        )
                    }
                }

                // Background color selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SectionHeader("背景颜色")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "AI 换底",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(6.dp))
                        Switch(
                            checked = state.replaceBackground,
                            onCheckedChange = { viewModel.setReplaceBackground(it) }
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    IdPhotoBackground.entries.forEach { bg ->
                        BackgroundColorSwatch(
                            background = bg,
                            selected = state.replaceBackground && state.selectedBackground == bg,
                            onClick = { viewModel.selectBackground(bg) }
                        )
                    }
                }

                HorizontalDivider()

                // Fine-tuning controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SectionHeader("构图与边缘微调")
                    TextButton(onClick = { viewModel.resetAdjustments() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重置构图")
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    elevation = CardDefaults.cardElevation(1.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "画面缩放：${String.format("%.0f%%", state.zoom * 100)}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Slider(
                            value = state.zoom,
                            onValueChange = { viewModel.setZoom(it) },
                            valueRange = 0.7f..1.8f
                        )

                        Text(
                            text = "上下位置微调",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Slider(
                            value = state.verticalOffset,
                            onValueChange = { viewModel.setVerticalOffset(it) },
                            valueRange = -0.30f..0.30f
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("发丝边缘柔和过渡", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "开启后对头发与肩膀边缘做平滑羽化，减少锯齿",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = state.softEdge,
                                onCheckedChange = { viewModel.setSoftEdge(it) }
                            )
                        }
                    }
                }

                // Export buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = { requestSave(asPrintSheet = false) },
                        enabled = !state.isAnalyzing && !state.isSaving && state.previewBitmap != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (state.isSaving) "保存中..." else "保存单张到相册")
                    }
                    OutlinedButton(
                        onClick = { requestSave(asPrintSheet = true) },
                        enabled = !state.isAnalyzing && !state.isSaving && state.previewBitmap != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("保存 6 寸排版照")
                    }
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun IdPhotoEmptyState(
    modifier: Modifier = Modifier,
    onTakePhoto: () -> Unit,
    onPickGallery: () -> Unit
) {
    Column(
        modifier = modifier.padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "\uD83D\uDCF8",
            style = MaterialTheme.typography.displayLarge
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "纯本地离线证件照制作",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "端侧 AI 自动抠图换底色，支持一寸、小一寸、大一寸、二寸、护照签证规格及 6 寸冲印排版。所有照片仅在本机处理，零上传。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onTakePhoto,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("系统相机拍照")
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = onPickGallery,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("从系统相册选图")
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun BackgroundColorSwatch(
    background: IdPhotoBackground,
    selected: Boolean,
    onClick: () -> Unit
) {
    val topColor = Color(background.topColorArgb)
    val bottomColor = Color(background.bottomColorArgb)
    val checkColor = if (background == IdPhotoBackground.WHITE || background == IdPhotoBackground.GRAY) {
        Color.Black
    } else {
        Color.White
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(
                    brush = Brush.verticalGradient(listOf(topColor, bottomColor))
                )
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "已选 ${background.displayName}",
                    tint = checkColor,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = background.displayName,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
