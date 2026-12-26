package org.windsandroidapp.project.ui.convert

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.windsandroidapp.project.tools.convert.DocxPdfRenderer
import org.windsandroidapp.project.tools.convert.DocxReader
import org.windsandroidapp.project.tools.convert.PdfToDocxConverter
import java.io.File
import java.io.FileOutputStream

enum class ConvertMode(val label: String, val sourceHint: String, val targetExt: String, val targetMime: String) {
    WORD_TO_PDF("Word → PDF", "选择 .docx 文件", "pdf", "application/pdf"),
    PDF_TO_WORD(
        "PDF → Word", "选择 .pdf 文件", "docx",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    )
}

data class ConvertResult(
    val file: File,
    val displayName: String,
    val sizeBytes: Long,
    val pages: Int,
    val note: String
)

data class ConvertUiState(
    val mode: ConvertMode = ConvertMode.WORD_TO_PDF,
    val sourceUri: Uri? = null,
    val sourceName: String? = null,
    val isWorking: Boolean = false,
    val progressText: String? = null,
    val result: ConvertResult? = null,
    val message: String? = null
)

class FileConvertViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(ConvertUiState())
    val state: StateFlow<ConvertUiState> = _state.asStateFlow()

    fun setMode(mode: ConvertMode) {
        if (_state.value.isWorking || _state.value.mode == mode) return
        _state.value = ConvertUiState(mode = mode)
    }

    fun onSourcePicked(uri: Uri) {
        val name = queryName(uri) ?: "未命名文件"
        _state.value = _state.value.copy(sourceUri = uri, sourceName = name, result = null, message = null)
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }

    fun convert() {
        val current = _state.value
        val uri = current.sourceUri ?: return
        if (current.isWorking) return
        val sourceName = current.sourceName ?: "document"
        val mode = current.mode

        _state.value = current.copy(isWorking = true, result = null, progressText = "正在读取文件…", message = null)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { runConversion(mode, uri, sourceName) }
                _state.value = _state.value.copy(isWorking = false, progressText = null, result = result)
            } catch (e: Exception) {
                Log.e("FileConvert", "Conversion failed", e)
                _state.value = _state.value.copy(
                    isWorking = false,
                    progressText = null,
                    message = "转换失败：${e.message ?: e.javaClass.simpleName}"
                )
            }
        }
    }

    private fun runConversion(mode: ConvertMode, uri: Uri, sourceName: String): ConvertResult {
        val app = getApplication<Application>()
        val dir = File(app.cacheDir, "convert").apply { mkdirs() }
        // Drop stale outputs older than 1 hour
        val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
        dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }

        val outName = outputName(sourceName, mode.targetExt)
        val outFile = File(dir, outName)

        return when (mode) {
            ConvertMode.WORD_TO_PDF -> {
                if (!sourceName.lowercase().endsWith(".docx")) {
                    throw IllegalArgumentException("仅支持 .docx 文件（旧版 .doc 请先在 Word/WPS 中另存为 .docx）")
                }
                updateProgress("正在解析 Word 文档…")
                val blocks = app.contentResolver.openInputStream(uri)?.use { DocxReader.read(it) }
                    ?: throw IllegalStateException("无法读取所选文件")
                updateProgress("正在排版并生成 PDF…")
                val pages = FileOutputStream(outFile).use { DocxPdfRenderer().render(blocks, it) }
                ConvertResult(
                    outFile, outName, outFile.length(), pages,
                    "已保留文字样式、标题、列表、表格与图片；页眉页脚、文本框等复杂排版不会保留"
                )
            }
            ConvertMode.PDF_TO_WORD -> {
                val report = PdfToDocxConverter(app).convert(uri, outFile) { done, total ->
                    updateProgress("正在处理第 $done / $total 页…")
                }
                ConvertResult(outFile, outName, outFile.length(), report.pages, report.note)
            }
        }
    }

    private fun updateProgress(text: String) {
        _state.value = _state.value.copy(progressText = text)
    }

    fun saveResultTo(target: Uri) {
        val result = _state.value.result ?: return
        viewModelScope.launch {
            val msg = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(target)?.use { out ->
                        result.file.inputStream().use { it.copyTo(out) }
                    } ?: error("无法写入目标位置")
                }.fold({ "已保存：${result.displayName}" }, { "保存失败：${it.message}" })
            }
            _state.value = _state.value.copy(message = msg)
        }
    }

    private fun queryName(uri: Uri): String? =
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    companion object {
        fun outputName(sourceName: String, targetExt: String): String {
            val base = sourceName.substringBeforeLast('.', sourceName).ifBlank { "converted" }
            val safe = base.replace(Regex("""[\\/:*?"<>|]"""), "_")
            return "$safe.$targetExt"
        }
    }
}
