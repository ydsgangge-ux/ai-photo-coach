package com.customcamera.app.coach.sensors

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** EMA-filtered device roll from ROTATION_VECTOR, degrees, screen-relative, positive = tilted right. */
class TiltProvider(private val sensorManager: SensorManager?) : SensorEventListener {

    /** Set by the UI layer; returns Surface.ROTATION_0..270 as 0..3. */
    @Volatile
    var displayRotationProvider: () -> Int = { 0 }

    private val tracker = RollTracker()
    private val _roll = MutableStateFlow(0f)
    val roll: StateFlow<Float> = _roll.asStateFlow()

    private val _flat = MutableStateFlow(false)

    /** Pointing down or up: there is no horizon to be level with. */
    val flat: StateFlow<Boolean> = _flat.asStateFlow()

    private var registered = false

    fun start() {
        if (registered || sensorManager == null) return
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        registered = true
    }

    fun stop() {
        if (!registered) return
        sensorManager?.unregisterListener(this)
        registered = false
        tracker.reset()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        tracker.update(event.values, displayRotationProvider())
        _roll.value = tracker.roll
        _flat.value = tracker.flat
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

