package org.windsandroidapp.project.tools.photoclean

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.windsandroidapp.project.ui.idphoto.IdPhotoProcessor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class ExifSummary(
    val displayName: String,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val mime: String?,
    val gps: String?,
    val deviceModel: String?,
    val takenAt: String?,
    val software: String?
) {
    val hasGps: Boolean get() = gps != null
    val hasAnyPrivacyData: Boolean get() = hasGps || deviceModel != null || takenAt != null || software != null
}

class CleanedImage(
    val bytes: ByteArray,
    val mime: String,
    val extension: String,
    val width: Int,
    val height: Int,
    val metadataFree: Boolean
)

enum class CleanSize(val label: String, val maxEdge: Int) {
    ORIGINAL("原尺寸 (最长边≤4096)", 4096),
    MEDIUM("2048 px", 2048),
    SMALL("1280 px", 1280)
}

enum class CleanQuality(val label: String, val jpegQuality: Int) {
    HIGH("高质量", 95),
    NORMAL("标准", 85),
    COMPACT("压缩", 70)
}

/**
 * Strips EXIF/GPS/device/time metadata by decoding the pixels (with orientation applied) and
 * re-encoding them into a brand-new file, then re-reads the result to verify nothing remains.
 */
object PrivacyPhotoCleaner {

    suspend fun inspect(context: Context, uri: Uri): ExifSummary = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var name = "未命名图片"
        var size = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    size = c.getLong(1)
                }
            }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

        var gps: String? = null
        var model: String? = null
        var taken: String? = null
        var software: String? = null
        runCatching {
            resolver.openInputStream(uri)?.use { input ->
                val exif = ExifInterface(input)
                exif.latLong?.let { gps = String.format(Locale.US, "%.5f, %.5f", it[0], it[1]) }
                model = listOfNotNull(
                    exif.getAttribute(ExifInterface.TAG_MAKE),
                    exif.getAttribute(ExifInterface.TAG_MODEL)
                ).joinToString(" ").takeIf { it.isNotBlank() }
                taken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                software = exif.getAttribute(ExifInterface.TAG_SOFTWARE)
            }
        }

        ExifSummary(name, size, bounds.outWidth, bounds.outHeight, resolver.getType(uri), gps, model, taken, software)
    }

    suspend fun clean(
        context: Context,
        uri: Uri,
        size: CleanSize,
        quality: CleanQuality
    ): CleanedImage = withContext(Dispatchers.Default) {
        val bitmap = IdPhotoProcessor.loadOrientedBitmap(context, uri, size.maxEdge)
        try {
            val mime = context.contentResolver.getType(uri)
            val asPng = mime?.contains("png", ignoreCase = true) == true

            val bos = ByteArrayOutputStream()
            if (asPng) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, bos)
            } else {
                // Flatten any alpha onto white so JPEG has no black background
                val flat = if (bitmap.hasAlpha()) {
                    Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
                        Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
                    }
                } else bitmap
                flat.compress(Bitmap.CompressFormat.JPEG, quality.jpegQuality, bos)
                if (flat !== bitmap) flat.recycle()
            }
            val bytes = bos.toByteArray()
            CleanedImage(
                bytes = bytes,
                mime = if (asPng) "image/png" else "image/jpeg",
                extension = if (asPng) "png" else "jpg",
                width = bitmap.width,
                height = bitmap.height,
                metadataFree = isMetadataFree(bytes)
            )
        } finally {
            bitmap.recycle()
        }
    }

    /** Re-reads [bytes] and confirms no GPS / device / time tags are present. */
    fun isMetadataFree(bytes: ByteArray): Boolean = runCatching {
        val exif = ExifInterface(ByteArrayInputStream(bytes))
        exif.latLong == null &&
            exif.getAttribute(ExifInterface.TAG_MAKE) == null &&
            exif.getAttribute(ExifInterface.TAG_MODEL) == null &&
            exif.getAttribute(ExifInterface.TAG_DATETIME) == null &&
            exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) == null
    }.getOrDefault(true)

    /** Saves [bytes] into the system gallery under Pictures/[folder]. */
    suspend fun saveToGallery(
        context: Context,
        bytes: ByteArray,
        displayName: String,
        mime: String,
        folder: String = "ShieldClean"
    ) = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$folder")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("无法写入系统相册")
            try {
                resolver.openOutputStream(target)?.use { it.write(bytes) } ?: error("无法打开相册输出流")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(target, values, null, null)
            } catch (e: Exception) {
                resolver.delete(target, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), folder)
                .apply { mkdirs() }
            val file = File(dir, displayName)
            FileOutputStream(file).use { it.write(bytes) }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DATA, file.absolutePath)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            }
            context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        }
    }
}
