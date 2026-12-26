package org.windsandroidapp.project.ui.idphoto

import kotlin.math.roundToInt

/**
 * Standard Chinese & international ID photo specifications at 300 DPI.
 */
enum class IdPhotoSpec(
    val displayName: String,
    val sizeMmLabel: String,
    val widthPx: Int,
    val heightPx: Int,
    val usageHint: String
) {
    ONE_INCH(
        displayName = "一寸",
        sizeMmLabel = "25 × 35 mm",
        widthPx = 295,
        heightPx = 413,
        usageHint = "简历、体检、各类资格证"
    ),
    SMALL_ONE_INCH(
        displayName = "小一寸",
        sizeMmLabel = "22 × 32 mm",
        widthPx = 260,
        heightPx = 378,
        usageHint = "驾驶证、社保卡"
    ),
    LARGE_ONE_INCH(
        displayName = "大一寸",
        sizeMmLabel = "33 × 48 mm",
        widthPx = 390,
        heightPx = 567,
        usageHint = "护照、港澳通行证"
    ),
    TWO_INCH(
        displayName = "二寸",
        sizeMmLabel = "35 × 49 mm",
        widthPx = 413,
        heightPx = 579,
        usageHint = "毕业证、公考、职称评定"
    ),
    SMALL_TWO_INCH(
        displayName = "小二寸",
        sizeMmLabel = "35 × 45 mm",
        widthPx = 413,
        heightPx = 531,
        usageHint = "签证、国际通用证件"
    );

    val aspectRatio: Float get() = widthPx.toFloat() / heightPx.toFloat()
}

/**
 * Standard ID photo background colors (solid & gradient).
 */
enum class IdPhotoBackground(
    val displayName: String,
    val topColorArgb: Int,
    val bottomColorArgb: Int = topColorArgb
) {
    BLUE("标准蓝", 0xFF438EDB.toInt()),
    WHITE("纯白", 0xFFFFFFFF.toInt()),
    RED("标准红", 0xFFD92B2B.toInt()),
    LIGHT_BLUE("浅蓝", 0xFF67B3F0.toInt()),
    GRAY("高级灰", 0xFFD8DDE4.toInt()),
    GRADIENT_BLUE("渐变蓝", 0xFF2B7DE9.toInt(), 0xFF8CC5FF.toInt());

    val isGradient: Boolean get() = topColorArgb != bottomColorArgb
}

data class FaceBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(1f)
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

data class CropRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

data class PrintSheetLayout(
    val sheetWidthPx: Int,
    val sheetHeightPx: Int,
    val columns: Int,
    val rows: Int,
    val cellWidthPx: Int,
    val cellHeightPx: Int,
    val gapPx: Int,
    val marginLeftPx: Int,
    val marginTopPx: Int
) {
    val totalPhotos: Int get() = columns * rows
}

/**
 * Pure JVM geometry helpers for ID photo framing and 6-inch print sheet tiling.
 */
object IdPhotoCropMath {

    const val SHEET_6_INCH_WIDTH_PX = 1800   // 152.4 mm @ 300 DPI (landscape)
    const val SHEET_6_INCH_HEIGHT_PX = 1200  // 101.6 mm @ 300 DPI

    /**
     * Compute a standard ID photo crop rectangle inside [srcWidth] x [srcHeight]
     * matching [targetAspectRatio] (width / height).
     *
     * When [face] is detected:
     * - Targets face width ≈ 42% of crop width (natural head & shoulders framing).
     * - Horizontally centers on face center.
     * - Places face top at ≈ 23% from top of crop (leaving headroom above hair).
     *
     * [zoom] > 1 zooms in closer; [verticalOffsetFraction] shifts the frame up/down.
     */
    fun computeCropRect(
        srcWidth: Int,
        srcHeight: Int,
        targetAspectRatio: Float,
        face: FaceBox?,
        zoom: Float = 1.0f,
        verticalOffsetFraction: Float = 0f
    ): CropRect {
        val sw = srcWidth.toFloat().coerceAtLeast(1f)
        val sh = srcHeight.toFloat().coerceAtLeast(1f)
        val safeZoom = zoom.coerceIn(0.65f, 2.2f)

        // Largest possible rect with targetAspectRatio that fits in source image
        val maxCropW: Float
        val maxCropH: Float
        if (sw / sh > targetAspectRatio) {
            maxCropH = sh
            maxCropW = sh * targetAspectRatio
        } else {
            maxCropW = sw
            maxCropH = sw / targetAspectRatio
        }

        val baseCropW: Float
        val baseCenterX: Float
        val baseTop: Float

        if (face != null) {
            val desiredW = (face.width / 0.42f) / safeZoom
            baseCropW = desiredW.coerceIn(maxCropW * 0.28f, maxCropW)
            val baseCropH = baseCropW / targetAspectRatio
            baseCenterX = face.centerX
            baseTop = face.top - baseCropH * 0.23f + verticalOffsetFraction * baseCropH
        } else {
            baseCropW = (maxCropW / safeZoom).coerceIn(maxCropW * 0.35f, maxCropW)
            val baseCropH = baseCropW / targetAspectRatio
            baseCenterX = sw / 2f
            baseTop = (sh - baseCropH) / 2f + verticalOffsetFraction * baseCropH
        }

        val cropH = baseCropW / targetAspectRatio
        val clampedLeft = (baseCenterX - baseCropW / 2f).coerceIn(0f, (sw - baseCropW).coerceAtLeast(0f))
        val clampedTop = baseTop.coerceIn(0f, (sh - cropH).coerceAtLeast(0f))

        return CropRect(
            left = clampedLeft,
            top = clampedTop,
            width = baseCropW.coerceAtMost(sw),
            height = cropH.coerceAtMost(sh)
        )
    }

    /**
     * Compute optimal tiling layout of [spec] photos onto a standard 6-inch (1800×1200 px) photo sheet.
     */
    fun computeSixInchSheetLayout(
        spec: IdPhotoSpec,
        sheetWidthPx: Int = SHEET_6_INCH_WIDTH_PX,
        sheetHeightPx: Int = SHEET_6_INCH_HEIGHT_PX,
        gapPx: Int = 14,
        outerPaddingPx: Int = 12
    ): PrintSheetLayout {
        val availW = (sheetWidthPx - outerPaddingPx * 2).coerceAtLeast(spec.widthPx)
        val availH = (sheetHeightPx - outerPaddingPx * 2).coerceAtLeast(spec.heightPx)

        val cols = ((availW + gapPx) / (spec.widthPx + gapPx)).coerceAtLeast(1)
        val rows = ((availH + gapPx) / (spec.heightPx + gapPx)).coerceAtLeast(1)

        val usedW = cols * spec.widthPx + (cols - 1) * gapPx
        val usedH = rows * spec.heightPx + (rows - 1) * gapPx

        val marginLeft = ((sheetWidthPx - usedW) / 2f).roundToInt().coerceAtLeast(0)
        val marginTop = ((sheetHeightPx - usedH) / 2f).roundToInt().coerceAtLeast(0)

        return PrintSheetLayout(
            sheetWidthPx = sheetWidthPx,
            sheetHeightPx = sheetHeightPx,
            columns = cols,
            rows = rows,
            cellWidthPx = spec.widthPx,
            cellHeightPx = spec.heightPx,
            gapPx = gapPx,
            marginLeftPx = marginLeft,
            marginTopPx = marginTop
        )
    }

    /**
     * Smoothstep transition for natural hair/shoulder alpha feathering.
     */
    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
