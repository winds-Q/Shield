package org.windsandroidapp.project.ui.idphoto

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class IdPhotoUiState(
    val hasPhoto: Boolean = false,
    val faceDetected: Boolean = false,
    val selectedSpec: IdPhotoSpec = IdPhotoSpec.ONE_INCH,
    val selectedBackground: IdPhotoBackground = IdPhotoBackground.BLUE,
    val replaceBackground: Boolean = true,
    val softEdge: Boolean = true,
    val zoom: Float = 1.0f,
    val verticalOffset: Float = 0f,
    val previewPrintSheet: Boolean = false,
    val previewBitmap: Bitmap? = null,
    val isAnalyzing: Boolean = false,
    val isRendering: Boolean = false,
    val isSaving: Boolean = false,
    val statusMessage: String? = null
)

class IdPhotoViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(IdPhotoUiState())
    val uiState: StateFlow<IdPhotoUiState> = _uiState.asStateFlow()

    private var currentAnalysis: PortraitAnalysis? = null
    private var latestSingleBitmap: Bitmap? = null
    private var renderJob: Job? = null
    private var pendingCameraUri: Uri? = null

    fun setPendingCameraUri(uri: Uri?) {
        pendingCameraUri = uri
    }

    fun consumePendingCameraUri(): Uri? {
        val uri = pendingCameraUri
        pendingCameraUri = null
        return uri
    }

    fun loadFromUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isAnalyzing = true,
                statusMessage = null
            )
            try {
                val app = getApplication<Application>()
                val orientedBitmap = IdPhotoProcessor.loadOrientedBitmap(app, uri)
                val analysis = IdPhotoProcessor.analyzePortrait(orientedBitmap)

                currentAnalysis = analysis
                _uiState.value = _uiState.value.copy(
                    hasPhoto = true,
                    faceDetected = analysis.faceBox != null,
                    zoom = 1.0f,
                    verticalOffset = 0f,
                    isAnalyzing = false,
                    statusMessage = if (analysis.faceBox != null) {
                        "已离线识别人像并自动居中构图"
                    } else {
                        "未检测到清晰正脸，已按居中比例裁剪，可手动微调缩放与位置"
                    }
                )
                triggerRender()
            } catch (e: Exception) {
                Log.e("IdPhotoViewModel", "Failed to load/analyze photo: $uri", e)
                _uiState.value = _uiState.value.copy(
                    isAnalyzing = false,
                    statusMessage = "处理照片失败：${e.message ?: "未知错误"}"
                )
            }
        }
    }

    fun selectSpec(spec: IdPhotoSpec) {
        if (_uiState.value.selectedSpec == spec) return
        _uiState.value = _uiState.value.copy(selectedSpec = spec)
        triggerRender()
    }

    fun selectBackground(background: IdPhotoBackground) {
        if (_uiState.value.selectedBackground == background && _uiState.value.replaceBackground) return
        _uiState.value = _uiState.value.copy(
            selectedBackground = background,
            replaceBackground = true
        )
        triggerRender()
    }

    fun setReplaceBackground(enabled: Boolean) {
        if (_uiState.value.replaceBackground == enabled) return
        _uiState.value = _uiState.value.copy(replaceBackground = enabled)
        triggerRender()
    }

    fun setSoftEdge(enabled: Boolean) {
        if (_uiState.value.softEdge == enabled) return
        _uiState.value = _uiState.value.copy(softEdge = enabled)
        triggerRender()
    }

    fun setZoom(zoom: Float) {
        _uiState.value = _uiState.value.copy(zoom = zoom.coerceIn(0.7f, 2.0f))
        triggerRender(debounceMs = 40L)
    }

    fun setVerticalOffset(offset: Float) {
        _uiState.value = _uiState.value.copy(verticalOffset = offset.coerceIn(-0.35f, 0.35f))
        triggerRender(debounceMs = 40L)
    }

    fun resetAdjustments() {
        _uiState.value = _uiState.value.copy(zoom = 1.0f, verticalOffset = 0f)
        triggerRender()
    }

    fun setPreviewPrintSheet(showSheet: Boolean) {
        if (_uiState.value.previewPrintSheet == showSheet) return
        _uiState.value = _uiState.value.copy(previewPrintSheet = showSheet)
        triggerRender()
    }

    private fun triggerRender(debounceMs: Long = 0L) {
        val analysis = currentAnalysis ?: return
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            val snapshot = _uiState.value
            if (debounceMs == 0L) {
                _uiState.value = snapshot.copy(isRendering = true)
            }
            try {
                val single = IdPhotoProcessor.renderIdPhoto(
                    analysis = analysis,
                    spec = snapshot.selectedSpec,
                    background = snapshot.selectedBackground,
                    replaceBackground = snapshot.replaceBackground,
                    zoom = snapshot.zoom,
                    verticalOffset = snapshot.verticalOffset,
                    softEdge = snapshot.softEdge
                )
                latestSingleBitmap = single

                val displayBitmap = if (snapshot.previewPrintSheet) {
                    IdPhotoProcessor.renderPrintSheet(single, snapshot.selectedSpec)
                } else {
                    single
                }
                _uiState.value = _uiState.value.copy(
                    previewBitmap = displayBitmap,
                    isRendering = false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("IdPhotoViewModel", "Failed to render preview", e)
                _uiState.value = _uiState.value.copy(
                    isRendering = false,
                    statusMessage = "渲染预览失败：${e.message}"
                )
            }
        }
    }

    fun saveToGallery(asPrintSheet: Boolean) {
        val analysis = currentAnalysis ?: return
        val state = _uiState.value
        if (state.isSaving) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true)
            try {
                val single = latestSingleBitmap ?: IdPhotoProcessor.renderIdPhoto(
                    analysis = analysis,
                    spec = state.selectedSpec,
                    background = state.selectedBackground,
                    replaceBackground = state.replaceBackground,
                    zoom = state.zoom,
                    verticalOffset = state.verticalOffset,
                    softEdge = state.softEdge
                )
                val targetBitmap = if (asPrintSheet) {
                    IdPhotoProcessor.renderPrintSheet(single, state.selectedSpec)
                } else {
                    single
                }
                val fileName = IdPhotoProcessor.saveBitmapToGallery(
                    context = getApplication(),
                    bitmap = targetBitmap,
                    spec = state.selectedSpec,
                    background = state.selectedBackground,
                    isPrintSheet = asPrintSheet
                )
                val desc = if (asPrintSheet) {
                    val layout = IdPhotoCropMath.computeSixInchSheetLayout(state.selectedSpec)
                    "6 寸排版照（${layout.totalPhotos} 张${state.selectedSpec.displayName}）"
                } else {
                    "${state.selectedSpec.displayName}电子证件照（${state.selectedSpec.widthPx}×${state.selectedSpec.heightPx}）"
                }
                _uiState.value = _uiState.value.copy(
                    isSaving = false,
                    statusMessage = "已保存$desc 到相册 Pictures/ShieldIDPhoto/$fileName"
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSaving = false,
                    statusMessage = "保存相册失败：${e.message}"
                )
            }
        }
    }

    fun consumeStatusMessage() {
        _uiState.value = _uiState.value.copy(statusMessage = null)
    }

    override fun onCleared() {
        renderJob?.cancel()
        currentAnalysis = null
        latestSingleBitmap = null
        super.onCleared()
    }
}
