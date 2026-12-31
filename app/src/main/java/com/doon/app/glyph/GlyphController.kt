package com.doon.app.glyph

import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphMatrixManager

/**
 * Wraps the Nothing Glyph Matrix SDK: device detection, registration,
 * frame pushing and teardown.
 *
 * Phone (3) has a 25x25 matrix, Phone (4a) Pro a 13x13 one. On any other
 * device there is no matrix: [available] is false, nothing is bound, and the
 * game simply runs on the screen.
 */
class GlyphController(private val context: Context) {

    companion object {
        private const val TAG = "GlyphController"

        /** The SDK's raw frame scale. GlyphMatrixUtils maps 0..255 grey to 0..4095. */
        const val MAX_LEVEL = 4095

        /**
         * Side of the rear matrix in LEDs: 25, 13, or 0 when the device has none.
         * Safe to call on any Android device.
         */
        fun detectMatrixSize(): Int = try {
            when (val length = Common.getDeviceMatrixLength()) {
                13, 25 -> length
                else -> 0
            }
        } catch (t: Throwable) {
            Log.w(TAG, "No Glyph Matrix on this device", t)
            0
        }
    }

    /** 25, 13 or 0. */
    val hardwareSize: Int = detectMatrixSize()
    val available: Boolean get() = hardwareSize != 0

    /** Side of the frames this controller accepts. The preview uses it even without hardware. */
    val size: Int = if (available) hardwareSize else 25
    val frameLength: Int = size * size

    /** LED brightness, 0..1. The frame's own 0..255 range is scaled by it. */
    @Volatile var brightness: Float = 1f

    private var manager: GlyphMatrixManager? = null
    @Volatile private var connected = false
    private val hardwareFrame = IntArray(frameLength)

    private val callback = object : GlyphMatrixManager.Callback {
        override fun onServiceConnected(name: ComponentName) {
            val device = if (hardwareSize == 13) Glyph.DEVICE_25111p else Glyph.DEVICE_23112
            connected = try {
                manager?.register(device) == true
            } catch (e: Exception) {
                Log.e(TAG, "Glyph registration failed", e)
                false
            }
            Log.i(TAG, "Glyph service connected, registered=$connected, matrix=${hardwareSize}x$hardwareSize")
        }

        override fun onServiceDisconnected(name: ComponentName) {
            Log.w(TAG, "Glyph service disconnected")
            connected = false
        }
    }

    /** Binds the Glyph service when the device has a matrix. Never blocks the game. */
    fun init() {
        if (!available || manager != null) return
        try {
            manager = GlyphMatrixManager.getInstance(context).also { it.init(callback) }
        } catch (e: Exception) {
            Log.e(TAG, "Glyph init failed", e)
            manager = null
        }
    }

    /**
     * Push a [frameLength]-element frame of 0..255 levels to the rear matrix.
     * Uses the app-level API so an active Glyph Toy is left alone.
     */
    fun pushFrame(frame: IntArray) {
        if (!connected || frame.size != frameLength) return
        val scale = (brightness.coerceIn(0f, 1f) * MAX_LEVEL / 255f)
        for (i in frame.indices) {
            hardwareFrame[i] = (frame[i] * scale).toInt().coerceIn(0, MAX_LEVEL)
        }
        try {
            manager?.setAppMatrixFrame(hardwareFrame)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push frame", e)
        }
    }

    /** Hands the matrix back to the system. */
    fun clear() {
        if (!connected) return
        try {
            manager?.closeAppMatrix()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to release the matrix", e)
        }
    }

    fun shutdown() {
        try {
            if (connected) manager?.closeAppMatrix()
            manager?.unInit()
        } catch (e: Exception) {
            Log.e(TAG, "Shutdown error", e)
        }
        manager = null
        connected = false
    }

    fun isConnected(): Boolean = connected
}
