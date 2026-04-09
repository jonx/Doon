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
 * Draggable crop rectangle that works in BITMAP coordinates (0-1).
 *
 * The view knows where the game image sits on screen (gameRect)
 * and maps all touch/draw operations through that. The crop values
 * it stores and reports are always bitmap fractions (0-1), not screen fractions.
 */
class CropFrameView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Crop rect in BITMAP fractions (0..1 of the 320x200 Doom framebuffer)
    var cropLeft = 0.0f
    var cropTop = 0.0f
    var cropRight = 1.0f
    var cropBottom = 0.80f

    // Where the game image sits on screen, in pixels
    var gameScreenLeft = 0f
    var gameScreenTop = 0f
    var gameScreenRight = 0f
    var gameScreenBottom = 0f

    var onCropChanged: ((left: Float, top: Float, right: Float, bottom: Float) -> Unit)? = null
    var onDone: (() -> Unit)? = null

    var isVisible = true
        set(value) {
            field = value
            visibility = if (value) VISIBLE else GONE
        }

    private enum class DragMode { NONE, MOVE, LEFT, RIGHT, TOP, BOTTOM, TL, TR, BL, BR }
    private var dragMode = DragMode.NONE
    private var dragStartBmpX = 0f
    private var dragStartBmpY = 0f
    private var dragStartCropL = 0f
    private var dragStartCropT = 0f
    private var dragStartCropR = 0f
    private var dragStartCropB = 0f

    // How close (in bitmap fracs) you need to be to grab an edge
    private val grabSize = 0.06f

    /** Convert bitmap frac → screen pixel */
    private fun bmpToScreenX(bx: Float) = gameScreenLeft + bx * (gameScreenRight - gameScreenLeft)
    private fun bmpToScreenY(by: Float) = gameScreenTop + by * (gameScreenBottom - gameScreenTop)

    /** Convert screen pixel → bitmap frac */
    private fun screenToBmpX(sx: Float): Float {
        val gw = gameScreenRight - gameScreenLeft
        return if (gw > 0) ((sx - gameScreenLeft) / gw).coerceIn(0f, 1f) else 0f
    }
    private fun screenToBmpY(sy: Float): Float {
        val gh = gameScreenBottom - gameScreenTop
        return if (gh > 0) ((sy - gameScreenTop) / gh).coerceIn(0f, 1f) else 0f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!isVisible) return

        val w = width.toFloat()
        val h = height.toFloat()

        // Convert crop rect from bitmap fracs to screen pixels
        val left = bmpToScreenX(cropLeft)
        val top = bmpToScreenY(cropTop)
        val right = bmpToScreenX(cropRight)
        val bottom = bmpToScreenY(cropBottom)

        // Dim everything outside the crop
        paint.color = Color.argb(140, 0, 0, 0)
        paint.style = Paint.Style.FILL
        canvas.drawRect(0f, 0f, w, top, paint)
        canvas.drawRect(0f, bottom, w, h, paint)
        canvas.drawRect(0f, top, left, bottom, paint)
        canvas.drawRect(right, top, w, bottom, paint)

        // Crop rectangle border
        paint.color = Color.rgb(0, 255, 136)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        canvas.drawRect(left, top, right, bottom, paint)

        // Corner handles
        paint.style = Paint.Style.FILL
        val hs = 14f
        canvas.drawRect(left - hs, top - hs, left + hs, top + hs, paint)
        canvas.drawRect(right - hs, top - hs, right + hs, top + hs, paint)
        canvas.drawRect(left - hs, bottom - hs, left + hs, bottom + hs, paint)
        canvas.drawRect(right - hs, bottom - hs, right + hs, bottom + hs, paint)

        // Label
        paint.style = Paint.Style.FILL
        paint.textSize = 32f
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.rgb(0, 255, 136)
        val pctW = ((cropRight - cropLeft) * 100).toInt()
        val pctH = ((cropBottom - cropTop) * 100).toInt()
        canvas.drawText("${pctW}% x ${pctH}%", (left + right) / 2, top - 16, paint)

        // DONE button — center of screen
        val dp = context.resources.displayMetrics.density
        val btnW = 180 * dp
        val btnH = 50 * dp
        val btnLeft = (w - btnW) / 2
        val btnTop = (h - btnH) / 2
        paint.color = Color.argb(220, 0, 180, 100)
        canvas.drawRoundRect(RectF(btnLeft, btnTop, btnLeft + btnW, btnTop + btnH), 16f, 16f, paint)
        paint.color = Color.WHITE
        paint.textSize = 36f
        canvas.drawText("DONE", w / 2, btnTop + btnH / 2 + 12, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isVisible) return false

        val w = width.toFloat()
        val h = height.toFloat()

        // Touch in bitmap coordinates
        val bx = screenToBmpX(event.x)
        val by = screenToBmpY(event.y)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // DONE button hit test (center of screen in screen coords)
                val dp = context.resources.displayMetrics.density
                val btnW = 180 * dp
                val btnH = 50 * dp
                val btnLeft = (w - btnW) / 2
                val btnTop = (h - btnH) / 2
                if (event.x >= btnLeft && event.x <= btnLeft + btnW &&
                    event.y >= btnTop && event.y <= btnTop + btnH) {
                    onDone?.invoke()
                    return true
                }

                dragStartBmpX = bx
                dragStartBmpY = by
                dragStartCropL = cropLeft
                dragStartCropT = cropTop
                dragStartCropR = cropRight
                dragStartCropB = cropBottom
                dragMode = classifyHit(bx, by)
                return dragMode != DragMode.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragMode == DragMode.NONE) return false
                val dx = bx - dragStartBmpX
                val dy = by - dragStartBmpY
                applyDrag(dx, dy)
                onCropChanged?.invoke(cropLeft, cropTop, cropRight, cropBottom)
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

    private fun classifyHit(bx: Float, by: Float): DragMode {
        val gs = grabSize
        val nearL = Math.abs(bx - cropLeft) < gs
        val nearR = Math.abs(bx - cropRight) < gs
        val nearT = Math.abs(by - cropTop) < gs
        val nearB = Math.abs(by - cropBottom) < gs

        if (nearL && nearT) return DragMode.TL
        if (nearR && nearT) return DragMode.TR
        if (nearL && nearB) return DragMode.BL
        if (nearR && nearB) return DragMode.BR
        if (nearL && by > cropTop && by < cropBottom) return DragMode.LEFT
        if (nearR && by > cropTop && by < cropBottom) return DragMode.RIGHT
        if (nearT && bx > cropLeft && bx < cropRight) return DragMode.TOP
        if (nearB && bx > cropLeft && bx < cropRight) return DragMode.BOTTOM
        if (bx > cropLeft && bx < cropRight && by > cropTop && by < cropBottom) return DragMode.MOVE

        return DragMode.NONE
    }

    private fun applyDrag(dx: Float, dy: Float) {
        val minSize = 0.03f

        when (dragMode) {
            DragMode.MOVE -> {
                val cw = dragStartCropR - dragStartCropL
                val ch = dragStartCropB - dragStartCropT
                cropLeft = (dragStartCropL + dx).coerceIn(0f, 1f - cw)
                cropTop = (dragStartCropT + dy).coerceIn(0f, 1f - ch)
                cropRight = cropLeft + cw
                cropBottom = cropTop + ch
            }
            DragMode.LEFT -> cropLeft = (dragStartCropL + dx).coerceIn(0f, cropRight - minSize)
            DragMode.RIGHT -> cropRight = (dragStartCropR + dx).coerceIn(cropLeft + minSize, 1f)
            DragMode.TOP -> cropTop = (dragStartCropT + dy).coerceIn(0f, cropBottom - minSize)
            DragMode.BOTTOM -> cropBottom = (dragStartCropB + dy).coerceIn(cropTop + minSize, 1f)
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
}
