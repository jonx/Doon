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
 * Settings panel with toggles AND sliders for render enhancements.
 */
class RenderSettingsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    sealed class Setting(val label: String, val key: String) {
        class Toggle(label: String, key: String, var enabled: Boolean) : Setting(label, key)
        class Slider(label: String, key: String, var value: Float, val min: Float, val max: Float, val format: String = "%.1f") : Setting(label, key)
    }

    val settings = listOf(
        Setting.Toggle("Contrast", "contrast", true),
        Setting.Slider("Contrast Amt", "contrast_val", 1.8f, 0.5f, 4.0f),
        Setting.Toggle("Dithering", "dithering", true),
        Setting.Slider("Dither Strength", "dither_val", 40f, 0f, 100f, "%.0f"),
        Setting.Toggle("Gamma", "gamma", true),
        Setting.Slider("Gamma Amt", "gamma_val", 0.6f, 0.2f, 2.0f),
        Setting.Toggle("Edge Sharpen", "sharpen", false),
        Setting.Toggle("Invert", "invert", false),
        Setting.Toggle("Adaptive Bright", "adaptive", false),
        Setting.Slider("Brightness", "brightness_val", -40f, -100f, 50f, "%.0f"),
        Setting.Slider("LED Power %", "led_val", 100f, 5f, 100f, "%.0f"),
    )

    /** Set a row's starting state without firing the change callbacks. */
    fun setToggle(key: String, enabled: Boolean) {
        (settings.firstOrNull { it.key == key } as? Setting.Toggle)?.enabled = enabled
        invalidate()
    }

    fun setSlider(key: String, value: Float) {
        (settings.firstOrNull { it.key == key } as? Setting.Slider)?.let { it.value = value.coerceIn(it.min, it.max) }
        invalidate()
    }

    var onToggleChanged: ((key: String, enabled: Boolean) -> Unit)? = null
    var onSliderChanged: ((key: String, value: Float) -> Unit)? = null

    private val panelLeft = 0.05f
    private val panelRight = 0.95f
    private val panelTop = 0.08f
    private val rowHeight = 0.055f

    private var draggingSlider: Int = -1 // index of slider being dragged

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        val panelBottom = panelTop + settings.size * rowHeight + 0.08f

        // Background
        paint.color = Color.argb(230, 10, 10, 10)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(
            RectF(panelLeft * w, panelTop * h, panelRight * w, panelBottom * h),
            16f, 16f, paint
        )

        // Title
        paint.color = Color.rgb(255, 140, 0)
        paint.textSize = 36f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("RENDER SETTINGS", w * 0.5f, (panelTop + 0.045f) * h, paint)

        // Settings rows
        val contentLeft = (panelLeft + 0.03f) * w
        val contentRight = (panelRight - 0.03f) * w

        for ((idx, setting) in settings.withIndex()) {
            val y = (panelTop + 0.07f + idx * rowHeight) * h

            when (setting) {
                is Setting.Toggle -> drawToggle(canvas, setting, contentLeft, contentRight, y)
                is Setting.Slider -> drawSlider(canvas, setting, contentLeft, contentRight, y)
            }
        }

        // Close button
        val closeTop = (panelBottom - 0.05f) * h
        val closeBottom = (panelBottom - 0.01f) * h
        paint.color = Color.argb(180, 60, 60, 60)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(RectF(w * 0.30f, closeTop, w * 0.70f, closeBottom), 12f, 12f, paint)
        paint.color = Color.WHITE
        paint.textSize = 30f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("CLOSE", w * 0.5f, (closeTop + closeBottom) / 2 + 10, paint)
    }

    private fun drawToggle(canvas: Canvas, toggle: Setting.Toggle, left: Float, right: Float, y: Float) {
        val boxSize = 30f
        val boxLeft = left

        // Checkbox
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = Color.rgb(180, 180, 180)
        canvas.drawRect(boxLeft, y - boxSize / 2, boxLeft + boxSize, y + boxSize / 2, paint)

        if (toggle.enabled) {
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(0, 255, 136)
            canvas.drawRect(boxLeft + 5, y - boxSize / 2 + 5, boxLeft + boxSize - 5, y + boxSize / 2 - 5, paint)
        }

        // Label
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 28f
        paint.color = if (toggle.enabled) Color.WHITE else Color.rgb(100, 100, 100)
        canvas.drawText(toggle.label, boxLeft + boxSize + 16, y + 10, paint)
    }

    private fun drawSlider(canvas: Canvas, slider: Setting.Slider, left: Float, right: Float, y: Float) {
        val labelWidth = 0.35f * (right - left)
        val sliderLeft = left + labelWidth
        val sliderRight = right - 80

        // Label
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 24f
        paint.color = Color.rgb(160, 160, 160)
        canvas.drawText(slider.label, left + 8, y + 8, paint)

        // Track
        paint.color = Color.rgb(60, 60, 60)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(RectF(sliderLeft, y - 4, sliderRight, y + 4), 4f, 4f, paint)

        // Filled portion
        val frac = (slider.value - slider.min) / (slider.max - slider.min)
        paint.color = Color.rgb(0, 200, 120)
        canvas.drawRoundRect(RectF(sliderLeft, y - 4, sliderLeft + (sliderRight - sliderLeft) * frac, y + 4), 4f, 4f, paint)

        // Thumb
        val thumbX = sliderLeft + (sliderRight - sliderLeft) * frac
        paint.color = Color.WHITE
        canvas.drawCircle(thumbX, y, 14f, paint)

        // Value text
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 22f
        paint.color = Color.rgb(200, 200, 200)
        canvas.drawText(String.format(slider.format, slider.value), sliderRight + 8, y + 8, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat()
        val h = height.toFloat()
        val fx = event.x / w
        val fy = event.y / h

        val panelBottom = panelTop + settings.size * rowHeight + 0.08f

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Close button?
                val closeTop = panelBottom - 0.05f
                val closeBottom = panelBottom - 0.01f
                if (fx in 0.30f..0.70f && fy in closeTop..closeBottom) {
                    visibility = GONE
                    return true
                }

                // Outside panel?
                if (fx < panelLeft || fx > panelRight || fy < panelTop || fy > panelBottom) {
                    visibility = GONE
                    return true
                }

                // Which row?
                val relY = fy - panelTop - 0.07f
                if (relY < 0) return true
                val rowIdx = (relY / rowHeight).toInt()
                if (rowIdx !in settings.indices) return true

                val setting = settings[rowIdx]
                if (setting is Setting.Toggle) {
                    setting.enabled = !setting.enabled
                    onToggleChanged?.invoke(setting.key, setting.enabled)
                    invalidate()
                } else if (setting is Setting.Slider) {
                    draggingSlider = rowIdx
                    updateSlider(rowIdx, event.x, w)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingSlider >= 0) {
                    updateSlider(draggingSlider, event.x, w)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingSlider = -1
            }
        }
        return true
    }

    private fun updateSlider(idx: Int, touchX: Float, viewW: Float) {
        val setting = settings[idx] as? Setting.Slider ?: return
        val contentLeft = (panelLeft + 0.03f) * viewW
        val contentRight = (panelRight - 0.03f) * viewW
        val labelWidth = 0.35f * (contentRight - contentLeft)
        val sliderLeft = contentLeft + labelWidth
        val sliderRight = contentRight - 80

        val frac = ((touchX - sliderLeft) / (sliderRight - sliderLeft)).coerceIn(0f, 1f)
        setting.value = setting.min + frac * (setting.max - setting.min)
        onSliderChanged?.invoke(setting.key, setting.value)
        invalidate()
    }
}
