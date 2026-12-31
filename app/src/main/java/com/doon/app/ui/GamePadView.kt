package com.doon.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/**
 * On-screen game pad drawn and handled here, with no external library.
 *
 * Left: a direction pad (up/down = move, left/right = turn).
 * Right: FIRE, USE, WPN, RUN and MAP buttons.
 *
 * Every pointer is tracked on its own, so moving and firing work together,
 * and a finger can slide from one control to the next.
 */
class GamePadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** Called with a control name and its new pressed state, only on change. */
    var onButton: ((String, Boolean) -> Unit)? = null

    /** Insets kept clear of cutouts and system bars, set by the parent. */
    var safeLeft = 0f
    var safeRight = 0f
    var safeBottom = 0f

    private class RoundButton(val name: String, val label: String, val scale: Float) {
        var cx = 0f
        var cy = 0f
        var radius = 0f
    }

    private val buttons = listOf(
        RoundButton("FIRE", "FIRE", 1.00f),
        RoundButton("USE", "USE", 0.78f),
        RoundButton("WEAPON", "WPN", 0.66f),
        RoundButton("JUMP", "RUN", 0.66f),
        RoundButton("DUCK", "MAP", 0.66f),
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var padX = 0f
    private var padY = 0f
    private var padRadius = 0f

    private val pointers = mutableMapOf<Int, Set<String>>()
    private var active = emptySet<String>()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = place()

    fun place() {
        val dp = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return
        val margin = 16 * dp
        // Both clusters fit side by side on the narrowest edge.
        val unit = minOf(110 * dp, (w - safeLeft - safeRight - 3 * margin) / 4.6f, h / 5f)

        padRadius = unit
        padX = safeLeft + margin + unit
        padY = h - safeBottom - margin - unit

        val fire = buttons[0]
        fire.radius = unit * 0.62f
        fire.cx = w - safeRight - margin - fire.radius
        fire.cy = h - safeBottom - margin - fire.radius
        // The other buttons sit on an arc around FIRE, towards the screen centre.
        val arc = unit * 1.45f
        val angles = floatArrayOf(180f, 225f, 270f)
        for (i in 1..3) {
            val b = buttons[i]
            b.radius = unit * 0.62f * b.scale
            val a = Math.toRadians(angles[i - 1].toDouble())
            b.cx = fire.cx + (arc * Math.cos(a)).toFloat()
            b.cy = fire.cy + (arc * Math.sin(a)).toFloat()
        }
        // MAP sits on a second ring, between WPN and RUN, clear of the direction pad.
        val map = buttons[4]
        map.radius = unit * 0.62f * map.scale
        val outer = Math.toRadians(247.5)
        map.cx = fire.cx + (unit * 2.35f * Math.cos(outer)).toFloat()
        map.cy = fire.cy + (unit * 2.35f * Math.sin(outer)).toFloat()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val dp = resources.displayMetrics.density
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(45, 255, 255, 255)
        canvas.drawCircle(padX, padY, padRadius, paint)

        // Direction wedges light up while held.
        val arm = padRadius * 0.62f
        val dot = padRadius * 0.24f
        for ((name, dx, dy) in listOf(
            Triple("FWD", 0f, -1f), Triple("BACK", 0f, 1f),
            Triple("TURNL", -1f, 0f), Triple("TURNR", 1f, 0f),
        )) {
            paint.color = if (name in active) Color.argb(220, 255, 68, 68) else Color.argb(110, 255, 255, 255)
            canvas.drawCircle(padX + dx * arm, padY + dy * arm, dot, paint)
        }

        paint.textAlign = Paint.Align.CENTER
        for (b in buttons) {
            val held = b.name in active
            paint.style = Paint.Style.FILL
            paint.color = if (held) Color.argb(200, 255, 68, 68) else Color.argb(60, 255, 255, 255)
            canvas.drawCircle(b.cx, b.cy, b.radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * dp
            paint.color = Color.argb(140, 255, 255, 255)
            canvas.drawCircle(b.cx, b.cy, b.radius, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(230, 255, 255, 255)
            paint.textSize = b.radius * 0.52f
            canvas.drawText(b.label, b.cx, b.cy + paint.textSize * 0.35f, paint)
        }
    }

    /** The controls under one finger. The pad reports up to two directions at once. */
    private fun controlsAt(x: Float, y: Float): Set<String> {
        val dx = x - padX
        val dy = y - padY
        val distance = hypot(dx, dy)
        if (distance <= padRadius * 1.35f) {
            if (distance < padRadius * 0.18f) return emptySet()
            val result = mutableSetOf<String>()
            val limit = distance * 0.38f // about 22°: wide diagonals, clean cardinals
            if (dy < -limit) result += "FWD"
            if (dy > limit) result += "BACK"
            if (dx < -limit) result += "TURNL"
            if (dx > limit) result += "TURNR"
            return result
        }
        // Nearest button wins, with a little slack around each circle.
        var best: RoundButton? = null
        var bestDistance = Float.MAX_VALUE
        for (b in buttons) {
            val d = hypot(x - b.cx, y - b.cy)
            if (d <= b.radius * 1.2f && d < bestDistance) {
                best = b
                bestDistance = d
            }
        }
        return best?.let { setOf(it.name) } ?: emptySet()
    }

    private fun onPad(x: Float, y: Float) =
        hypot(x - padX, y - padY) <= padRadius * 1.35f || controlsAt(x, y).isNotEmpty()

    private fun publish() {
        val now = pointers.values.flatten().toSet()
        for (name in active - now) onButton?.invoke(name, false)
        for (name in now - active) onButton?.invoke(name, true)
        active = now
        invalidate()
    }

    /** Releases everything, for when the pad is hidden while fingers are down. */
    fun releaseAll() {
        pointers.clear()
        publish()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = event.actionIndex
                val x = event.getX(i)
                val y = event.getY(i)
                // A first touch outside the controls belongs to whatever is underneath.
                if (event.actionMasked == MotionEvent.ACTION_DOWN && !onPad(x, y)) return false
                pointers[event.getPointerId(i)] = controlsAt(x, y)
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    if (id in pointers) pointers[id] = controlsAt(event.getX(i), event.getY(i))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                pointers.remove(event.getPointerId(event.actionIndex))
            }
            MotionEvent.ACTION_CANCEL -> pointers.clear()
        }
        publish()
        return true
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) releaseAll()
    }
}
