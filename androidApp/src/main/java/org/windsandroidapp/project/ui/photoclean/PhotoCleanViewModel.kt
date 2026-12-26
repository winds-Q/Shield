package org.windsandroidapp.project.ui.photoclean

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.windsandroidapp.project.tools.photoclean.CleanQuality
import org.windsandroidapp.project.tools.photoclean.CleanSize
import org.windsandroidapp.project.tools.photoclean.ExifSummary
import org.windsandroidapp.project.tools.photoclean.PrivacyPhotoCleaner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CleanStatus { PENDING, WORKING, DONE, FAILED }

data class CleanItem(
    val uri: Uri,
    val summary: ExifSummary?,
    val status: CleanStatus = CleanStatus.PENDING,
    val message: String? = null
)

data class PhotoCleanUiState(
    val items: List<CleanItem> = emptyList(),
    val size: CleanSize = CleanSize.ORIGINAL,
    val quality: CleanQuality = CleanQuality.NORMAL,
    val isInspecting: Boolean = false,
    val isCleaning: Boolean = false,
    val message: String? = null
)

class PhotoCleanViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(PhotoCleanUiState())
    val state: StateFlow<PhotoCleanUiState> = _state.asStateFlow()

    fun setSize(size: CleanSize) { _state.value = _state.value.copy(size = size) }
    fun setQuality(quality: CleanQuality) { _state.value = _state.value.copy(quality = quality) }
    fun consumeMessage() { _state.value = _state.value.copy(message = null) }
    fun clearAll() { if (!_state.value.isCleaning) _state.value = _state.value.copy(items = emptyList()) }

    fun addPhotos(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.isCleaning) return
        _state.value = _state.value.copy(isInspecting = true)
        viewModelScope.launch {
            val app = getApplication<Application>()
            val known = _state.value.items.map { it.uri }.toSet()
            val added = uris.distinct().filter { it !in known }.take(60).map { uri ->
                val summary = runCatching { PrivacyPhotoCleaner.inspect(app, uri) }.getOrNull()
                CleanItem(uri, summary)
            }
            _state.value = _state.value.copy(items = _state.value.items + added, isInspecting = false)
        }
    }

    fun removeItem(uri: Uri) {
        if (_state.value.isCleaning) return
        _state.value = _state.value.copy(items = _state.value.items.filterNot { it.uri == uri })
    }

    fun cleanAll() {
        val snapshot = _state.value
        if (snapshot.isCleaning || snapshot.items.isEmpty()) return
        _state.value = snapshot.copy(isCleaning = true)

        viewModelScope.launch {
            val app = getApplication<Application>()
            var ok = 0
            var fail = 0
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())

            snapshot.items.forEachIndexed { index, item ->
                if (item.status == CleanStatus.DONE) { ok++; return@forEachIndexed }
                update(item.uri) { it.copy(status = CleanStatus.WORKING, message = null) }
                try {
                    val cleaned = PrivacyPhotoCleaner.clean(app, item.uri, snapshot.size, snapshot.quality)
                    val name = "Clean_${stamp}_${index + 1}.${cleaned.extension}"
                    PrivacyPhotoCleaner.saveToGallery(app, cleaned.bytes, name, cleaned.mime)
                    val before = item.summary?.sizeBytes ?: 0L
                    val msg = buildString {
                        append("已保存 $name（${cleaned.width}×${cleaned.height}")
                        if (before > 0) append("，${fmt(before)} → ${fmt(cleaned.bytes.size.toLong())}")
                        append("）")
                        append(if (cleaned.metadataFree) " · 已校验无位置/设备信息" else " · 校验未通过")
                    }
                    update(item.uri) { it.copy(status = CleanStatus.DONE, message = msg) }
                    ok++
                } catch (e: Exception) {
                    Log.e("PhotoClean", "Failed to clean ${item.uri}", e)
                    update(item.uri) { it.copy(status = CleanStatus.FAILED, message = e.message ?: "处理失败") }
                    fail++
                }
            }
            _state.value = _state.value.copy(
                isCleaning = false,
                message = "完成：成功 $ok 张" + if (fail > 0) "，失败 $fail 张" else "（已保存到相册 Pictures/ShieldClean）"
            )
        }
    }

    private fun update(uri: Uri, transform: (CleanItem) -> CleanItem) {
        _state.value = _state.value.copy(
            items = _state.value.items.map { if (it.uri == uri) transform(it) else it }
        )
    }

    private fun fmt(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.getDefault(), "%.0f KB", bytes / 1024.0)
        else -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
