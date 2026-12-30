/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HeadTrackingStatus {
    OFF,
    READY,
    ACTIVE,
    UNAVAILABLE
}

data class SpatialState(
    val mode: Int,
    val spatial3d: Boolean,
    val spatial8d: Boolean,
    val surround: Boolean,
    val hrtf: Boolean = false,
    val hrtfStatus: HrtfStatus = HrtfStatus.OFF,
    val hrtfAzimuth: Float = 0f,
    val hrtfElevation: Float = 0f,
    val hrtfDistanceMeters: Float = 1f,
    val hrtfItdScale: Float = 1f,
    val hrtfRoomWet: Float = 0.12f,
    val hrtfRoomSize: Float = 0.5f,
    val crossfeedAmount: Float = 0f,
    val headTrackingEnabled: Boolean = false,
    val headTrackingStatus: HeadTrackingStatus = HeadTrackingStatus.OFF
) {
    val enabled: Boolean get() = spatial3d || spatial8d || surround || hrtf || crossfeedAmount > 0.001f
}

/** Single-process bridge between the UI/sensors and the playback DSP chain. */
object AudioSpatialBridge {
    val processor = SpatialAudioProcessor()

    private var trackingEnabled = false
    private var trackingStatus = HeadTrackingStatus.OFF

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        try {
            val sofaBytes = appContext.assets.open("hrtf/hrtf_48k.sofa").use { it.readBytes() }
            processor.setSofaData(sofaBytes)
            Log.i("SonicLabHRTF", "SOFA_ASSET_FOUND: hrtf/hrtf_48k.sofa (${sofaBytes.size} bytes)")
        } catch (error: Exception) {
            processor.setSofaData(null)
            Log.e("SonicLabHRTF", "SOFA_ASSET_READ_FAILED: hrtf/hrtf_48k.sofa", error)
        }
    }

    private val _state = MutableStateFlow(snapshot())
    val state = _state.asStateFlow()

    init {
        processor.onHrtfStatusChanged = { publishState() }
    }

    private fun snapshot() = SpatialState(
        mode = processor.mode,
        spatial3d = processor.spatial3d,
        spatial8d = processor.spatial8d,
        surround = processor.surround,
        hrtf = processor.hrtf,
        hrtfStatus = processor.hrtfStatus,
        hrtfAzimuth = processor.hrtfAzimuth,
        hrtfElevation = processor.hrtfElevation,
        hrtfDistanceMeters = processor.hrtfDistanceMeters,
        hrtfItdScale = processor.hrtfItdScale,
        hrtfRoomWet = processor.hrtfRoomWet,
        hrtfRoomSize = processor.hrtfRoomSize,
        crossfeedAmount = processor.crossfeedAmount,
        headTrackingEnabled = trackingEnabled,
        headTrackingStatus = trackingStatus
    )

    private fun publishState() { _state.value = snapshot() }

    var mode: Int
        get() = processor.mode
        set(value) { processor.mode = value; publishState() }

    var spatial3d: Boolean
        get() = processor.spatial3d
        set(value) { processor.spatial3d = value; processor.hrtf = false; processor.mode = SpatialAudioProcessor.MODE_CUSTOM; publishState() }

    var spatial8d: Boolean
        get() = processor.spatial8d
        set(value) { processor.spatial8d = value; processor.hrtf = false; processor.mode = SpatialAudioProcessor.MODE_CUSTOM; publishState() }

    var surround: Boolean
        get() = processor.surround
        set(value) { processor.surround = value; processor.hrtf = false; processor.mode = SpatialAudioProcessor.MODE_CUSTOM; publishState() }

    var widthStrength: Float
        get() = processor.widthStrength
        set(value) { processor.widthStrength = value.coerceIn(0f, 1f); publishState() }

    var rotationSeconds: Float
        get() = processor.rotationSeconds
        set(value) { processor.rotationSeconds = value.coerceIn(4f, 60f); publishState() }

    var panDepth: Float
        get() = processor.panDepth
        set(value) { processor.panDepth = value.coerceIn(0f, 1f); publishState() }

    var hrtfAzimuth: Float
        get() = processor.hrtfAzimuth
        set(value) { processor.hrtfAzimuth = value.coerceIn(-180f, 180f); publishState() }

    var hrtfElevation: Float
        get() = processor.hrtfElevation
        set(value) { processor.hrtfElevation = value.coerceIn(-45f, 45f); publishState() }

    var hrtfDistanceMeters: Float
        get() = processor.hrtfDistanceMeters
        set(value) { processor.hrtfDistanceMeters = value.coerceIn(0.4f, 3f); publishState() }

    var hrtfItdScale: Float
        get() = processor.hrtfItdScale
        set(value) { processor.hrtfItdScale = value.coerceIn(0.8f, 1.2f); publishState() }

    var hrtfRoomWet: Float
        get() = processor.hrtfRoomWet
        set(value) { processor.hrtfRoomWet = value.coerceIn(0f, 0.45f); publishState() }

    var hrtfRoomSize: Float
        get() = processor.hrtfRoomSize
        set(value) { processor.hrtfRoomSize = value.coerceIn(0f, 1f); publishState() }

    var crossfeedAmount: Float
        get() = processor.crossfeedAmount
        set(value) { processor.crossfeedAmount = value.coerceIn(0f, 1f); publishState() }

    var headTrackingEnabled: Boolean
        get() = trackingEnabled
        set(value) { trackingEnabled = value; if (!value) processor.headYawDegrees = 0f; publishState() }

    var headTrackingStatus: HeadTrackingStatus
        get() = trackingStatus
        set(value) { trackingStatus = value; publishState() }

    var headYawDegrees: Float
        get() = processor.headYawDegrees
        set(value) { processor.headYawDegrees = value; }
}
