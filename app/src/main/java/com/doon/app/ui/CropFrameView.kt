package com.doon.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * Draggable/resizable crop rectangle overlaid on the game view.
 * The selected region is what gets sent to the Glyph Matrix.
 *
 * - Drag the center to move
 * - Drag edges/corners to resize
 * - Everything outside the rectangle is dimmed
 */
class CropFrameView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Crop rect in fraction of view size (0..1)
    var cropLeft = 0.0f
    var cropTop = 0.0f
    var cropRight = 1.0f
    var cropBottom = 0.80f  // default: cut status bar

    var onCropChanged: ((left: Float, top: Float, right: Float, bottom: Float) -> Unit)? = null
    var onDone: (() -> Unit)? = null

    var isVisible = true
        set(value) {
            field = value
            visibility = if (value) VISIBLE else GONE
        }

    private enum class DragMode { NONE, MOVE, LEFT, RIGHT, TOP, BOTTOM, TL, TR, BL, BR }
    private var dragMode = DragMode.NONE
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragStartCropL = 0f
    private var dragStartCropT = 0f
    private var dragStartCropR = 0f
    private var dragStartCropB = 0f

    private val handleSize = 0.04f // fraction of screen width for edge grab zone

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!isVisible) return

        val w = width.toFloat()
        val h = height.toFloat()

        val left = cropLeft * w
        val top = cropTop * h
        val right = cropRight * w
        val bottom = cropBottom * h

        // Dim everything outside the crop
        paint.color = Color.argb(140, 0, 0, 0)
        paint.style = Paint.Style.FILL
        canvas.drawRect(0f, 0f, w, top, paint)           // above
        canvas.drawRect(0f, bottom, w, h, paint)          // below
        canvas.drawRect(0f, top, left, bottom, paint)     // left
        canvas.drawRect(right, top, w, bottom, paint)     // right

        // Crop rectangle border
        paint.color = Color.rgb(0, 255, 136)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        canvas.drawRect(left, top, right, bottom, paint)

        // Corner handles
        paint.style = Paint.Style.FILL
        val hs = 12f
        canvas.drawRect(left - hs, top - hs, left + hs, top + hs, paint)
        canvas.drawRect(right - hs, top - hs, right + hs, top + hs, paint)
        canvas.drawRect(left - hs, bottom - hs, left + hs, bottom + hs, paint)
        canvas.drawRect(right - hs, bottom - hs, right + hs, bottom + hs, paint)

        // Label
        paint.style = Paint.Style.FILL
        paint.textSize = 32f
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.rgb(0, 255, 136)
        val cropW = ((cropRight - cropLeft) * 100).toInt()
        val cropH = ((cropBottom - cropTop) * 100).toInt()
        canvas.drawText("GLYPH CROP ${cropW}%×${cropH}%", (left + right) / 2, top - 16, paint)

        // DONE button at center of screen
        val doneLeft = w * 0.35f
        val doneRight = w * 0.65f
        val doneTop = h * 0.47f
        val doneBottom = h * 0.53f
        paint.color = Color.argb(200, 0, 180, 100)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(RectF(doneLeft, doneTop, doneRight, doneBottom), 16f, 16f, paint)
        paint.color = Color.WHITE
        paint.textSize = 36f
        canvas.drawText("DONE", (doneLeft + doneRight) / 2, (doneTop + doneBottom) / 2 + 12, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isVisible) return false

        val w = width.toFloat()
        val h = height.toFloat()
        val fx = event.x / w  // fraction
        val fy = event.y / h

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Check DONE button hit (center of screen)
                if (fx >= 0.35f && fx <= 0.65f && fy >= 0.47f && fy <= 0.53f) {
                    onDone?.invoke()
                    return true
                }

                dragStartX = fx
                dragStartY = fy
                dragStartCropL = cropLeft
                dragStartCropT = cropTop
                dragStartCropR = cropRight
                dragStartCropB = cropBottom
                dragMode = classifyHit(fx, fy)
                return dragMode != DragMode.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragMode == DragMode.NONE) return false
                val dx = fx - dragStartX
                val dy = fy - dragStartY
                applyDrag(dx, dy)
                notifyCropChanged()
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragMode = DragMode.NONE
                return true
            }
        }
        return false
    }

    private fun classifyHit(fx: Float, fy: Float): DragMode {
        val hs = handleSize
        val nearLeft = Math.abs(fx - cropLeft) < hs
        val nearRight = Math.abs(fx - cropRight) < hs
        val nearTop = Math.abs(fy - cropTop) < hs
        val nearBottom = Math.abs(fy - cropBottom) < hs

        // Corners first
        if (nearLeft && nearTop) return DragMode.TL
        if (nearRight && nearTop) return DragMode.TR
        if (nearLeft && nearBottom) return DragMode.BL
        if (nearRight && nearBottom) return DragMode.BR

        // Edges
        if (nearLeft && fy > cropTop && fy < cropBottom) return DragMode.LEFT
        if (nearRight && fy > cropTop && fy < cropBottom) return DragMode.RIGHT
        if (nearTop && fx > cropLeft && fx < cropRight) return DragMode.TOP
        if (nearBottom && fx > cropLeft && fx < cropRight) return DragMode.BOTTOM

        // Inside = move
        if (fx > cropLeft && fx < cropRight && fy > cropTop && fy < cropBottom) return DragMode.MOVE

        return DragMode.NONE
    }

    private fun applyDrag(dx: Float, dy: Float) {
        val minSize = 0.03f // minimum crop size (small enough for the face sprite)

        when (dragMode) {
            DragMode.MOVE -> {
                val cw = dragStartCropR - dragStartCropL
                val ch = dragStartCropB - dragStartCropT
                cropLeft = (dragStartCropL + dx).coerceIn(0f, 1f - cw)
                cropTop = (dragStartCropT + dy).coerceIn(0f, 1f - ch)
                cropRight = cropLeft + cw
                cropBottom = cropTop + ch
            }
            DragMode.LEFT -> {
                cropLeft = (dragStartCropL + dx).coerceIn(0f, cropRight - minSize)
            }
            DragMode.RIGHT -> {
                cropRight = (dragStartCropR + dx).coerceIn(cropLeft + minSize, 1f)
            }
            DragMode.TOP -> {
                cropTop = (dragStartCropT + dy).coerceIn(0f, cropBottom - minSize)
            }
            DragMode.BOTTOM -> {
                cropBottom = (dragStartCropB + dy).coerceIn(cropTop + minSize, 1f)
            }
            DragMode.TL -> {
                cropLeft = (dragStartCropL + dx).coerceIn(0f, cropRight - minSize)
                cropTop = (dragStartCropT + dy).coerceIn(0f, cropBottom - minSize)
            }
            DragMode.TR -> {
                cropRight = (dragStartCropR + dx).coerceIn(cropLeft + minSize, 1f)
                cropTop = (dragStartCropT + dy).coerceIn(0f, cropBottom - minSize)
            }
            DragMode.BL -> {
                cropLeft = (dragStartCropL + dx).coerceIn(0f, cropRight - minSize)
                cropBottom = (dragStartCropB + dy).coerceIn(cropTop + minSize, 1f)
            }
            DragMode.BR -> {
                cropRight = (dragStartCropR + dx).coerceIn(cropLeft + minSize, 1f)
                cropBottom = (dragStartCropB + dy).coerceIn(cropTop + minSize, 1f)
            }
            DragMode.NONE -> {}
        }
    }

    private fun notifyCropChanged() {
        onCropChanged?.invoke(cropLeft, cropTop, cropRight, cropBottom)
    }
}
