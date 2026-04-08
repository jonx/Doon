package com.doon.app.ui

import android.content.Context
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.swordfish.radialgamepad.library.RadialGamePad
import com.swordfish.radialgamepad.library.config.ButtonConfig
import com.swordfish.radialgamepad.library.config.CrossConfig
import com.swordfish.radialgamepad.library.config.PrimaryDialConfig
import com.swordfish.radialgamepad.library.config.RadialGamePadConfig
import com.swordfish.radialgamepad.library.config.SecondaryDialConfig
import com.swordfish.radialgamepad.library.event.Event
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Game controls:
 * - Two RadialGamePad dials (D-pad left, action buttons right)
 * - Toolbar row of normal Android buttons at top (GLYPH, ROTATE, CROP, OPTS, ENTER)
 *
 * D-pad LEFT/RIGHT = TURN (not strafe). That's what you expect.
 */
class ControlOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    companion object {
        const val ID_DPAD = 100
        const val ID_FIRE = 200
        const val ID_USE = 201
        const val ID_WEAPON = 202
        const val ID_JUMP = 203
        const val ID_DUCK = 204
    }

    var onButton: ((String, Boolean) -> Unit)? = null
    private var glyphButton: Button? = null

    fun setGlyphLabel(label: String) {
        glyphButton?.text = label
    }

    // ── Left pad: D-pad for movement + turning ──────────

    private val leftPadConfig = RadialGamePadConfig(
        sockets = 12,
        primaryDial = PrimaryDialConfig.Cross(CrossConfig(id = ID_DPAD)),
        secondaryDials = emptyList()
    )

    // ── Right pad: FIRE / USE / WEAPON ──────────────────

    private val rightPadConfig = RadialGamePadConfig(
        sockets = 12,
        primaryDial = PrimaryDialConfig.PrimaryButtons(
            dials = listOf(
                ButtonConfig(id = ID_FIRE, label = "FIRE"),
                ButtonConfig(id = ID_USE, label = "USE"),
                ButtonConfig(id = ID_WEAPON, label = "WPN"),
            )
        ),
        secondaryDials = listOf(
            SecondaryDialConfig.SingleButton(
                index = 2, // top
                scale = 0.8f,
                distance = 0.1f,
                buttonConfig = ButtonConfig(id = ID_JUMP, label = "JUMP")
            ),
            SecondaryDialConfig.SingleButton(
                index = 8, // bottom
                scale = 0.8f,
                distance = 0.1f,
                buttonConfig = ButtonConfig(id = ID_DUCK, label = "DUCK")
            ),
        )
    )

    private val leftPad: RadialGamePad
    private val rightPad: RadialGamePad
    private val toolbar: LinearLayout

    init {
        val dp = context.resources.displayMetrics.density
        val padSize = (220 * dp).toInt()
        val padMargin = (12 * dp).toInt()

        // Left pad
        leftPad = RadialGamePad(leftPadConfig, 10f, context).apply {
            layoutParams = LayoutParams(padSize, padSize).apply {
                gravity = Gravity.BOTTOM or Gravity.START
                setMargins(padMargin, 0, 0, padMargin)
            }
        }
        addView(leftPad)

        // Right pad
        rightPad = RadialGamePad(rightPadConfig, 10f, context).apply {
            layoutParams = LayoutParams(padSize, padSize).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(0, 0, padMargin, padMargin)
            }
        }
        addView(rightPad)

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
                        (12 * dp).toInt(), (6 * dp).toInt(),
                        (12 * dp).toInt(), (6 * dp).toInt()
                    )
                    minimumHeight = btnHeight
                    minimumWidth = (60 * dp).toInt()
                    setBackgroundColor(0x40FFFFFF.toInt())
                    setTextColor(0xDDFFFFFF.toInt())

                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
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

                (leftPad.layoutParams as LayoutParams).setMargins(safeLeft, 0, 0, safeBottom)
                (rightPad.layoutParams as LayoutParams).setMargins(0, 0, safeRight, safeBottom)
                (toolbar.layoutParams as LayoutParams).setMargins(safeLeft, safeTop, safeRight, 0)
                leftPad.requestLayout()
                rightPad.requestLayout()
                toolbar.requestLayout()
            }
            insets
        }
    }

    fun startCollectingEvents(scope: CoroutineScope) {
        scope.launch(Dispatchers.Main) {
            leftPad.events().collect { handleEvent(it) }
        }
        scope.launch(Dispatchers.Main) {
            rightPad.events().collect { handleEvent(it) }
        }
    }

    private fun handleEvent(event: Event) {
        when (event) {
            is Event.Direction -> {
                // D-pad: UP/DOWN = move forward/back, LEFT/RIGHT = TURN
                onButton?.invoke("FWD", event.yAxis < -0.5f)
                onButton?.invoke("BACK", event.yAxis > 0.5f)
                onButton?.invoke("TURNL", event.xAxis < -0.5f)
                onButton?.invoke("TURNR", event.xAxis > 0.5f)
            }
            is Event.Button -> {
                val pressed = event.action == KeyEvent.ACTION_DOWN
                val name = when (event.id) {
                    ID_FIRE -> "FIRE"
                    ID_USE -> "USE"
                    ID_WEAPON -> "WEAPON"
                    ID_JUMP -> "JUMP"
                    ID_DUCK -> "DUCK"
                    else -> return
                }
                onButton?.invoke(name, pressed)
            }
            else -> {}
        }
    }
}
