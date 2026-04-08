package com.doon.app.input

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * Gyroscope-based turning + look controller.
 *
 * Yaw (horizontal rotation) = turn left/right
 * Pitch (tilt forward/back) = look up/down
 */
class GyroController(private val context: Context) : SensorEventListener {

    private var sensorManager: SensorManager? = null
    private var gyroscope: Sensor? = null

    /** Horizontal turn rate. Negative = left, positive = right. */
    var turnRate: Float = 0f; private set

    /** Vertical look rate. Negative = look up, positive = look down. */
    var pitchRate: Float = 0f; private set

    // Raw values exposed for debug display
    var debugX: Float = 0f; private set
    var debugY: Float = 0f; private set
    var debugZ: Float = 0f; private set

    var sensitivity: Float = 2.5f
    var pitchSensitivity: Float = 1.5f
    var deadZone: Float = 0.05f
    var smoothing: Float = 0.3f

    // Which axis index to use for yaw/pitch — configurable for testing
    var yawAxis: Int = 1
    var yawSign: Float = 1f
    var pitchAxis: Int = 0
    var pitchSign: Float = 1f

    fun start() {
        sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        gyroscope = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        gyroscope?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() {
        sensorManager?.unregisterListener(this)
        turnRate = 0f
        pitchRate = 0f
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GYROSCOPE) return

        debugX = event.values[0]
        debugY = event.values[1]
        debugZ = event.values[2]

        val rawYaw = event.values[yawAxis] * yawSign
        val rawPitch = event.values[pitchAxis] * pitchSign

        val filteredYaw = if (Math.abs(rawYaw) < deadZone) 0f else rawYaw * sensitivity
        val filteredPitch = if (Math.abs(rawPitch) < deadZone) 0f else rawPitch * pitchSensitivity

        turnRate = turnRate * smoothing + filteredYaw * (1f - smoothing)
        pitchRate = pitchRate * smoothing + filteredPitch * (1f - smoothing)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
