package com.doon.app.ui

import android.content.Context
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Game controls:
 * - [GamePadView]: direction pad on the left, action buttons on the right
 * - Toolbar row of normal Android buttons at top (ESC, OPTS, ROTATE, CROP, GLYPH)
 *
 * Pad LEFT/RIGHT = TURN (not strafe). That's what you expect.
 */
class ControlOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    var onButton: ((String, Boolean) -> Unit)? = null
        set(value) {
            field = value
            pad.onButton = value
        }
    private var glyphButton: Button? = null

    fun setGlyphLabel(label: String) {
        glyphButton?.text = label
    }

    private val pad = GamePadView(context)
    private val toolbar: LinearLayout

    init {
        val dp = context.resources.displayMetrics.density
        pad.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        addView(pad)

        // Toolbar: normal big Android buttons at the top
        toolbar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            }

            val btnNames = listOf("ESC", "OPTS", "ROTATE", "CROP", "GLYPH")
            val btnHeight = (48 * dp).toInt()
            val btnMargin = (4 * dp).toInt()

            for (name in btnNames) {
                val btn = Button(context).apply {
                    text = name
                    textSize = 13f
                    isAllCaps = false
                    setPadding(
                        (4 * dp).toInt(), (6 * dp).toInt(),
                        (4 * dp).toInt(), (6 * dp).toInt()
                    )
                    maxLines = 1
                    minimumHeight = btnHeight
                    minWidth = 0
                    minimumWidth = 0
                    setBackgroundColor(0x40FFFFFF.toInt())
                    setTextColor(0xDDFFFFFF.toInt())

                    // Equal shares of the row, so all five fit in portrait too.
                    val lp = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        setMargins(btnMargin, btnMargin, btnMargin, btnMargin)
                    }
                    layoutParams = lp

                    setOnClickListener { onButton?.invoke(name, true) }
                }
                if (name == "GLYPH") glyphButton = btn
                addView(btn)
            }
        }
        addView(toolbar)

        // Safe area insets
        setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val cutout = insets.getInsets(WindowInsets.Type.displayCutout())
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                val safeLeft = maxOf(cutout.left, bars.left) + (16 * dp).toInt()
                val safeRight = maxOf(cutout.right, bars.right) + (16 * dp).toInt()
                val safeBottom = maxOf(cutout.bottom, bars.bottom) + (16 * dp).toInt()
                val safeTop = maxOf(cutout.top, bars.top) + (8 * dp).toInt()

                pad.safeLeft = safeLeft.toFloat()
                pad.safeRight = safeRight.toFloat()
                pad.safeBottom = safeBottom.toFloat()
                pad.place()
                (toolbar.layoutParams as LayoutParams).setMargins(safeLeft, safeTop, safeRight, 0)
                toolbar.requestLayout()
            }
            insets
        }
    }
}
