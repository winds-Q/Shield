package org.windsandroidapp.project.ui.idphoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdPhotoSpecTest {

    @Test
    fun standardSpecsMatch300DpiDimensions() {
        assertEquals(295, IdPhotoSpec.ONE_INCH.widthPx)
        assertEquals(413, IdPhotoSpec.ONE_INCH.heightPx)
        assertEquals(413, IdPhotoSpec.TWO_INCH.widthPx)
        assertEquals(579, IdPhotoSpec.TWO_INCH.heightPx)
        assertEquals(413, IdPhotoSpec.SMALL_TWO_INCH.widthPx)
        assertEquals(531, IdPhotoSpec.SMALL_TWO_INCH.heightPx)
    }

    @Test
    fun faceGuidedCropPreservesAspectRatioAndStaysWithinBounds() {
        val face = FaceBox(left = 400f, top = 260f, right = 680f, bottom = 580f)
        val crop = IdPhotoCropMath.computeCropRect(
            srcWidth = 1080,
            srcHeight = 1440,
            targetAspectRatio = IdPhotoSpec.ONE_INCH.aspectRatio,
            face = face,
            zoom = 1.0f,
            verticalOffsetFraction = 0f
        )

        assertTrue(crop.left >= 0f)
        assertTrue(crop.top >= 0f)
        assertTrue(crop.right <= 1080.01f)
        assertTrue(crop.bottom <= 1440.01f)
        assertEquals(IdPhotoSpec.ONE_INCH.aspectRatio, crop.width / crop.height, 0.01f)
        // Face center should remain near horizontal center of crop
        val cropCenterX = crop.left + crop.width / 2f
        assertEquals(face.centerX, cropCenterX, 5f)
    }

    @Test
    fun fallbackCenterCropWorksWithoutFace() {
        val crop = IdPhotoCropMath.computeCropRect(
            srcWidth = 1600,
            srcHeight = 1200,
            targetAspectRatio = IdPhotoSpec.TWO_INCH.aspectRatio,
            face = null
        )

        assertTrue(crop.left >= 0f)
        assertTrue(crop.top >= 0f)
        assertTrue(crop.right <= 1600.01f)
        assertTrue(crop.bottom <= 1200.01f)
        assertEquals(IdPhotoSpec.TWO_INCH.aspectRatio, crop.width / crop.height, 0.01f)
    }

    @Test
    fun sixInchPrintSheetTilesMultipleStandardPhotos() {
        val oneInchLayout = IdPhotoCropMath.computeSixInchSheetLayout(IdPhotoSpec.ONE_INCH)
        assertEquals(1800, oneInchLayout.sheetWidthPx)
        assertEquals(1200, oneInchLayout.sheetHeightPx)
        assertTrue("Expected at least 8 one-inch photos on 6-inch sheet, got ${oneInchLayout.totalPhotos}",
            oneInchLayout.totalPhotos >= 8)

        val twoInchLayout = IdPhotoCropMath.computeSixInchSheetLayout(IdPhotoSpec.TWO_INCH)
        assertTrue("Expected at least 4 two-inch photos on 6-inch sheet, got ${twoInchLayout.totalPhotos}",
            twoInchLayout.totalPhotos >= 4)
    }

    @Test
    fun smoothstepTransitionsSmoothlyFromZeroToOne() {
        assertEquals(0f, IdPhotoCropMath.smoothstep(0.25f, 0.85f, 0.1f), 0.0001f)
        assertEquals(1f, IdPhotoCropMath.smoothstep(0.25f, 0.85f, 0.95f), 0.0001f)
        assertEquals(0.5f, IdPhotoCropMath.smoothstep(0.25f, 0.75f, 0.5f), 0.0001f)
    }
}
