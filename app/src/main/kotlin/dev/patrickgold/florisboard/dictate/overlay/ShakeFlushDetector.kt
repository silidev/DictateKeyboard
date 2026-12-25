/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.overlay

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/**
 * Pure, testable back-and-forth wrist-flick detector on linear acceleration (m/s^2).
 *
 * Requires two acceleration peaks >= [thresholdMs2] separated by at least [minPeakGapMs] within
 * [windowMs] so a single accidental bump does not trigger, followed by a [cooldownMs] lockout.
 */
internal class ShakeDetectorCore(
    private val thresholdMs2: Float = 7.5f,
    private val windowMs: Long = 450L,
    private val minPeakGapMs: Long = 50L,
    private val cooldownMs: Long = 1500L,
) {
    private var firstPeakMs: Long = -1L
    private var cooldownUntilMs: Long = 0L

    fun onLinearAcceleration(ax: Float, ay: Float, az: Float, timestampMs: Long): Boolean {
        if (timestampMs < cooldownUntilMs) return false
        val magnitude = sqrt(ax * ax + ay * ay + az * az)
        if (magnitude < thresholdMs2) return false
        if (firstPeakMs < 0L || timestampMs - firstPeakMs > windowMs) {
            firstPeakMs = timestampMs
            return false
        }
        if (timestampMs - firstPeakMs >= minPeakGapMs) {
            firstPeakMs = -1L
            cooldownUntilMs = timestampMs + cooldownMs
            return true
        }
        return false
    }

    fun reset() {
        firstPeakMs = -1L
        cooldownUntilMs = 0L
    }
}

/**
 * Registers an accelerometer listener only while active recording is in progress and fires
 * [onShake] on a light back-and-forth wrist flick.
 */
internal class ShakeFlushDetector(
    context: Context,
    private val onShake: () -> Unit,
) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val linearSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val accelSensor = if (linearSensor == null) {
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    } else {
        null
    }
    private val core = ShakeDetectorCore()
    private val gravity = FloatArray(3)
    private var gravityInitialized = false
    private var registered = false

    fun start() {
        if (registered) return
        val sensor = linearSensor ?: accelSensor ?: return
        core.reset()
        gravityInitialized = false
        registered = sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME) == true
    }

    fun stop() {
        if (!registered) return
        sensorManager?.unregisterListener(this)
        registered = false
        core.reset()
        gravityInitialized = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values
        if (values.size < 3) return
        val ax: Float
        val ay: Float
        val az: Float
        if (event.sensor.type == Sensor.TYPE_LINEAR_ACCELERATION) {
            ax = values[0]
            ay = values[1]
            az = values[2]
        } else {
            if (!gravityInitialized) {
                gravity[0] = values[0]
                gravity[1] = values[1]
                gravity[2] = values[2]
                gravityInitialized = true
                return
            }
            gravity[0] = 0.8f * gravity[0] + 0.2f * values[0]
            gravity[1] = 0.8f * gravity[1] + 0.2f * values[1]
            gravity[2] = 0.8f * gravity[2] + 0.2f * values[2]
            ax = values[0] - gravity[0]
            ay = values[1] - gravity[1]
            az = values[2] - gravity[2]
        }
        val tsMs = event.timestamp / 1_000_000L
        if (core.onLinearAcceleration(ax, ay, az, tsMs)) {
            onShake()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
