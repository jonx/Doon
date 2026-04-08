package com.doon.app.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.doon.app.glyph.GlyphController

/**
 * Converts an RGB framebuffer bitmap into a 25x25 brightness array
 * suitable for the Glyph Matrix.
 *
 * Uses a hybrid approach: full 0-255 brightness range for base luminance,
 * plus ordered dithering to add sub-level detail. This exploits the fact
 * that the Glyph Matrix supports 256 brightness levels per LED.
 */
class MatrixRenderer {

    companion object {
        const val OUT = GlyphController.MATRIX_SIZE // 25

        // Bayer 4x4 ordered dither matrix, normalized to 0..1
        private val BAYER4 = floatArrayOf(
             0f/16f,  8f/16f,  2f/16f, 10f/16f,
            12f/16f,  4f/16f, 14f/16f,  6f/16f,
             3f/16f, 11f/16f,  1f/16f,  9f/16f,
            15f/16f,  7f/16f, 13f/16f,  5f/16f,
        )
    }

    private val scaledBitmap = Bitmap.createBitmap(OUT, OUT, Bitmap.Config.ARGB_8888)
    private val scaledCanvas = Canvas(scaledBitmap)
    private val scalePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val outputFrame = IntArray(GlyphController.FRAME_LENGTH)
    private val pixelBuffer = IntArray(OUT * OUT)

    // Toggleable enhancements
    var enableContrast: Boolean = true
    var enableDithering: Boolean = true
    var enableGamma: Boolean = true
    var enableEdgeSharpen: Boolean = false
    var enableInvert: Boolean = false
    var enableAdaptiveBrightness: Boolean = false

    var contrastBoost: Float = 1.8f
    var brightnessOffset: Float = -40f
    var gammaCorrection: Float = 0.6f
    var ditherStrength: Float = 40f

    // Viewport crop: fractions of the source image (0.0 - 1.0)
    // Set by the CropFrameView drag rectangle
    var cropFracLeft: Float = 0.0f
    var cropFracTop: Float = 0.0f
    var cropFracRight: Float = 1.0f
    var cropFracBottom: Float = 0.80f  // default: cut Doom status bar

    fun render(source: Bitmap): IntArray {
        val sw = source.width
        val sh = source.height
        val srcLeft = (sw * cropFracLeft).toInt().coerceAtLeast(0)
        val srcTop = (sh * cropFracTop).toInt().coerceAtLeast(0)
        val srcRight = (sw * cropFracRight).toInt().coerceAtMost(sw)
        val srcBottom = (sh * cropFracBottom).toInt().coerceAtMost(sh)

        val cropW = srcRight - srcLeft
        val cropH = srcBottom - srcTop
        if (cropW <= 0 || cropH <= 0) return outputFrame

        // Fit into 25x25 maintaining aspect ratio (letterbox, no stretch)
        val cropAspect = cropW.toFloat() / cropH
        val dstW: Int
        val dstH: Int
        if (cropAspect > 1f) {
            // Wider than tall — fit to width, letterbox top/bottom
            dstW = OUT
            dstH = (OUT / cropAspect).toInt().coerceAtLeast(1)
        } else {
            // Taller than wide — fit to height, letterbox left/right
            dstH = OUT
            dstW = (OUT * cropAspect).toInt().coerceAtLeast(1)
        }
        val dstLeft = (OUT - dstW) / 2
        val dstTop = (OUT - dstH) / 2

        // Clear to black then draw fitted
        scaledCanvas.drawColor(android.graphics.Color.BLACK)
        scaledCanvas.drawBitmap(
            source,
            android.graphics.Rect(srcLeft, srcTop, srcRight, srcBottom),
            android.graphics.Rect(dstLeft, dstTop, dstLeft + dstW, dstTop + dstH),
            scalePaint
        )

        scaledBitmap.getPixels(pixelBuffer, 0, OUT, 0, 0, OUT, OUT)

        // Optional edge sharpening (done on pixel buffer before luminance conversion)
        if (enableEdgeSharpen) {
            applySharpen()
        }

        // Compute average luminance for adaptive brightness
        var lumSum = 0f
        for (i in pixelBuffer.indices) {
            val pixel = pixelBuffer[i]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            lumSum += 0.299f * r + 0.587f * g + 0.114f * b
        }
        val avgLum = lumSum / pixelBuffer.size
        // Adaptive offset: if scene is dark, boost more
        val adaptiveOffset = if (enableAdaptiveBrightness) {
            (128f - avgLum) * 0.5f
        } else 0f

        for (i in pixelBuffer.indices) {
            val pixel = pixelBuffer[i]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            var lum = 0.299f * r + 0.587f * g + 0.114f * b

            // Contrast
            if (enableContrast) {
                lum = (lum + brightnessOffset + adaptiveOffset) * contrastBoost
            } else {
                lum += adaptiveOffset
            }

            // Gamma
            if (enableGamma) {
                lum = if (lum > 0f) {
                    255f * Math.pow((lum / 255f).toDouble().coerceIn(0.0, 1.0), gammaCorrection.toDouble()).toFloat()
                } else 0f
            }

            // Dithering
            if (enableDithering) {
                val x = i % OUT
                val y = i / OUT
                val bayerValue = BAYER4[(y % 4) * 4 + (x % 4)]
                lum += (bayerValue - 0.5f) * ditherStrength
            }

            // Invert
            if (enableInvert) {
                lum = 255f - lum
            }

            outputFrame[i] = lum.toInt().coerceIn(0, 255)
        }

        return outputFrame
    }

    /** Simple 3x3 sharpen on the 25x25 pixel buffer */
    private fun applySharpen() {
        val copy = pixelBuffer.copyOf()
        for (y in 1 until OUT - 1) {
            for (x in 1 until OUT - 1) {
                val i = y * OUT + x
                val center = luminance(copy[i])
                val avg = (luminance(copy[i - 1]) + luminance(copy[i + 1]) +
                    luminance(copy[i - OUT]) + luminance(copy[i + OUT])) / 4f
                val sharpened = (center + (center - avg) * 1.0f).coerceIn(0f, 255f).toInt()
                pixelBuffer[i] = (0xFF shl 24) or (sharpened shl 16) or (sharpened shl 8) or sharpened
            }
        }
    }

    private fun luminance(pixel: Int): Float {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        return 0.299f * r + 0.587f * g + 0.114f * b
    }
}
