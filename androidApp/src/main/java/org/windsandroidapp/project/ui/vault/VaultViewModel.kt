package org.windsandroidapp.project.ui.vault

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.windsandroidapp.project.ShieldApp
import org.windsandroidapp.project.data.repository.FolderItem
import org.windsandroidapp.project.data.repository.FolderScope
import org.windsandroidapp.project.data.repository.FolderTreeHelper
import org.windsandroidapp.project.data.repository.VaultCategory
import org.windsandroidapp.project.data.repository.VaultFileItem
import org.windsandroidapp.project.data.repository.VaultFileRepository
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.roundToInt

sealed class VaultPreviewContent {
    data object Loading : VaultPreviewContent()
    data class ImagePreview(val bitmap: Bitmap) : VaultPreviewContent()
    data class VideoPreview(val tempFile: File) : VaultPreviewContent()
    data class TextPreview(val text: String, val truncated: Boolean) : VaultPreviewContent()
    data class PdfPreview(val pageBitmap: Bitmap, val pageIndex: Int, val pageCount: Int) : VaultPreviewContent()
    data class Unsupported(val reason: String) : VaultPreviewContent()
}

data class VaultUiState(
    val items: List<VaultFileItem> = emptyList(),
    val allFolders: List<FolderItem> = emptyList(),
    val visibleFolders: List<FolderItem> = emptyList(),
    val currentFolderId: Long? = null,
    val breadcrumbs: List<FolderItem> = emptyList(),
    val folderCounts: Map<Long, Int> = emptyMap(),
    val folderPaths: Map<Long, String> = emptyMap(),
    val selectedCategory: VaultCategory = VaultCategory.ALL,
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val isBusy: Boolean = false,
    val busyText: String? = null,
    val totalCount: Int = 0,
    val totalSizeBytes: Long = 0L,
    val videoThumbnails: Map<Long, Bitmap> = emptyMap(),
    val activeItem: VaultFileItem? = null,
    val previewContent: VaultPreviewContent? = null,
    val message: String? = null
)

class VaultViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val container = ShieldApp.from(application)
    private val repository = container.vaultFileRepository
    private val folderRepository = container.folderRepository

    private val _state = MutableStateFlow(VaultUiState())
    val state: StateFlow<VaultUiState> = _state.asStateFlow()

    private var allItems: List<VaultFileItem> = emptyList()
    private var allFoldersCache: List<FolderItem> = emptyList()
    private var pdfPfd: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null

    init {
        VaultFileRepository.clearPreviewCache(app)
        viewModelScope.launch {
            repository.version.collect {
                reloadItems()
            }
        }
        viewModelScope.launch {
            folderRepository.version.collect {
                reloadFolders()
            }
        }
    }

    private fun reloadFolders() {
        viewModelScope.launch(Dispatchers.IO) {
            allFoldersCache = folderRepository.getFolders(FolderScope.VAULT)
            val cur = _state.value.currentFolderId
            if (cur != null && allFoldersCache.none { it.id == cur }) {
                _state.value = _state.value.copy(currentFolderId = null)
            }
            applyFilter()
        }
    }

    private fun reloadItems() {
        viewModelScope.launch(Dispatchers.IO) {
            allItems = repository.getAllItems()
            applyFilter()
            loadMissingVideoThumbnails(allItems)
        }
    }

    private fun loadMissingVideoThumbnails(items: List<VaultFileItem>) {
        val currentMap = _state.value.videoThumbnails
        val validIds = items.asSequence().filter { it.category == VaultCategory.VIDEO }.map { it.entity.id }.toSet()
        val updated = currentMap.filterKeys { it in validIds }.toMutableMap()
        var changed = updated.size != currentMap.size

        for (item in items) {
            if (item.category != VaultCategory.VIDEO) continue
            if (updated.containsKey(item.entity.id)) continue
            val bytes = repository.loadVideoThumbnailBytes(item) ?: continue
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
            updated[item.entity.id] = bmp
            changed = true
        }
        if (changed) {
            _state.value = _state.value.copy(videoThumbnails = updated)
        }
    }

    private fun applyFilter() {
        val current = _state.value
        val q = current.searchQuery.trim()
        val curFolder = current.currentFolderId
        val folders = allFoldersCache

        val breadcrumbs = FolderTreeHelper.buildBreadcrumbs(folders, curFolder)
        val visibleFolders = if (q.isEmpty() && current.selectedCategory == VaultCategory.ALL) {
            folders.filter { it.parentId == curFolder }.sortedBy { it.name.lowercase() }
        } else {
            emptyList()
        }

        val counts = mutableMapOf<Long, Int>()
        for (f in folders) {
            val childFolders = folders.count { it.parentId == f.id }
            val childItems = allItems.count { it.entity.folderId == f.id }
            counts[f.id] = childFolders + childItems
        }

        val subtreeIds = if (curFolder != null && current.selectedCategory != VaultCategory.ALL && q.isEmpty()) {
            FolderTreeHelper.collectSubtreeIds(folders, curFolder)
        } else {
            null
        }

        val filtered = allItems.filter { item ->
            val folderOk = when {
                q.isNotEmpty() -> true
                current.selectedCategory != VaultCategory.ALL -> {
                    // Category chip filters across the entire vault at root,
                    // or across the current folder + all subfolders when inside a folder.
                    curFolder == null || (item.entity.folderId != null && item.entity.folderId in subtreeIds!!)
                }
                else -> item.entity.folderId == curFolder
            }
            val catOk = current.selectedCategory == VaultCategory.ALL || item.category == current.selectedCategory
            val queryOk = q.isEmpty() ||
                item.displayName.contains(q, ignoreCase = true) ||
                (item.notes?.contains(q, ignoreCase = true) == true)
            folderOk && catOk && queryOk
        }
        val activeUpdated = current.activeItem?.let { active ->
            allItems.firstOrNull { it.entity.id == active.entity.id }
        }
        _state.value = current.copy(
            items = filtered,
            allFolders = folders,
            visibleFolders = visibleFolders,
            breadcrumbs = breadcrumbs,
            folderCounts = counts,
            folderPaths = FolderTreeHelper.buildPathMap(folders),
            totalCount = allItems.size,
            totalSizeBytes = allItems.sumOf { it.entity.sizeBytes },
            activeItem = activeUpdated ?: current.activeItem
        )
    }

    fun openFolder(folderId: Long?) {
        _state.value = _state.value.copy(currentFolderId = folderId)
        applyFilter()
    }

    fun navigateUpFolder(): Boolean {
        val cur = _state.value.currentFolderId ?: return false
        val parent = allFoldersCache.firstOrNull { it.id == cur }?.parentId
        openFolder(parent)
        return true
    }

    fun createFolder(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                folderRepository.createFolder(FolderScope.VAULT, name, _state.value.currentFolderId)
            }.onSuccess {
                _state.value = _state.value.copy(message = "已创建文件夹「${it.name}」")
            }.onFailure {
                _state.value = _state.value.copy(message = "创建失败：${it.message}")
            }
        }
    }

    fun renameFolder(id: Long, newName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { folderRepository.renameFolder(id, newName) }
                .onSuccess { _state.value = _state.value.copy(message = "文件夹已重命名") }
                .onFailure { _state.value = _state.value.copy(message = "重命名失败：${it.message}") }
        }
    }

    fun deleteFolder(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val parent = allFoldersCache.firstOrNull { it.id == id }?.parentId
            folderRepository.deleteFolder(id)
            if (_state.value.currentFolderId == id) {
                _state.value = _state.value.copy(currentFolderId = parent)
            }
            repository.notifyChanged()
            _state.value = _state.value.copy(message = "已删除文件夹，内部文件已移至上一级")
        }
    }

    fun moveItemToFolder(itemId: Long, folderId: Long?) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.moveToFolder(itemId, folderId)
            _state.value = _state.value.copy(message = "已移动文件")
        }
    }

    fun selectCategory(category: VaultCategory) {
        _state.value = _state.value.copy(selectedCategory = category)
        applyFilter()
    }

    fun setSearchQuery(query: String) {
        _state.value = _state.value.copy(searchQuery = query)
        applyFilter()
    }

    fun setSearchActive(active: Boolean) {
        _state.value = _state.value.copy(
            isSearchActive = active,
            searchQuery = if (active) _state.value.searchQuery else ""
        )
        applyFilter()
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }

    fun importFiles(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.isBusy) return
        val targetFolderId = _state.value.currentFolderId
        viewModelScope.launch {
            _state.value = _state.value.copy(isBusy = true, busyText = "正在加密导入 ${uris.size} 个文件…")
            var ok = 0
            var fail = 0
            withContext(Dispatchers.IO) {
                uris.forEachIndexed { idx, uri ->
                    _state.value = _state.value.copy(busyText = "正在加密第 ${idx + 1} / ${uris.size} 个文件…")
                    try {
                        repository.importFile(uri, folderId = targetFolderId)
                        ok++
                    } catch (e: Exception) {
                        Log.e("VaultViewModel", "Failed to import $uri", e)
                        fail++
                    }
                }
            }
            val msg = buildString {
                append("已加密导入 $ok 个文件")
                if (fail > 0) append("（$fail 个失败）")
                if (ok > 0) append("；如需彻底隐藏，请手动删除原位置的未加密文件")
            }
            _state.value = _state.value.copy(isBusy = false, busyText = null, message = msg)
        }
    }

    fun openItem(item: VaultFileItem) {
        closePdfResources()
        _state.value = _state.value.copy(activeItem = item, previewContent = VaultPreviewContent.Loading)

        viewModelScope.launch {
            val content = withContext(Dispatchers.IO) {
                runCatching { loadPreviewContent(item) }.getOrElse { e ->
                    Log.e("VaultViewModel", "Preview failed for ${item.displayName}", e)
                    VaultPreviewContent.Unsupported("预览失败：${e.message ?: "无法解析该文件"}")
                }
            }
            if (_state.value.activeItem?.entity?.id == item.entity.id) {
                _state.value = _state.value.copy(previewContent = content)
            }
        }
    }

    fun closePreview() {
        closePdfResources()
        VaultFileRepository.clearPreviewCache(app)
        _state.value = _state.value.copy(activeItem = null, previewContent = null)
    }

    fun goToPdfPage(pageIndex: Int) {
        val renderer = pdfRenderer ?: return
        if (pageIndex !in 0 until renderer.pageCount) return
        viewModelScope.launch {
            val rendered = withContext(Dispatchers.IO) {
                runCatching { renderPdfPage(renderer, pageIndex) }.getOrNull()
            }
            if (rendered != null) {
                _state.value = _state.value.copy(
                    previewContent = VaultPreviewContent.PdfPreview(rendered, pageIndex, renderer.pageCount)
                )
            }
        }
    }

    private fun loadPreviewContent(item: VaultFileItem): VaultPreviewContent {
        return when (item.category) {
            VaultCategory.IMAGE -> {
                val bytes = repository.decryptToMemory(item, maxBytes = 25 * 1024 * 1024)
                val bitmap = decodeOrientedBitmap(bytes, maxEdge = 2048)
                    ?: return VaultPreviewContent.Unsupported("无法解码该图片格式，可导出或用外部应用查看")
                VaultPreviewContent.ImagePreview(bitmap)
            }
            VaultCategory.VIDEO -> {
                val tempVideo: File = repository.decryptToTempFile(item)
                VaultPreviewContent.VideoPreview(tempVideo)
            }
            VaultCategory.TEXT -> {
                val maxPreview = 512 * 1024
                val bytes = repository.decryptToMemory(item, maxBytes = 5 * 1024 * 1024)
                val truncated = bytes.size > maxPreview
                val slice = if (truncated) bytes.copyOf(maxPreview) else bytes
                VaultPreviewContent.TextPreview(String(slice, Charsets.UTF_8), truncated)
            }
            VaultCategory.PDF -> {
                val tempPdf: File = repository.decryptToTempFile(item)
                val pfd = ParcelFileDescriptor.open(tempPdf, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                if (renderer.pageCount <= 0) {
                    renderer.close()
                    pfd.close()
                    return VaultPreviewContent.Unsupported("该 PDF 没有任何页面")
                }
                pdfPfd = pfd
                pdfRenderer = renderer
                val firstPage = renderPdfPage(renderer, 0)
                VaultPreviewContent.PdfPreview(firstPage, 0, renderer.pageCount)
            }
            else -> VaultPreviewContent.Unsupported("此文件类型暂不支持内置预览，可通过下方「另存为导出」或「用其他应用打开」查看")
        }
    }

    private fun renderPdfPage(renderer: PdfRenderer, pageIndex: Int): Bitmap {
        renderer.openPage(pageIndex).use { page ->
            val targetWidth = 1080
            val scale = targetWidth.toFloat() / page.width.coerceAtLeast(1)
            val targetHeight = (page.height * scale).roundToInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bmp
        }
    }

    private fun decodeOrientedBitmap(bytes: ByteArray, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxEdge * 2 || bounds.outHeight / sample > maxEdge * 2) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null

        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return decoded
        }
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) decoded.recycle()
        return rotated
    }

    fun updateItemMetadata(id: Long, newName: String, newNotes: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.updateMetadata(id, newName, newNotes) }
                .onSuccess { _state.value = _state.value.copy(message = "文件信息已更新") }
                .onFailure { _state.value = _state.value.copy(message = "更新失败：${it.message}") }
        }
    }

    fun exportItem(item: VaultFileItem, targetUri: Uri) {
        viewModelScope.launch {
            _state.value = _state.value.copy(isBusy = true, busyText = "正在解密导出…")
            val msg = withContext(Dispatchers.IO) {
                runCatching {
                    repository.exportToUri(item, targetUri)
                    "已解密导出：${item.displayName}"
                }.getOrElse { "导出失败：${it.message}" }
            }
            _state.value = _state.value.copy(isBusy = false, busyText = null, message = msg)
        }
    }

    fun prepareExternalUri(item: VaultFileItem, onReady: (Uri, String) -> Unit) {
        viewModelScope.launch {
            _state.value = _state.value.copy(isBusy = true, busyText = "正在准备临时解密文件…")
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val temp = repository.decryptToTempFile(item)
                    FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", temp)
                }
            }
            _state.value = _state.value.copy(isBusy = false, busyText = null)
            result.onSuccess { uri ->
                onReady(uri, item.entity.mimeType)
            }.onFailure { e ->
                _state.value = _state.value.copy(message = "打开失败：${e.message}")
            }
        }
    }

    fun deleteItem(item: VaultFileItem) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_state.value.activeItem?.entity?.id == item.entity.id) {
                closePdfResources()
                VaultFileRepository.clearPreviewCache(app)
                _state.value = _state.value.copy(activeItem = null, previewContent = null)
            }
            repository.deleteItem(item)
            _state.value = _state.value.copy(message = "已彻底删除「${item.displayName}」")
        }
    }

    private fun closePdfResources() {
        runCatching { pdfRenderer?.close() }
        runCatching { pdfPfd?.close() }
        pdfRenderer = null
        pdfPfd = null
    }

    override fun onCleared() {
        closePdfResources()
        VaultFileRepository.clearPreviewCache(app)
        super.onCleared()
    }
}
