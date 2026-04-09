package com.doon.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets

/**
 * Blind-play controls for FULLGLYPH mode (watching the back of the phone).
 *
 * The screen is divided into giant zones — you can't see them, you feel them:
 * - Haptic buzz on every zone entry
 * - Left half = FIRE (hold to shoot)
 * - Right half = USE/ENTER (tap to open doors / navigate menus)
 * - Bottom-left corner = WEAPON switch
 * - Bottom-right corner = ESC
 * - Top-center = GLYPH mode cycle (to exit back to normal)
 *
 * Movement is entirely gyro-driven:
 * - Tilt left/right = turn
 * - Tilt forward = walk forward
 * - Tilt backward = walk backward
 *
 * All controls are mirrored because you're holding the phone
 * with the back facing you (left hand is on the right side of screen).
 */
class BlindControlView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var onButton: ((String, Boolean) -> Unit)? = null
    var onHapticTick: (() -> Unit)? = null

    // Track which zone each pointer is in
    private val pointerZones = mutableMapOf<Int, String>()

    // Safe area
    private var safeLeft = 0f
    private var safeTop = 0f
    private var safeRight = 0f
    private var safeBottom = 0f

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cutout = insets.getInsets(WindowInsets.Type.displayCutout())
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val dp = context.resources.displayMetrics.density
            safeLeft = maxOf(cutout.left, bars.left) + 20 * dp
            safeTop = maxOf(cutout.top, bars.top) + 20 * dp
            safeRight = maxOf(cutout.right, bars.right) + 20 * dp
            safeBottom = maxOf(cutout.bottom, bars.bottom) + 20 * dp
        }
        return super.onApplyWindowInsets(insets)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val midX = w / 2f

        // Draw zone labels (subtle — you're not looking at the screen)
        paint.textAlign = Paint.Align.CENTER
        paint.style = Paint.Style.FILL

        // Left half - FIRE
        val fireActive = pointerZones.values.contains("FIRE")
        paint.color = if (fireActive) Color.argb(40, 255, 60, 60) else Color.argb(10, 255, 60, 60)
        canvas.drawRect(0f, 0f, midX, h, paint)
        paint.textSize = 48f
        paint.color = if (fireActive) Color.argb(150, 255, 60, 60) else Color.argb(30, 255, 255, 255)
        canvas.drawText("FIRE", midX / 2, h / 2, paint)

        // Right half - USE
        val useActive = pointerZones.values.contains("USE")
        paint.color = if (useActive) Color.argb(40, 80, 150, 255) else Color.argb(10, 80, 150, 255)
        canvas.drawRect(midX, 0f, w, h, paint)
        paint.color = if (useActive) Color.argb(150, 80, 150, 255) else Color.argb(30, 255, 255, 255)
        canvas.drawText("USE", midX + midX / 2, h / 2, paint)

        // Divider
        paint.color = Color.argb(40, 255, 255, 255)
        paint.strokeWidth = 2f
        canvas.drawLine(midX, 0f, midX, h, paint)

        // Corner labels
        paint.textSize = 32f
        paint.color = Color.argb(60, 255, 255, 255)
        // Bottom-left = WPN (mirrored: physically bottom-right when looking at back)
        canvas.drawText("WPN", safeLeft + 60, h - safeBottom - 20, paint)
        // Bottom-right = ESC
        canvas.drawText("ESC", w - safeRight - 60, h - safeBottom - 20, paint)

        // Top-center = EXIT MODE — big bright button so you can find it blind
        val exitW = 200 * (context.resources.displayMetrics.density)
        val exitH = 60 * (context.resources.displayMetrics.density)
        val exitLeft = (w - exitW) / 2
        val exitTop = safeTop + 10
        val exitActive = pointerZones.values.contains("GLYPH")
        paint.color = if (exitActive) Color.argb(220, 255, 60, 60) else Color.argb(150, 255, 60, 60)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(RectF(exitLeft, exitTop, exitLeft + exitW, exitTop + exitH), 20f, 20f, paint)
        paint.color = Color.WHITE
        paint.textSize = 36f
        canvas.drawText("EXIT GLYPH", w / 2, exitTop + exitH / 2 + 12, paint)

        // Gyro hint
        paint.textSize = 20f
        paint.color = Color.argb(25, 255, 255, 255)
        canvas.drawText("tilt to move", w / 2, h - safeBottom - 60, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat()
        val h = height.toFloat()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val id = event.getPointerId(idx)
                val zone = classifyZone(event.getX(idx), event.getY(idx), w, h)
                val prevZone = pointerZones[id]
                pointerZones[id] = zone
                if (zone != prevZone) {
                    prevZone?.let { onButton?.invoke(it, false) }
                    onButton?.invoke(zone, true)
                    onHapticTick?.invoke()
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    val zone = classifyZone(event.getX(i), event.getY(i), w, h)
                    val prevZone = pointerZones[id]
                    if (zone != prevZone) {
                        prevZone?.let { onButton?.invoke(it, false) }
                        pointerZones[id] = zone
                        onButton?.invoke(zone, true)
                        onHapticTick?.invoke()
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                val id = event.getPointerId(idx)
                pointerZones[id]?.let { onButton?.invoke(it, false) }
                pointerZones.remove(id)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                for ((_, zone) in pointerZones) {
                    onButton?.invoke(zone, false)
                }
                pointerZones.clear()
                invalidate()
            }
        }
        return true
    }

    /**
     * Classify touch into zone.
     * MIRRORED: when you hold the phone with back facing you,
     * your left hand is on the screen's RIGHT side.
     * So screen-left = FIRE (your right hand), screen-right = USE (your left hand).
     */
    private fun classifyZone(x: Float, y: Float, w: Float, h: Float): String {
        val cornerSize = 0.20f // fraction of screen for corner zones

        // Top center strip = EXIT GLYPH mode (generous hit zone)
        if (y < h * 0.15f && x > w * 0.15f && x < w * 0.85f) return "GLYPH"

        // Bottom-left corner = WEAPON
        if (y > h * (1 - cornerSize) && x < w * cornerSize) return "WEAPON"

        // Bottom-right corner = ESC
        if (y > h * (1 - cornerSize) && x > w * (1 - cornerSize)) return "ESC"

        // Left half = FIRE
        if (x < w / 2) return "FIRE"

        // Right half = USE
        return "USE"
    }
}
