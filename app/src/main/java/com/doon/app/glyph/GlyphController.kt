package com.doon.app.glyph

import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphMatrixManager

/**
 * Wraps the Nothing Glyph Matrix SDK.
 * Handles init, registration, frame pushing, and teardown.
 */
class GlyphController(private val context: Context) {

    companion object {
        private const val TAG = "GlyphController"
        const val MATRIX_SIZE = 25
        const val FRAME_LENGTH = MATRIX_SIZE * MATRIX_SIZE // 625
    }

    private var manager: GlyphMatrixManager? = null
    private var connected = false
    private var onReady: (() -> Unit)? = null

    private val callback = object : GlyphMatrixManager.Callback {
        override fun onServiceConnected(name: ComponentName) {
            Log.i(TAG, "Glyph service connected")
            manager?.register(Glyph.DEVICE_23112)
            connected = true
            onReady?.invoke()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            Log.w(TAG, "Glyph service disconnected")
            connected = false
        }
    }

    fun init(onReady: () -> Unit) {
        this.onReady = onReady
        manager = GlyphMatrixManager.getInstance(context).also {
            it.init(callback)
        }
    }

    /**
     * Push a 625-element brightness array (0-255) to the rear matrix.
     * Uses the app-level API so we don't conflict with active Glyph Toys.
     */
    fun pushFrame(frame: IntArray) {
        if (!connected) return
        if (frame.size != FRAME_LENGTH) {
            Log.e(TAG, "Frame size ${frame.size} != expected $FRAME_LENGTH")
            return
        }
        try {
            manager?.setAppMatrixFrame(frame)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push frame", e)
        }
    }

    fun clear() {
        pushFrame(IntArray(FRAME_LENGTH))
    }

    fun shutdown() {
        try {
            manager?.closeAppMatrix()
            manager?.turnOff()
            manager?.unInit()
        } catch (e: Exception) {
            Log.e(TAG, "Shutdown error", e)
        }
        manager = null
        connected = false
    }

    fun isConnected(): Boolean = connected
}
