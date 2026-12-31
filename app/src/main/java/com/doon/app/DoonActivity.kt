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

        // The face in the status bar, as fractions of the 320x200 frame.
        private const val FACE_LEFT = 0.45f
        private const val FACE_TOP = 0.845f
        private const val FACE_RIGHT = 0.55f
        private const val FACE_BOTTOM = 0.995f
    }

    private val doom = DoomEngine()

    private lateinit var glyph: GlyphController

    // 25 on Phone (3), 13 on Phone (4a) Pro. Without a matrix the preview stays at 25.
    private val matrixSize = GlyphController.detectMatrixSize().let { if (it == 0) 25 else it }
    private val frameLength = matrixSize * matrixSize
    private val matrixRenderer = MatrixRenderer(matrixSize)
    private val faceMatrixRenderer = MatrixRenderer(matrixSize).apply {
        // Face renderer: high contrast for the small sprite, never dithered or sharpened.
        // Its crop is set from the face rectangle on every frame.
        contrastBoost = 2.2f
        gammaCorrection = 0.5f
        enableDithering = false
        enableEdgeSharpen = false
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
    var faceCropLeft = FACE_LEFT
    var faceCropTop = FACE_TOP
    var faceCropRight = FACE_RIGHT
    var faceCropBottom = FACE_BOTTOM
    private var gameJob: Job? = null
    private var running = false

    private val heldKeys = mutableSetOf<Int>()
    private var isFiring = false
    private var currentWeapon = 0  // cycles 0-6 → KEY_1..KEY_7

    private var glyphPreviewBitmap: Bitmap? = null
    private val glyphPreviewPixels = IntArray(frameLength)
    private val rotatedGlyphFrame = IntArray(frameLength)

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
     * Rotate a matrix frame to counter the device rotation so the glyph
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

        val s = matrixSize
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


    /** Update the crop frame's game rect so it knows where the image is on screen */
    private fun updateCropFrameGameRect() {
        val viewW = rootLayout.width.toFloat()
        val viewH = rootLayout.height.toFloat()
        if (viewW == 0f || viewH == 0f) return

        val bmpAspect = 320f / 200f
        val viewAspect = viewW / viewH

        if (viewAspect > bmpAspect) {
            val gameW = viewH * bmpAspect
            val pad = (viewW - gameW) / 2f
            cropFrame.gameScreenLeft = pad
            cropFrame.gameScreenTop = 0f
            cropFrame.gameScreenRight = viewW - pad
            cropFrame.gameScreenBottom = viewH
        } else {
            val gameH = viewW / bmpAspect
            val pad = (viewH - gameH) / 2f
            cropFrame.gameScreenLeft = 0f
            cropFrame.gameScreenTop = pad
            cropFrame.gameScreenRight = viewW
            cropFrame.gameScreenBottom = viewH - pad
        }
    }

    private fun loadCropPrefs() {
        matrixRenderer.cropFracLeft = prefs.getFloat("crop_left", matrixRenderer.defaultCropLeft)
        matrixRenderer.cropFracTop = prefs.getFloat("crop_top", 0f)
        matrixRenderer.cropFracRight = prefs.getFloat("crop_right", matrixRenderer.defaultCropRight)
        matrixRenderer.cropFracBottom = prefs.getFloat("crop_bottom", MatrixRenderer.DEFAULT_CROP_BOTTOM)
        faceCropLeft = prefs.getFloat("face_left", FACE_LEFT)
        faceCropTop = prefs.getFloat("face_top", FACE_TOP)
        faceCropRight = prefs.getFloat("face_right", FACE_RIGHT)
        faceCropBottom = prefs.getFloat("face_bottom", FACE_BOTTOM)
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

        glyph = GlyphController(applicationContext)
        glyph.brightness = prefs.getFloat("led_power", 1f)
        gyro = GyroController(this)
        haptic = HapticController(this)

        glyphPreviewBitmap = Bitmap.createBitmap(matrixSize, matrixSize, Bitmap.Config.ARGB_8888)

        buildUI()
        setContentView(rootLayout)

        // The matrix is optional: the game starts whether or not the Glyph service answers.
        glyph.init()

        lifecycleScope.launch(Dispatchers.IO) {
            val ok = doom.init(applicationContext)
            withContext(Dispatchers.Main) {
                if (ok) {
                    statusText.visibility = View.GONE
                    if (resumed) startGameLoop()
                } else {
                    statusText.text = "DOOM INIT FAILED"
                }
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
                    "led_val" -> {
                        glyph.brightness = value / 100f
                        prefs.edit().putFloat("led_power", glyph.brightness).apply()
                    }
                }
            }
            // The panel starts from what the renderer uses on this matrix size.
            setToggle("contrast", matrixRenderer.enableContrast)
            setToggle("dithering", matrixRenderer.enableDithering)
            setToggle("gamma", matrixRenderer.enableGamma)
            setToggle("sharpen", matrixRenderer.enableEdgeSharpen)
            setSlider("contrast_val", matrixRenderer.contrastBoost)
            setSlider("led_val", glyph.brightness * 100f)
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

        // Glyph preview — top left under the toolbar, clear of the buttons in both orientations
        val dp = resources.displayMetrics.density
        glyphPreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xAA111111.toInt())
            layoutParams = FrameLayout.LayoutParams(
                (80 * dp).toInt(),
                (80 * dp).toInt()
            ).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
            }
            visibility = View.GONE
        }
        rootLayout.addView(glyphPreview)

        // While the settings panel is open the preview moves below it, so that the
        // effect of each setting stays visible and no label is covered.
        rootLayout.viewTreeObserver.addOnGlobalLayoutListener {
            val lp = glyphPreview.layoutParams as FrameLayout.LayoutParams
            val vertical = if (renderSettings.visibility == View.VISIBLE)
                android.view.Gravity.BOTTOM else android.view.Gravity.TOP
            val wanted = vertical or android.view.Gravity.START
            if (lp.gravity != wanted) {
                lp.gravity = wanted
                glyphPreview.layoutParams = lp
            }
        }

        // Status text — only shown during loading, hidden during gameplay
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
            // Below the toolbar row, so it never covers the GLYPH button.
            (glyphPreview.layoutParams as FrameLayout.LayoutParams)
                .setMargins(left, top + (56 * dp).toInt(), 0, bottom)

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
            val showingCrop = !cropFrame.isVisible
            cropFrame.isVisible = showingCrop
            if (showingCrop) {
                // Tell crop frame where the game image sits on screen
                updateCropFrameGameRect()

                if (glyphMode == GlyphMode.FACE) {
                    cropFrame.cropLeft = faceCropLeft
                    cropFrame.cropTop = faceCropTop
                    cropFrame.cropRight = faceCropRight
                    cropFrame.cropBottom = faceCropBottom
                    cropFrame.onCropChanged = { l, t, r, b ->
                        faceCropLeft = l; faceCropTop = t
                        faceCropRight = r; faceCropBottom = b
                    }
                } else {
                    cropFrame.cropLeft = matrixRenderer.cropFracLeft
                    cropFrame.cropTop = matrixRenderer.cropFracTop
                    cropFrame.cropRight = matrixRenderer.cropFracRight
                    cropFrame.cropBottom = matrixRenderer.cropFracBottom
                    cropFrame.onCropChanged = { l, t, r, b ->
                        matrixRenderer.cropFracLeft = l; matrixRenderer.cropFracTop = t
                        matrixRenderer.cropFracRight = r; matrixRenderer.cropFracBottom = b
                    }
                }
                cropFrame.invalidate()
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
        rootLayout.post {
            controls.requestLayout()
            controls.invalidate()
        }
    }

    private var resumed = false

    override fun onResume() {
        super.onResume()
        resumed = true
        gyro.start()
        doom.resumeAudio()
        if (doom.isInitialized()) startGameLoop()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        stopGameLoop()
        releaseHeldKeys()
        doom.pauseAudio()
        gyro.stop()
        glyph.clear()
    }

    /** A key held when the app goes to the background would stay down in the engine. */
    private fun releaseHeldKeys() {
        for (key in heldKeys.toList()) doom.keyUp(key)
        heldKeys.clear()
        isFiring = false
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
                    if (doom.stopped) {
                        // Doom quit (menu) or failed. Its C state is per process, so the
                        // app closes and the process ends: the next launch starts clean.
                        withContext(Dispatchers.Main) {
                            glyph.shutdown()
                            finishAndRemoveTask()
                        }
                        android.os.Process.killProcess(android.os.Process.myPid())
                        return@launch
                    }

                    val glyphFrame: IntArray? = when (glyphMode) {
                        GlyphMode.OFF -> null
                        GlyphMode.FACE -> {
                            // Crop the actual face sprite from the Doom framebuffer
                            faceMatrixRenderer.cropFracLeft = faceCropLeft
                            faceMatrixRenderer.cropFracTop = faceCropTop
                            faceMatrixRenderer.cropFracRight = faceCropRight
                            faceMatrixRenderer.cropFracBottom = faceCropBottom
                            faceMatrixRenderer.render(frame)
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
        bmp.setPixels(glyphPreviewPixels, 0, matrixSize, 0, 0, matrixSize, matrixSize)
        glyphPreview.setImageBitmap(bmp)
        // One LED is one hard-edged square, as on the matrix: no smoothing.
        glyphPreview.drawable?.isFilterBitmap = false
        glyphPreview.invalidate()
    }

}
