package org.windsandroidapp.project.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.windsandroidapp.project.data.db.ShieldDatabase
import org.windsandroidapp.project.data.db.VaultFileEntity
import org.windsandroidapp.project.data.encryption.CryptoManager
import org.windsandroidapp.project.data.encryption.VaultStreamCrypto
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.roundToInt

enum class VaultCategory(val code: String, val label: String) {
    ALL("ALL", "全部"),
    IMAGE("IMAGE", "图片"),
    VIDEO("VIDEO", "视频"),
    PDF("PDF", "PDF"),
    DOCUMENT("DOCUMENT", "文档"),
    TEXT("TEXT", "文本"),
    OTHER("OTHER", "其他");

    companion object {
        fun fromCode(code: String): VaultCategory = entries.firstOrNull { it.code == code } ?: OTHER

        fun detect(fileName: String, mimeType: String): VaultCategory {
            val mime = mimeType.lowercase()
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return when {
                mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic") -> IMAGE
                mime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v", "flv", "ts", "wmv") -> VIDEO
                mime == "application/pdf" || ext == "pdf" -> PDF
                ext in setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "rtf") ||
                    mime.contains("word") || mime.contains("spreadsheet") || mime.contains("presentation") -> DOCUMENT
                mime.startsWith("text/") || ext in setOf("txt", "md", "json", "xml", "csv", "log", "yaml", "yml", "ini") -> TEXT
                else -> OTHER
            }
        }
    }
}

data class VaultFileItem(
    val entity: VaultFileEntity,
    val displayName: String,
    val notes: String?,
    val category: VaultCategory
)

/**
 * Encrypted file vault repository.
 *
 * - Encrypted blobs are stored inside app-private `filesDir/vault/<uuid>.enc`,
 *   completely invisible to Android file managers, gallery, MTP, and other apps.
 * - Filenames and notes are encrypted in SQLCipher; file contents are encrypted
 *   with chunked AES-256-GCM using a dedicated HKDF-derived vault key.
 */
class VaultFileRepository(
    private val appContext: Context,
    private val db: ShieldDatabase,
    private val fieldCrypto: CryptoManager,
    private val vaultKeyBytes: ByteArray
) {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    companion object {
        private const val VAULT_DIR = "vault"
        private const val PREVIEW_CACHE_DIR = "vault_preview"

        fun clearPreviewCache(context: Context) {
            val dir = File(context.cacheDir, PREVIEW_CACHE_DIR)
            if (!dir.exists()) return
            dir.listFiles()?.forEach { file ->
                runCatching {
                    // Best-effort quick wipe of small temp files before delete
                    if (file.isFile && file.length() in 1..(2 * 1024 * 1024)) {
                        FileOutputStream(file).use { out -> out.write(ByteArray(minOf(file.length().toInt(), 4096))) }
                    }
                    file.delete()
                }
            }
        }
    }

    private fun vaultDir(): File = File(appContext.filesDir, VAULT_DIR).apply { mkdirs() }

    private fun thumbFileFor(storageName: String): File = File(vaultDir(), "thumb_$storageName")

    private fun previewCacheDir(): File = File(appContext.cacheDir, PREVIEW_CACHE_DIR).apply { mkdirs() }

    fun notifyChanged() {
        _version.value = _version.value + 1
    }

    fun getAllItems(): List<VaultFileItem> = db.getAllVaultFiles().map { toItem(it) }

    fun getItemById(id: Long): VaultFileItem? = db.getVaultFileById(id)?.let { toItem(it) }

    private fun toItem(entity: VaultFileEntity): VaultFileItem {
        val name = runCatching { fieldCrypto.decrypt(entity.nameEncrypted, entity.nameIv) }
            .getOrDefault("加密文件 #${entity.id}")
        val notes = if (entity.notesEncrypted != null && entity.notesIv != null) {
            runCatching { fieldCrypto.decrypt(entity.notesEncrypted, entity.notesIv) }.getOrNull()
        } else null
        val storedCategory = VaultCategory.fromCode(entity.category)
        val resolvedCategory = if (storedCategory == VaultCategory.OTHER) {
            VaultCategory.detect(name, entity.mimeType)
        } else {
            storedCategory
        }
        return VaultFileItem(
            entity = entity,
            displayName = name,
            notes = notes,
            category = resolvedCategory
        )
    }

    fun importFile(uri: Uri, notes: String? = null, folderId: Long? = null): VaultFileItem {
        val resolver = appContext.contentResolver
        var fileName = "file_${System.currentTimeMillis()}"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.takeIf { it.isNotBlank() }?.let { fileName = it }
            }
        }
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val category = VaultCategory.detect(fileName, mimeType)

        val storageName = "${UUID.randomUUID().toString().replace("-", "")}.enc"
        val targetFile = File(vaultDir(), storageName)

        val plainSize = try {
            val input = resolver.openInputStream(uri) ?: error("无法读取所选文件")
            input.use { ins ->
                BufferedInputStream(ins).use { bis ->
                    BufferedOutputStream(FileOutputStream(targetFile)).use { bos ->
                        VaultStreamCrypto.encryptStream(vaultKeyBytes, bis, bos)
                    }
                }
            }
        } catch (e: Exception) {
            runCatching { targetFile.delete() }
            throw e
        }

        val (nameIv, nameEnc) = fieldCrypto.encrypt(fileName)
        val notePair = notes?.trim()?.takeIf { it.isNotEmpty() }?.let { fieldCrypto.encrypt(it) }
        val now = System.currentTimeMillis()
        val entity = VaultFileEntity(
            storageName = storageName,
            nameEncrypted = nameEnc,
            nameIv = nameIv,
            mimeType = mimeType,
            category = category.code,
            sizeBytes = plainSize,
            notesEncrypted = notePair?.second,
            notesIv = notePair?.first,
            folderId = folderId,
            createdAt = now,
            updatedAt = now
        )
        val id = db.insertVaultFile(entity)
        if (category == VaultCategory.VIDEO) {
            generateEncryptedVideoThumbnail(uri, storageName)
        }
        notifyChanged()
        return VaultFileItem(entity.copy(id = id), fileName, notes?.trim()?.takeIf { it.isNotEmpty() }, category)
    }

    private fun generateEncryptedVideoThumbnail(sourceUri: Uri, storageName: String) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(appContext, sourceUri)
            val frame = retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return
            val maxEdge = 240f
            val scale = minOf(maxEdge / frame.width.coerceAtLeast(1), maxEdge / frame.height.coerceAtLeast(1), 1f)
            val scaled = if (scale < 1f) {
                val w = (frame.width * scale).roundToInt().coerceAtLeast(1)
                val h = (frame.height * scale).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(frame, w, h, true).also {
                    if (it !== frame) frame.recycle()
                }
            } else {
                frame
            }
            val jpegBytes = ByteArrayOutputStream().use { bos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 75, bos)
                bos.toByteArray()
            }
            scaled.recycle()

            val thumbFile = thumbFileFor(storageName)
            BufferedOutputStream(FileOutputStream(thumbFile)).use { bos ->
                VaultStreamCrypto.encryptStream(vaultKeyBytes, ByteArrayInputStream(jpegBytes), bos)
            }
        } catch (_: Throwable) {
            // Thumbnail generation is best-effort; never fail video import
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Decrypts a video's encrypted thumbnail directly into memory (never touches public storage).
     */
    fun loadVideoThumbnailBytes(item: VaultFileItem): ByteArray? {
        val thumbFile = thumbFileFor(item.entity.storageName)
        if (!thumbFile.exists()) return null
        return runCatching {
            BufferedInputStream(FileInputStream(thumbFile)).use { bis ->
                VaultStreamCrypto.decryptToBytes(vaultKeyBytes, bis, maxBytes = 2 * 1024 * 1024)
            }
        }.getOrNull()
    }

    fun updateMetadata(id: Long, newDisplayName: String, newNotes: String?) {
        val existing = db.getVaultFileById(id) ?: return
        val cleanName = newDisplayName.trim()
        require(cleanName.isNotEmpty()) { "文件名不能为空" }
        val (nameIv, nameEnc) = fieldCrypto.encrypt(cleanName)
        val notePair = newNotes?.trim()?.takeIf { it.isNotEmpty() }?.let { fieldCrypto.encrypt(it) }
        val newCategory = VaultCategory.detect(cleanName, existing.mimeType)
        db.updateVaultFile(
            existing.copy(
                nameEncrypted = nameEnc,
                nameIv = nameIv,
                category = newCategory.code,
                notesEncrypted = notePair?.second,
                notesIv = notePair?.first,
                updatedAt = System.currentTimeMillis()
            )
        )
        notifyChanged()
    }

    /**
     * Decrypts file directly into RAM for zero-disk-footprint image/text preview.
     */
    fun decryptToMemory(item: VaultFileItem, maxBytes: Int = 20 * 1024 * 1024): ByteArray {
        val encFile = File(vaultDir(), item.entity.storageName)
        if (!encFile.exists()) error("加密文件数据已丢失")
        return BufferedInputStream(FileInputStream(encFile)).use { bis ->
            VaultStreamCrypto.decryptToBytes(vaultKeyBytes, bis, maxBytes)
        }
    }

    /**
     * Decrypts file into a temporary file inside private `cacheDir/vault_preview/` for PDF
     * rendering or external app sharing. Caller / lock handler clears this directory.
     */
    fun decryptToTempFile(item: VaultFileItem): File {
        clearPreviewCache(appContext)
        val encFile = File(vaultDir(), item.entity.storageName)
        if (!encFile.exists()) error("加密文件数据已丢失")
        val safeName = item.displayName.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "file" }
        val outFile = File(previewCacheDir(), safeName)
        BufferedInputStream(FileInputStream(encFile)).use { bis ->
            BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                VaultStreamCrypto.decryptStream(vaultKeyBytes, bis, bos)
            }
        }
        return outFile
    }

    /**
     * Streams decrypted file directly to a user-chosen SAF destination URI.
     */
    fun exportToUri(item: VaultFileItem, targetUri: Uri): Long {
        val encFile = File(vaultDir(), item.entity.storageName)
        if (!encFile.exists()) error("加密文件数据已丢失")
        val output = appContext.contentResolver.openOutputStream(targetUri) ?: error("无法写入目标文件")
        return BufferedInputStream(FileInputStream(encFile)).use { bis ->
            BufferedOutputStream(output).use { bos ->
                VaultStreamCrypto.decryptStream(vaultKeyBytes, bis, bos)
            }
        }
    }

    fun moveToFolder(id: Long, folderId: Long?) {
        db.updateVaultFileFolder(id, folderId)
        notifyChanged()
    }

    fun deleteItem(item: VaultFileItem) {
        val encFile = File(vaultDir(), item.entity.storageName)
        if (encFile.exists()) {
            runCatching { encFile.delete() }
        }
        val thumbFile = thumbFileFor(item.entity.storageName)
        if (thumbFile.exists()) {
            runCatching { thumbFile.delete() }
        }
        db.deleteVaultFile(item.entity.id)
        notifyChanged()
    }
}
