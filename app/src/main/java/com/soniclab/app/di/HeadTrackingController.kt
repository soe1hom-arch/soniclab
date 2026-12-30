/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.di

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import com.soniclab.player.AudioSpatialBridge
import com.soniclab.player.HeadTrackingStatus
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Consumes the Android TYPE_HEAD_TRACKER sensor exposed by a compatible
 * Bluetooth/USB headset. It deliberately does not fall back to the phone's
 * rotation-vector sensor: moving the phone is not the same as moving the head.
 * Sensor use is limited to the foreground activity.
 */
class HeadTrackingController(context: Context) : SensorEventListener {
    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var headTrackerSensor: Sensor? = findHeadTrackerSensor()
    private var dynamicCallbackRegistered = false
    private val dynamicSensorCallback = object : SensorManager.DynamicSensorCallback() {
        override fun onDynamicSensorConnected(sensor: Sensor) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                sensor.type == Sensor.TYPE_HEAD_TRACKER
            ) {
                headTrackerSensor = sensor
                updateAvailabilityStatus()
                syncRegistration()
            }
        }

        override fun onDynamicSensorDisconnected(sensor: Sensor) {
            if (sensor == headTrackerSensor) {
                if (registered) {
                    sensorManager.unregisterListener(this@HeadTrackingController)
                    registered = false
                }
                headTrackerSensor = findHeadTrackerSensor(excluded = sensor)
                resetPose()
                updateAvailabilityStatus()
                syncRegistration()
            }
        }
    }

    private var enabled = false
    private var resumed = false
    private var registered = false
    private var baselineYawDegrees: Float? = null
    private var smoothedRelativeYaw = 0f

    val isAvailable: Boolean get() = headTrackerSensor != null

    fun setEnabled(value: Boolean) {
        enabled = value
        resetPose()
        AudioSpatialBridge.headTrackingEnabled = value
        AudioSpatialBridge.headTrackingStatus = when {
            !value -> HeadTrackingStatus.OFF
            !isAvailable -> HeadTrackingStatus.UNAVAILABLE
            else -> HeadTrackingStatus.READY
        }
        syncRegistration()
    }

    fun recenter() {
        baselineYawDegrees = null
        smoothedRelativeYaw = 0f
        AudioSpatialBridge.headYawDegrees = 0f
        if (enabled && resumed && AudioSpatialBridge.processor.hrtf && registered) {
            AudioSpatialBridge.headTrackingStatus = HeadTrackingStatus.READY
        }
    }

    fun onResume() {
        resumed = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !dynamicCallbackRegistered) {
            sensorManager.registerDynamicSensorCallback(dynamicSensorCallback)
            dynamicCallbackRegistered = true
            headTrackerSensor = findHeadTrackerSensor()
        }
        syncRegistration()
    }

    fun onPause() {
        resumed = false
        syncRegistration()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && dynamicCallbackRegistered) {
            sensorManager.unregisterDynamicSensorCallback(dynamicSensorCallback)
            dynamicCallbackRegistered = false
        }
        resetPose()
        if (enabled && isAvailable) {
            AudioSpatialBridge.headTrackingStatus = HeadTrackingStatus.READY
        }
    }

    /** Re-evaluate sensor use after the selected spatial mode changes. */
    fun onSpatialModeChanged() = syncRegistration()

    private fun syncRegistration() {
        val hrtfSelected = AudioSpatialBridge.processor.hrtf
        val sensor = headTrackerSensor
        val shouldRegister = enabled && resumed && hrtfSelected && sensor != null
        if (shouldRegister && !registered && sensor != null) {
            registered = sensorManager.registerListener(
                this,
                sensor,
                SensorManager.SENSOR_DELAY_FASTEST
            )
            AudioSpatialBridge.headTrackingStatus = if (registered) {
                HeadTrackingStatus.READY
            } else {
                HeadTrackingStatus.UNAVAILABLE
            }
        } else if (!shouldRegister && registered) {
            sensorManager.unregisterListener(this)
            registered = false
            resetPose()
        }

        if (enabled && !isAvailable) {
            AudioSpatialBridge.headTrackingStatus = HeadTrackingStatus.UNAVAILABLE
        } else if (enabled && isAvailable && !hrtfSelected) {
            AudioSpatialBridge.headTrackingStatus = HeadTrackingStatus.READY
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!enabled || !registered || event.sensor.type != Sensor.TYPE_HEAD_TRACKER) return
        if (event.values.size < 3) return

        // Android TYPE_HEAD_TRACKER reports an axis-angle (Euler-vector):
        // vector direction = rotation axis, vector magnitude = angle in radians.
        // Convert to a unit quaternion, then extract yaw around the head's up axis.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && event.firstEventAfterDiscontinuity) {
            baselineYawDegrees = null
            smoothedRelativeYaw = 0f
            AudioSpatialBridge.headYawDegrees = 0f
        }

        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val angle = sqrt(x * x + y * y + z * z)
        if (!angle.isFinite()) return
        val halfAngle = angle * 0.5f
        val scale = if (angle > 1e-6f) sin(halfAngle) / angle else 0.5f
        val qx = x * scale
        val qy = y * scale
        val qz = z * scale
        val qw = cos(halfAngle)

        val yawRadians = atan2(
            2f * (qw * qz + qx * qy),
            1f - 2f * (qy * qy + qz * qz)
        )
        val yaw = (yawRadians * 180f / PI.toFloat())
        if (!yaw.isFinite()) return

        val baseline = baselineYawDegrees
        if (baseline == null) {
            baselineYawDegrees = yaw
            smoothedRelativeYaw = 0f
            AudioSpatialBridge.headYawDegrees = 0f
            AudioSpatialBridge.headTrackingStatus = HeadTrackingStatus.ACTIVE
            return
        }

        val rawRelative = normalizeDegrees(yaw - baseline)
        val delta = normalizeDegrees(rawRelative - smoothedRelativeYaw)
        // Smooth only the control signal; the sensor remains event-driven.
        smoothedRelativeYaw = normalizeDegrees(smoothedRelativeYaw + delta * 0.35f)
        if (kotlin.math.abs(delta) > 0.03f) {
            AudioSpatialBridge.headYawDegrees = smoothedRelativeYaw
        }
        AudioSpatialBridge.headTrackingStatus = HeadTrackingStatus.ACTIVE
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun updateAvailabilityStatus() {
        if (enabled) {
            AudioSpatialBridge.headTrackingStatus = if (isAvailable) {
                HeadTrackingStatus.READY
            } else {
                HeadTrackingStatus.UNAVAILABLE
            }
        }
    }

    private fun findHeadTrackerSensor(excluded: Sensor? = null): Sensor? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val defaultSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEAD_TRACKER)
        if (defaultSensor != null && defaultSensor != excluded) return defaultSensor
        return sensorManager.getSensorList(Sensor.TYPE_HEAD_TRACKER).firstOrNull { it != excluded }
    }

    private fun resetPose() {
        baselineYawDegrees = null
        smoothedRelativeYaw = 0f
        AudioSpatialBridge.headYawDegrees = 0f
    }

    private fun normalizeDegrees(value: Float): Float {
        var result = value % 360f
        if (result > 180f) result -= 360f
        if (result < -180f) result += 360f
        return result
    }
}
