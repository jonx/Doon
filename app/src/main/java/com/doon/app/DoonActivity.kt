package com.doon.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.content.pm.ActivityInfo
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.doon.app.doom.DoomEngine
import com.doon.app.doom.GlyphMode
import com.doon.app.glyph.GlyphController
import com.doon.app.input.GyroController
import com.doon.app.input.HapticController
import com.doon.app.render.MatrixRenderer
import com.doon.app.ui.BlindControlView
import com.doon.app.ui.ControlOverlay
import com.doon.app.ui.CropFrameView
import com.doon.app.ui.RenderSettingsView
import kotlinx.coroutines.*

class DoonActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "DoonActivity"
        private const val TARGET_FPS = 35
        private const val FRAME_TIME_MS = 1000L / TARGET_FPS
    }

    private val doom = DoomEngine()

    private lateinit var glyph: GlyphController
    private val matrixRenderer = MatrixRenderer()
    private val faceMatrixRenderer = MatrixRenderer().apply {
        // Face renderer: no crop (handled manually), high contrast for the small sprite
        cropFracLeft = 0f; cropFracTop = 0f; cropFracRight = 1f; cropFracBottom = 1f
        contrastBoost = 2.2f
        gammaCorrection = 0.5f
    }

    private lateinit var gyro: GyroController
    private lateinit var haptic: HapticController
    private lateinit var prefs: SharedPreferences

    private lateinit var rootLayout: FrameLayout
    private lateinit var gameView: ImageView
    private lateinit var controls: ControlOverlay
    private lateinit var cropFrame: CropFrameView
    private lateinit var glyphPreview: ImageView
    private lateinit var renderSettings: RenderSettingsView
    private lateinit var blindControls: BlindControlView
    private lateinit var statusText: TextView

    private var glyphMode = GlyphMode.OFF

    // Face capture: region of the Doom framebuffer to grab for FACE mode
    // Default: Doom status bar face location (roughly centered at x=143, y=169, ~33x31 px)
    // These are fractions of the 320x200 framebuffer
    var faceCropLeft = 0.40f    // ~128/320
    var faceCropTop = 0.82f     // ~164/200
    var faceCropRight = 0.52f   // ~166/320
    var faceCropBottom = 0.98f  // ~196/200
    private var gameJob: Job? = null
    private var running = false
    private var frameCount = 0
    private var lastFpsTime = 0L
    private var currentFps = 0

    private val heldKeys = mutableSetOf<Int>()
    private var isFiring = false
    private var currentWeapon = 0  // cycles 0-6 → KEY_1..KEY_7

    private var glyphPreviewBitmap: Bitmap? = null
    private val glyphPreviewPixels = IntArray(GlyphController.FRAME_LENGTH)
    private val rotatedGlyphFrame = IntArray(GlyphController.FRAME_LENGTH)

    /**
     * Get the current device rotation in 90° steps.
     * 0 = portrait (natural), 1 = landscape left, 2 = upside down, 3 = landscape right
     */
    private fun getDeviceRotation(): Int {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }
        return display?.rotation ?: Surface.ROTATION_0
    }

    /**
     * Rotate a 25x25 frame to counter the device rotation so the glyph
     * image stays upright on the back regardless of phone orientation.
     *
     * ROTATION_0 (portrait): no rotation needed
     * ROTATION_1 (landscape, left): rotate 90° CCW
     * ROTATION_2 (upside down): rotate 180°
     * ROTATION_3 (landscape, right): rotate 90° CW
     */
    private fun rotateGlyphFrame(src: IntArray): IntArray {
        val rot = getDeviceRotation()
        // Surface.ROTATION_0=0, _1=1, _2=2, _3=3
        if (rot == 0) return src

        val s = GlyphController.MATRIX_SIZE
        for (y in 0 until s) {
            for (x in 0 until s) {
                val srcIdx = when (rot) {
                    1 -> x * s + (s - 1 - y)              // 90° CCW (landscape left)
                    2 -> (s - 1 - y) * s + (s - 1 - x)    // 180° (upside down)
                    3 -> (s - 1 - x) * s + y               // 90° CW (landscape right)
                    else -> y * s + x
                }
                rotatedGlyphFrame[y * s + x] = src[srcIdx]
            }
        }
        return rotatedGlyphFrame
    }

    // The Doom frame (320x200) is displayed FIT_CENTER in the screen.
    // These track where the game image actually sits in screen-fraction space.
    private var gameRectLeft = 0f
    private var gameRectTop = 0f
    private var gameRectRight = 1f
    private var gameRectBottom = 1f
    private var gameRectComputed = false

    /** Convert screen-fraction coords to bitmap-fraction coords */
    private fun screenToBitmap(screenFrac: Float, axis: Char): Float {
        return when (axis) {
            'x' -> ((screenFrac - gameRectLeft) / (gameRectRight - gameRectLeft)).coerceIn(0f, 1f)
            'y' -> ((screenFrac - gameRectTop) / (gameRectBottom - gameRectTop)).coerceIn(0f, 1f)
            else -> screenFrac
        }
    }

    /** Convert bitmap-fraction coords to screen-fraction coords */
    private fun bitmapToScreen(bitmapFrac: Float, axis: Char): Float {
        return when (axis) {
            'x' -> gameRectLeft + bitmapFrac * (gameRectRight - gameRectLeft)
            'y' -> gameRectTop + bitmapFrac * (gameRectBottom - gameRectTop)
            else -> bitmapFrac
        }
    }

    private fun loadCropPrefs() {
        matrixRenderer.cropFracLeft = prefs.getFloat("crop_left", 0f)
        matrixRenderer.cropFracTop = prefs.getFloat("crop_top", 0f)
        matrixRenderer.cropFracRight = prefs.getFloat("crop_right", 1f)
        matrixRenderer.cropFracBottom = prefs.getFloat("crop_bottom", 0.80f)
        faceCropLeft = prefs.getFloat("face_left", 0.40f)
        faceCropTop = prefs.getFloat("face_top", 0.82f)
        faceCropRight = prefs.getFloat("face_right", 0.52f)
        faceCropBottom = prefs.getFloat("face_bottom", 0.98f)
    }

    private fun saveCropPrefs() {
        prefs.edit()
            .putFloat("crop_left", matrixRenderer.cropFracLeft)
            .putFloat("crop_top", matrixRenderer.cropFracTop)
            .putFloat("crop_right", matrixRenderer.cropFracRight)
            .putFloat("crop_bottom", matrixRenderer.cropFracBottom)
            .putFloat("face_left", faceCropLeft)
            .putFloat("face_top", faceCropTop)
            .putFloat("face_right", faceCropRight)
            .putFloat("face_bottom", faceCropBottom)
            .apply()
    }

    private fun computeGameRect() {
        val viewW = rootLayout.width.toFloat()
        val viewH = rootLayout.height.toFloat()
        if (viewW == 0f || viewH == 0f) return

        val bmpAspect = 320f / 200f  // Doom framebuffer aspect
        val viewAspect = viewW / viewH

        if (viewAspect > bmpAspect) {
            // View is wider than game — letterbox left/right
            val gameW = viewH * bmpAspect
            val pad = (viewW - gameW) / 2f
            gameRectLeft = pad / viewW
            gameRectRight = 1f - pad / viewW
            gameRectTop = 0f
            gameRectBottom = 1f
        } else {
            // View is taller than game — letterbox top/bottom
            val gameH = viewW / bmpAspect
            val pad = (viewH - gameH) / 2f
            gameRectLeft = 0f
            gameRectRight = 1f
            gameRectTop = pad / viewH
            gameRectBottom = 1f - pad / viewH
        }
        gameRectComputed = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        )

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        prefs = getSharedPreferences("doon", MODE_PRIVATE)
        loadCropPrefs()

        buildUI()
        setContentView(rootLayout)

        // Compute game rect after layout is ready
        rootLayout.viewTreeObserver.addOnGlobalLayoutListener {
            if (!gameRectComputed) computeGameRect()
        }

        glyph = GlyphController(applicationContext)
        gyro = GyroController(this)
        haptic = HapticController(this)

        glyphPreviewBitmap = Bitmap.createBitmap(
            GlyphController.MATRIX_SIZE, GlyphController.MATRIX_SIZE,
            Bitmap.Config.ARGB_8888
        )

        CoroutineScope(Dispatchers.IO).launch {
            val ok = doom.init(this@DoonActivity)
            if (ok) {
                withContext(Dispatchers.Main) { statusText.text = "DOOM READY" }
                glyph.init {
                    runOnUiThread { startGameLoop() }
                }
            } else {
                withContext(Dispatchers.Main) { statusText.text = "DOOM INIT FAILED" }
            }
        }
    }

    private fun buildUI() {
        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            keepScreenOn = true
        }

        // Game view
        gameView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootLayout.addView(gameView)

        // Control overlay (on top of game view)
        controls = ControlOverlay(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            onButton = { name, pressed -> handleButton(name, pressed) }
        }
        rootLayout.addView(controls)
        controls.startCollectingEvents(lifecycleScope)

        // Crop frame overlay — drag to select what region goes to glyph
        cropFrame = CropFrameView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            isVisible = false
            onDone = {
                cropFrame.isVisible = false
                controls.visibility = View.VISIBLE
                saveCropPrefs()
            }
        }
        rootLayout.addView(cropFrame)

        // Render settings panel
        renderSettings = RenderSettingsView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
            onToggleChanged = { key, enabled ->
                when (key) {
                    "contrast" -> matrixRenderer.enableContrast = enabled
                    "dithering" -> matrixRenderer.enableDithering = enabled
                    "gamma" -> matrixRenderer.enableGamma = enabled
                    "sharpen" -> matrixRenderer.enableEdgeSharpen = enabled
                    "invert" -> matrixRenderer.enableInvert = enabled
                    "adaptive" -> matrixRenderer.enableAdaptiveBrightness = enabled
                }
            }
            onSliderChanged = { key, value ->
                when (key) {
                    "contrast_val" -> matrixRenderer.contrastBoost = value
                    "dither_val" -> matrixRenderer.ditherStrength = value
                    "gamma_val" -> matrixRenderer.gammaCorrection = value
                    "brightness_val" -> matrixRenderer.brightnessOffset = value
                }
            }
        }
        rootLayout.addView(renderSettings)

        // Blind controls for FULLGLYPH mode (playing on the back)
        blindControls = BlindControlView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
            onButton = { name, pressed -> handleButton(name, pressed) }
            onHapticTick = { haptic.menuClick() }
        }
        rootLayout.addView(blindControls)

        // Glyph preview — top right
        glyphPreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFF111111.toInt())
            layoutParams = FrameLayout.LayoutParams(
                (60 * resources.displayMetrics.density).toInt(),
                (60 * resources.displayMetrics.density).toInt()
            ).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.END
            }
            visibility = View.GONE
        }
        rootLayout.addView(glyphPreview)

        // Status bar — inset-aware
        statusText = TextView(this).apply {
            textSize = 22f
            setTextColor(0xFFFF4444.toInt())
            text = "LOADING DOOM..."
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = android.view.Gravity.BOTTOM
            }
        }
        rootLayout.addView(statusText)

        // Apply window insets to text views so they stay inside the safe area
        rootLayout.setOnApplyWindowInsetsListener { _, insets ->
            val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(android.view.WindowInsets.Type.displayCutout())
            } else null
            val bars = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(android.view.WindowInsets.Type.systemBars())
            } else null

            val dp = resources.displayMetrics.density
            val pad = (24 * dp).toInt() // rounded corner padding

            val top = maxOf(cutout?.top ?: 0, bars?.top ?: 0) + pad
            val bottom = maxOf(cutout?.bottom ?: 0, bars?.bottom ?: 0) + pad
            val left = maxOf(cutout?.left ?: 0, bars?.left ?: 0) + pad
            val right = maxOf(cutout?.right ?: 0, bars?.right ?: 0) + pad

            (statusText.layoutParams as FrameLayout.LayoutParams).setMargins(left, 0, right, bottom)
            (glyphPreview.layoutParams as FrameLayout.LayoutParams).setMargins(0, top, right, 0)

            statusText.requestLayout()
            glyphPreview.requestLayout()

            insets
        }
    }

    private fun handleButton(name: String, pressed: Boolean) {
        val key = when (name) {
            "FWD"    -> DoomEngine.KEY_UP
            "BACK"   -> DoomEngine.KEY_DOWN
            "LEFT"   -> DoomEngine.KEY_STRAFE_L
            "RIGHT"  -> DoomEngine.KEY_STRAFE_R
            "TURNL"  -> DoomEngine.KEY_LEFT
            "TURNR"  -> DoomEngine.KEY_RIGHT
            "FIRE"   -> DoomEngine.KEY_FIRE
            "USE"    -> DoomEngine.KEY_USE
            "JUMP"   -> DoomEngine.KEY_SHIFT  // no jump in classic Doom, mapped to RUN
            "DUCK"   -> DoomEngine.KEY_TAB   // no duck in classic Doom, mapped to MAP
            "ENTER"  -> DoomEngine.KEY_ENTER
            "WEAPON" -> null // handled separately
            "GLYPH"  -> null // handled separately
            else     -> null
        }

        if (name == "GLYPH" && pressed) {
            cycleGlyphMode()
            return
        }

        // Cycle orientation: landscape → portrait → auto
        if (name == "ROTATE" && pressed) {
            requestedOrientation = when (requestedOrientation) {
                ActivityInfo.SCREEN_ORIENTATION_FULL_USER -> {
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                }
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE -> {
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                else -> {
                    ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                }
            }
            gameRectComputed = false
            haptic.menuClick()
            return
        }

        // Show render settings
        if (name == "OPTS" && pressed) {
            renderSettings.visibility = if (renderSettings.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            haptic.menuClick()
            return
        }

        // Toggle crop frame visibility
        if (name == "CROP" && pressed) {
            if (!gameRectComputed) computeGameRect()

            val showingCrop = !cropFrame.isVisible
            cropFrame.isVisible = showingCrop
            if (showingCrop) {
                if (glyphMode == GlyphMode.FACE) {
                    // Show current face crop in screen coords
                    cropFrame.cropLeft = bitmapToScreen(faceCropLeft, 'x')
                    cropFrame.cropTop = bitmapToScreen(faceCropTop, 'y')
                    cropFrame.cropRight = bitmapToScreen(faceCropRight, 'x')
                    cropFrame.cropBottom = bitmapToScreen(faceCropBottom, 'y')
                    cropFrame.onCropChanged = { l, t, r, b ->
                        faceCropLeft = screenToBitmap(l, 'x')
                        faceCropTop = screenToBitmap(t, 'y')
                        faceCropRight = screenToBitmap(r, 'x')
                        faceCropBottom = screenToBitmap(b, 'y')
                    }
                } else {
                    // Show current viewport crop in screen coords
                    cropFrame.cropLeft = bitmapToScreen(matrixRenderer.cropFracLeft, 'x')
                    cropFrame.cropTop = bitmapToScreen(matrixRenderer.cropFracTop, 'y')
                    cropFrame.cropRight = bitmapToScreen(matrixRenderer.cropFracRight, 'x')
                    cropFrame.cropBottom = bitmapToScreen(matrixRenderer.cropFracBottom, 'y')
                    cropFrame.onCropChanged = { l, t, r, b ->
                        matrixRenderer.cropFracLeft = screenToBitmap(l, 'x')
                        matrixRenderer.cropFracTop = screenToBitmap(t, 'y')
                        matrixRenderer.cropFracRight = screenToBitmap(r, 'x')
                        matrixRenderer.cropFracBottom = screenToBitmap(b, 'y')
                    }
                }
            }
            controls.visibility = if (showingCrop) View.GONE else View.VISIBLE
            haptic.menuClick()
            return
        }

        if (name == "WEAPON" && pressed) {
            currentWeapon = (currentWeapon + 1) % 7
            val key = DoomEngine.KEY_1 + currentWeapon
            doom.keyDown(key)
            doom.keyUp(key)
            haptic.menuClick()
            return
        }

        if (name == "ESC" && pressed) {
            doom.keyDown(DoomEngine.KEY_ESCAPE)
            doom.keyUp(DoomEngine.KEY_ESCAPE)
            haptic.menuClick()
            return
        }

        if (name == "FIRE") {
            isFiring = pressed
            if (pressed) haptic.fire()
        }
        if (name == "USE") {
            // USE also sends ENTER so it works in menus too
            if (pressed) {
                doom.keyDown(DoomEngine.KEY_ENTER)
                haptic.use()
            } else {
                doom.keyUp(DoomEngine.KEY_ENTER)
            }
        }

        if (key != null) {
            if (pressed) {
                heldKeys.add(key)
                doom.keyDown(key)
            } else {
                heldKeys.remove(key)
                doom.keyUp(key)
            }
        }
    }

    private fun cycleGlyphMode() {
        glyphMode = when (glyphMode) {
            GlyphMode.OFF -> GlyphMode.FACE
            GlyphMode.FACE -> GlyphMode.MAP
            GlyphMode.MAP -> GlyphMode.FULLGLYPH
            GlyphMode.FULLGLYPH -> GlyphMode.OFF
        }
        controls.setGlyphLabel(glyphMode.name)
        glyphPreview.visibility = if (glyphMode == GlyphMode.OFF) View.GONE else View.VISIBLE
        haptic.menuClick()
        if (glyphMode == GlyphMode.OFF) glyph.clear()

        // FULLGLYPH: hide game view + normal controls, show blind controls
        val isFullGlyph = glyphMode == GlyphMode.FULLGLYPH
        gameView.visibility = if (isFullGlyph) View.GONE else View.VISIBLE
        controls.visibility = if (isFullGlyph) View.GONE else View.VISIBLE
        blindControls.visibility = if (isFullGlyph) View.VISIBLE else View.GONE
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        gameRectComputed = false
        rootLayout.post {
            computeGameRect()
            // Force controls to re-layout for new orientation
            controls.requestLayout()
            controls.invalidate()
        }
    }

    override fun onResume() {
        super.onResume()
        gyro.start()
        if (doom.isInitialized() && glyph.isConnected()) startGameLoop()
    }

    override fun onPause() {
        super.onPause()
        stopGameLoop()
        gyro.stop()
        glyph.clear()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopGameLoop()
        doom.shutdown()
        glyph.shutdown()
        glyphPreviewBitmap?.recycle()
    }

    private fun startGameLoop() {
        if (running) return
        running = true
        lastFpsTime = System.currentTimeMillis()
        frameCount = 0

        gameJob = CoroutineScope(Dispatchers.Default).launch {
            while (running && isActive) {
                val frameStart = System.currentTimeMillis()

                try {
                    // Gyro turning → mouse movement
                    val turnDelta = (gyro.turnRate * 5).toInt()
                    if (turnDelta != 0) doom.mouseMove(turnDelta, 0)

                    // In FULLGLYPH mode: gyro pitch controls forward/backward movement
                    if (glyphMode == GlyphMode.FULLGLYPH) {
                        val pitch = gyro.pitchRate
                        val threshold = 0.8f
                        // Tilt forward = walk forward, tilt back = walk backward
                        if (pitch < -threshold && DoomEngine.KEY_UP !in heldKeys) {
                            heldKeys.add(DoomEngine.KEY_UP)
                            doom.keyDown(DoomEngine.KEY_UP)
                        } else if (pitch >= -threshold && DoomEngine.KEY_UP in heldKeys) {
                            heldKeys.remove(DoomEngine.KEY_UP)
                            doom.keyUp(DoomEngine.KEY_UP)
                        }
                        if (pitch > threshold && DoomEngine.KEY_DOWN !in heldKeys) {
                            heldKeys.add(DoomEngine.KEY_DOWN)
                            doom.keyDown(DoomEngine.KEY_DOWN)
                        } else if (pitch <= threshold && DoomEngine.KEY_DOWN in heldKeys) {
                            heldKeys.remove(DoomEngine.KEY_DOWN)
                            doom.keyUp(DoomEngine.KEY_DOWN)
                        }
                    }

                    val frame = doom.tick()
                    val state = doom.getGameState()

                    val glyphFrame: IntArray? = when (glyphMode) {
                        GlyphMode.OFF -> null
                        GlyphMode.FACE -> {
                            // Crop the actual face sprite from the Doom framebuffer
                            val fw = frame.width
                            val fh = frame.height
                            val fl = (fw * faceCropLeft).toInt().coerceIn(0, fw - 1)
                            val ft = (fh * faceCropTop).toInt().coerceIn(0, fh - 1)
                            val fr = (fw * faceCropRight).toInt().coerceIn(fl + 1, fw)
                            val fb = (fh * faceCropBottom).toInt().coerceIn(ft + 1, fh)
                            val faceBitmap = Bitmap.createBitmap(frame, fl, ft, fr - fl, fb - ft)
                            faceMatrixRenderer.render(faceBitmap)
                        }
                        GlyphMode.MAP -> matrixRenderer.render(frame)
                        GlyphMode.FULLGLYPH -> matrixRenderer.render(frame)
                    }

                    glyphFrame?.let {
                        glyph.pushFrame(rotateGlyphFrame(it))
                    }

                    withContext(Dispatchers.Main) {
                        if (glyphMode != GlyphMode.FULLGLYPH) {
                            gameView.setImageBitmap(frame)
                            gameView.invalidate()
                        }
                        if (glyphFrame != null) updateGlyphPreview(glyphFrame)
                        updateStatus(state)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Frame error", e)
                }

                val elapsed = System.currentTimeMillis() - frameStart
                val sleepTime = FRAME_TIME_MS - elapsed
                if (sleepTime > 0) delay(sleepTime)
            }
        }
    }

    private fun stopGameLoop() {
        running = false
        gameJob?.cancel()
        gameJob = null
    }

    private fun updateGlyphPreview(frame: IntArray) {
        val bmp = glyphPreviewBitmap ?: return
        for (i in frame.indices) {
            val v = frame[i]
            glyphPreviewPixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        bmp.setPixels(glyphPreviewPixels, 0, GlyphController.MATRIX_SIZE, 0, 0,
            GlyphController.MATRIX_SIZE, GlyphController.MATRIX_SIZE)
        glyphPreview.setImageBitmap(bmp)
        glyphPreview.invalidate()
    }

    private fun updateStatus(state: DoomEngine.GameState) {
        frameCount++
        val now = System.currentTimeMillis()
        if (now - lastFpsTime >= 1000) {
            currentFps = (frameCount * 1000f / (now - lastFpsTime)).toInt()
            frameCount = 0
            lastFpsTime = now
        }
        statusText.text = "HP:${state.health}  ARM:${state.armor}  AMMO:${state.ammo}  " +
            "E${state.episode}M${state.map}  ${currentFps}FPS"
    }
}
