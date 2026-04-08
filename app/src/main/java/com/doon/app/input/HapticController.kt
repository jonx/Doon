package com.doon.app.input

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Haptic feedback for blind gameplay.
 * Compensates for tiny rear display with tactile cues.
 */
class HapticController(context: Context) {

    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
        vm.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }

    fun fire() {
        tick(40)
    }

    fun use() {
        tick(25)
    }

    fun damageTaken() {
        heavyClick(80)
    }

    fun pickup() {
        tick(15)
    }

    fun menuClick() {
        tick(10)
    }

    private fun tick(durationMs: Long) {
        vibrator.vibrate(
            VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
        )
    }

    private fun heavyClick(durationMs: Long) {
        vibrator.vibrate(
            VibrationEffect.createOneShot(durationMs, 255)
        )
    }
}
