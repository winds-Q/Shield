package org.windsandroidapp.project.ui.idphoto

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.media.FaceDetector as AndroidFaceDetector
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/**
 * Cached on-device analysis of a portrait photo.
 * Re-compositing with different specs, backgrounds, or zoom takes only a few milliseconds
 * without re-running ML inference.
 */
data class PortraitAnalysis(
    val sourceBitmap: Bitmap,
    val maskWidth: Int,
    val maskHeight: Int,
    val foregroundMask: FloatArray,
    val faceBox: FaceBox?
)

/**
 * Fully offline on-device ID photo engine:
 * - EXIF-aware image loading & downsampling
 * - ML Kit bundled Selfie Segmentation + Face Detection
 * - Smoothstep alpha matting onto solid or gradient ID backgrounds
 * - 6-inch (300 DPI) print sheet layout rendering
 * - Scoped MediaStore saving to system gallery (`Pictures/ShieldIDPhoto`)
 */
object IdPhotoProcessor {

    private const val MAX_DECODE_DIMENSION = 1600

    /**
     * Create a temporary FileProvider URI for system camera capture.
     */
    fun createTempCameraUri(context: Context): Uri {
        val cacheDir = File(context.cacheDir, "idphoto").apply { mkdirs() }
        // Clean stale temp captures older than 1 hour
        val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
        cacheDir.listFiles()?.forEach { file ->
            if (file.lastModified() < cutoff) file.delete()
        }
        val photoFile = File(cacheDir, "capture_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            photoFile
        )
    }

    /**
     * Load a bitmap from [uri], safely downsampled and rotated according to EXIF metadata.
     */
    suspend fun loadOrientedBitmap(
        context: Context,
        uri: Uri,
        maxEdge: Int = MAX_DECODE_DIMENSION
    ): Bitmap = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver

        // Pass 1: measure dimensions (decodeStream intentionally returns null when inJustDecodeBounds=true)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = resolver.openInputStream(uri) ?: error("无法读取所选图片")
        boundsStream.use { BitmapFactory.decodeStream(it, null, boundsOpts) }

        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        require(rawW > 0 && rawH > 0) { "无法解析图片尺寸" }

        var sampleSize = 1
        while ((rawW / sampleSize) > maxEdge * 2 ||
            (rawH / sampleSize) > maxEdge * 2
        ) {
            sampleSize *= 2
        }

        // Pass 2: decode bitmap
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: error("图片解码失败")

        // Read EXIF orientation
        val orientation = resolver.openInputStream(uri)?.use { input ->
            runCatching {
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL

        val oriented = applyExifOrientation(decoded, orientation)

        // Normalize max edge to MAX_DECODE_DIMENSION for crisp yet fast processing
        val maxLongEdge = maxOf(oriented.width, oriented.height)
        if (maxLongEdge > maxEdge) {
            val scale = maxEdge.toFloat() / maxLongEdge.toFloat()
            val scaled = Bitmap.createScaledBitmap(
                oriented,
                (oriented.width * scale).roundToInt().coerceAtLeast(1),
                (oriented.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
            if (scaled !== oriented) oriented.recycle()
            scaled
        } else {
            oriented
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    /**
     * Run on-device ML Kit Selfie Segmentation + Android built-in FaceDetector
     * (with segmentation-mask head-bounds fallback) completely offline.
     */
    suspend fun analyzePortrait(bitmap: Bitmap): PortraitAnalysis = withContext(Dispatchers.Default) {
        val inputImage = InputImage.fromBitmap(bitmap, 0)

        val segmenterOptions = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()

        val segmenter = Segmentation.getClient(segmenterOptions)

        try {
            coroutineScope {
                val segDeferred = async { segmenter.process(inputImage).awaitResult() }
                val faceDeferred = async { runCatching { detectPrimaryFace(bitmap) }.getOrNull() }

                val segMask = segDeferred.await()
                val detectedFace = faceDeferred.await()

                val maskW = segMask.width
                val maskH = segMask.height
                val buffer = segMask.buffer
                buffer.rewind()
                val confidences = FloatArray(maskW * maskH)
                for (i in confidences.indices) {
                    confidences[i] = buffer.float
                }

                val primaryFace = detectedFace ?: estimateHeadBoxFromMask(
                    mask = confidences,
                    maskW = maskW,
                    maskH = maskH,
                    srcW = bitmap.width,
                    srcH = bitmap.height
                )

                PortraitAnalysis(
                    sourceBitmap = bitmap,
                    maskWidth = maskW,
                    maskHeight = maskH,
                    foregroundMask = confidences,
                    faceBox = primaryFace
                )
            }
        } finally {
            runCatching { segmenter.close() }
        }
    }

    /**
     * Detect the primary face using Android's zero-dependency built-in FaceDetector (RGB_565).
     */
    private fun detectPrimaryFace(bitmap: Bitmap): FaceBox? {
        // Android FaceDetector requires even width and RGB_565 format; downsample for speed
        val maxDim = 640
        val scale = (maxDim.toFloat() / maxOf(bitmap.width, bitmap.height)).coerceAtMost(1f)
        val rawW = (bitmap.width * scale).roundToInt().coerceAtLeast(2)
        val evenW = if (rawW % 2 == 0) rawW else rawW - 1
        val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(2)

        val rgb565 = Bitmap.createBitmap(evenW, targetH, Bitmap.Config.RGB_565)
        try {
            Canvas(rgb565).drawBitmap(
                bitmap,
                null,
                Rect(0, 0, evenW, targetH),
                Paint(Paint.FILTER_BITMAP_FLAG)
            )
            val detector = AndroidFaceDetector(evenW, targetH, 3)
            val faces = arrayOfNulls<AndroidFaceDetector.Face>(3)
            val count = detector.findFaces(rgb565, faces)
            if (count <= 0) return null

            val best = faces.take(count).filterNotNull().maxByOrNull { it.eyesDistance() } ?: return null
            val mid = PointF()
            best.getMidPoint(mid)
            val eyeDist = best.eyesDistance()
            if (eyeDist <= 1f) return null

            val invScaleX = bitmap.width.toFloat() / evenW.toFloat()
            val invScaleY = bitmap.height.toFloat() / targetH.toFloat()
            val cx = mid.x * invScaleX
            val cy = mid.y * invScaleY
            val faceHalfW = eyeDist * 1.25f * invScaleX
            val faceTop = cy - eyeDist * 1.35f * invScaleY
            val faceBottom = cy + eyeDist * 1.65f * invScaleY

            return FaceBox(
                left = (cx - faceHalfW).coerceAtLeast(0f),
                top = faceTop.coerceAtLeast(0f),
                right = (cx + faceHalfW).coerceAtMost(bitmap.width.toFloat()),
                bottom = faceBottom.coerceAtMost(bitmap.height.toFloat())
            )
        } finally {
            rgb565.recycle()
        }
    }

    /**
     * Fallback: estimate head bounding box from the upper foreground silhouette of the selfie mask.
     */
    private fun estimateHeadBoxFromMask(
        mask: FloatArray,
        maskW: Int,
        maskH: Int,
        srcW: Int,
        srcH: Int
    ): FaceBox? {
        var minY = maskH
        var maxY = -1
        for (y in 0 until maskH) {
            val row = y * maskW
            for (x in 0 until maskW) {
                if (mask[row + x] >= 0.6f) {
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    break
                }
            }
        }
        if (maxY <= minY) return null

        val fgHeight = (maxY - minY).toFloat()
        val headEndY = (minY + (fgHeight * 0.38f).roundToInt()).coerceAtMost(maxY)
        var headMinX = maskW
        var headMaxX = -1
        for (y in minY..headEndY) {
            val row = y * maskW
            for (x in 0 until maskW) {
                if (mask[row + x] >= 0.6f) {
                    if (x < headMinX) headMinX = x
                    if (x > headMaxX) headMaxX = x
                }
            }
        }
        if (headMaxX <= headMinX) return null

        val sx = srcW.toFloat() / maskW.toFloat()
        val sy = srcH.toFloat() / maskH.toFloat()
        return FaceBox(
            left = headMinX * sx,
            top = minY * sy,
            right = headMaxX * sx,
            bottom = headEndY * sy
        )
    }

    /**
     * Render a single standard ID photo at exact 300 DPI pixel dimensions.
     */
    suspend fun renderIdPhoto(
        analysis: PortraitAnalysis,
        spec: IdPhotoSpec,
        background: IdPhotoBackground,
        replaceBackground: Boolean = true,
        zoom: Float = 1.0f,
        verticalOffset: Float = 0f,
        softEdge: Boolean = true
    ): Bitmap = withContext(Dispatchers.Default) {
        val src = analysis.sourceBitmap
        val outW = spec.widthPx
        val outH = spec.heightPx

        val crop = IdPhotoCropMath.computeCropRect(
            srcWidth = src.width,
            srcHeight = src.height,
            targetAspectRatio = spec.aspectRatio,
            face = analysis.faceBox,
            zoom = zoom,
            verticalOffsetFraction = verticalOffset
        )

        // Render cropped source directly onto target-sized ARGB bitmap using high-quality filtering
        val croppedForeground = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val fgCanvas = Canvas(croppedForeground)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val srcLeft = crop.left.roundToInt().coerceIn(0, (src.width - 1).coerceAtLeast(0))
        val srcTop = crop.top.roundToInt().coerceIn(0, (src.height - 1).coerceAtLeast(0))
        val srcRight = crop.right.roundToInt().coerceIn((srcLeft + 1).coerceAtMost(src.width), src.width)
        val srcBottom = crop.bottom.roundToInt().coerceIn((srcTop + 1).coerceAtMost(src.height), src.height)
        val srcRect = Rect(srcLeft, srcTop, srcRight, srcBottom)
        fgCanvas.drawBitmap(src, srcRect, Rect(0, 0, outW, outH), paint)

        if (!replaceBackground) {
            return@withContext croppedForeground
        }

        val fgPixels = IntArray(outW * outH)
        croppedForeground.getPixels(fgPixels, 0, outW, 0, 0, outW, outH)
        croppedForeground.recycle()

        val outPixels = IntArray(outW * outH)
        val maskW = analysis.maskWidth
        val maskH = analysis.maskHeight
        val mask = analysis.foregroundMask
        val srcW = src.width.toFloat()
        val srcH = src.height.toFloat()

        val topR = Color.red(background.topColorArgb)
        val topG = Color.green(background.topColorArgb)
        val topB = Color.blue(background.topColorArgb)
        val botR = Color.red(background.bottomColorArgb)
        val botG = Color.green(background.bottomColorArgb)
        val botB = Color.blue(background.bottomColorArgb)

        val lowEdge = if (softEdge) 0.25f else 0.46f
        val highEdge = if (softEdge) 0.82f else 0.56f

        for (y in 0 until outH) {
            if ((y and 31) == 0) coroutineContext.ensureActive()
            val vFrac = y.toFloat() / (outH - 1).coerceAtLeast(1)
            val bgR = (topR + (botR - topR) * vFrac).roundToInt()
            val bgG = (topG + (botG - topG) * vFrac).roundToInt()
            val bgB = (topB + (botB - topB) * vFrac).roundToInt()

            val srcY = crop.top + (y + 0.5f) / outH * crop.height
            val maskY = (srcY / srcH * maskH - 0.5f).coerceIn(0f, (maskH - 1).toFloat())
            val y0 = maskY.toInt()
            val y1 = (y0 + 1).coerceAtMost(maskH - 1)
            val wy = maskY - y0

            val rowOffset = y * outW
            val maskRow0 = y0 * maskW
            val maskRow1 = y1 * maskW

            for (x in 0 until outW) {
                val srcX = crop.left + (x + 0.5f) / outW * crop.width
                val maskX = (srcX / srcW * maskW - 0.5f).coerceIn(0f, (maskW - 1).toFloat())
                val x0 = maskX.toInt()
                val x1 = (x0 + 1).coerceAtMost(maskW - 1)
                val wx = maskX - x0

                // Bilinear interpolation of segmentation confidence mask
                val c00 = mask[maskRow0 + x0]
                val c10 = mask[maskRow0 + x1]
                val c01 = mask[maskRow1 + x0]
                val c11 = mask[maskRow1 + x1]
                val topInterp = c00 + (c10 - c00) * wx
                val botInterp = c01 + (c11 - c01) * wx
                val confidence = topInterp + (botInterp - topInterp) * wy

                val alpha = IdPhotoCropMath.smoothstep(lowEdge, highEdge, confidence)
                val pixel = fgPixels[rowOffset + x]

                if (alpha >= 0.995f) {
                    outPixels[rowOffset + x] = pixel or 0xFF000000.toInt()
                } else if (alpha <= 0.005f) {
                    outPixels[rowOffset + x] = Color.rgb(bgR, bgG, bgB)
                } else {
                    val inv = 1f - alpha
                    val r = (Color.red(pixel) * alpha + bgR * inv).roundToInt().coerceIn(0, 255)
                    val g = (Color.green(pixel) * alpha + bgG * inv).roundToInt().coerceIn(0, 255)
                    val b = (Color.blue(pixel) * alpha + bgB * inv).roundToInt().coerceIn(0, 255)
                    outPixels[rowOffset + x] = Color.rgb(r, g, b)
                }
            }
        }

        Bitmap.createBitmap(outPixels, outW, outH, Bitmap.Config.ARGB_8888)
    }

    /**
     * Tile [singlePhoto] onto a standard 6-inch (1800×1200 px, 300 DPI) print sheet
     * with crisp white background and subtle gray border guides for easy trimming.
     */
    suspend fun renderPrintSheet(
        singlePhoto: Bitmap,
        spec: IdPhotoSpec
    ): Bitmap = withContext(Dispatchers.Default) {
        val layout = IdPhotoCropMath.computeSixInchSheetLayout(spec)
        val sheet = Bitmap.createBitmap(layout.sheetWidthPx, layout.sheetHeightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.WHITE)

        val photoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(90, 140, 140, 140)
            strokeWidth = 1.5f
        }

        for (r in 0 until layout.rows) {
            for (c in 0 until layout.columns) {
                val left = layout.marginLeftPx + c * (layout.cellWidthPx + layout.gapPx)
                val top = layout.marginTopPx + r * (layout.cellHeightPx + layout.gapPx)
                val dst = Rect(left, top, left + layout.cellWidthPx, top + layout.cellHeightPx)
                canvas.drawBitmap(singlePhoto, null, dst, photoPaint)
                canvas.drawRect(dst, borderPaint)
            }
        }
        sheet
    }

    /**
     * Save [bitmap] as a high-quality JPEG directly into the system photo gallery
     * (`Pictures/ShieldIDPhoto`).
     */
    suspend fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        spec: IdPhotoSpec,
        background: IdPhotoBackground,
        isPrintSheet: Boolean
    ): String = withContext(Dispatchers.IO) {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val suffix = if (isPrintSheet) "6inch_sheet" else "${spec.widthPx}x${spec.heightPx}"
        val fileName = "Shield_${spec.name}_${background.name}_${suffix}_$timestamp.jpg"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ShieldIDPhoto")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("无法写入系统相册")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 98, out)) {
                        error("图片压缩保存失败")
                    }
                } ?: error("无法打开相册输出流")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val targetDir = File(picturesDir, "ShieldIDPhoto").apply { mkdirs() }
            val targetFile = File(targetDir, fileName)
            FileOutputStream(targetFile).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 98, out)) {
                    error("图片压缩保存失败")
                }
            }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DATA, targetFile.absolutePath)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            }
            context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        }

        fileName
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { ex ->
            if (cont.isActive) cont.resumeWithException(ex)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }
}
