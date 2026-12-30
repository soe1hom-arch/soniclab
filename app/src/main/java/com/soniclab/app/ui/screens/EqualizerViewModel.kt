/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.soniclab.app.di.AppContainer
import com.soniclab.core.model.Preset
import com.soniclab.core.model.UserPreset
import com.soniclab.player.AudioBalanceBridge
import com.soniclab.player.AudioBypassBridge
import com.soniclab.player.AudioGainBridge
import com.soniclab.player.AudioHeadroomBridge
import com.soniclab.player.AudioLimiterBridge
import com.soniclab.player.AudioReverbBridge
import com.soniclab.player.AudioSpatialBridge
import com.soniclab.player.AudioToneBridge
import com.soniclab.player.HrtfStatus
import com.soniclab.player.SpatialAudioProcessor
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs

class EqualizerViewModel(private val container: AppContainer) : ViewModel() {

    val bandGains = container.audioEffects.bandGains
    val activePreset = container.audioEffects.activePreset
    val bassStrength = container.audioEffects.bassStrength
    val presets: List<Preset> = Preset.presets
    val headroomDb = container.settingsRepository.headroomDb
    val headroomEnabled = container.settingsRepository.headroomEnabled
    val effectsEnabled = container.settingsRepository.effectsEnabled
    val loudnessMatchEnabled = container.settingsRepository.loudnessMatchEnabled
    val userPresets = container.settingsRepository.userPresets

    var effectsBypassActive by mutableStateOf(AudioBypassBridge.abBypass)
        private set
    var outputPeakDb by mutableFloatStateOf(AudioLimiterBridge.outputPeakDb)
        private set
    var gainReductionDb by mutableFloatStateOf(AudioLimiterBridge.gainReductionDb)
        private set

    init {
        viewModelScope.launch {
            while (isActive) {
                outputPeakDb = AudioLimiterBridge.outputPeakDb
                gainReductionDb = AudioLimiterBridge.gainReductionDb
                delay(100)
            }
        }
    }

    fun setEffectsBypassed(enabled: Boolean) {
        effectsBypassActive = enabled
        AudioBypassBridge.abBypass = enabled
    }

    fun setEffectsEnabled(enabled: Boolean) {
        AudioBypassBridge.masterEffectsEnabled = enabled
        container.appScope.launch { container.settingsRepository.setEffectsEnabled(enabled) }
    }

    fun setLoudnessMatchEnabled(enabled: Boolean) {
        AudioGainBridge.loudnessMatchEnabled = enabled
        AudioHeadroomBridge.headroomDb = AudioHeadroomBridge.headroomDb
        container.appScope.launch { container.settingsRepository.setLoudnessMatchEnabled(enabled) }
    }

    fun setHeadroom(value: Float) {
        val db = value.coerceIn(-3f, 0f)
        AudioHeadroomBridge.headroomDb = db
        container.appScope.launch { container.settingsRepository.setHeadroomDb(db) }
    }

    fun setHeadroomEnabled(enabled: Boolean) {
        AudioHeadroomBridge.enabled = enabled
        container.appScope.launch { container.settingsRepository.setHeadroomEnabled(enabled) }
    }

    var balance by mutableFloatStateOf(AudioBalanceBridge.balance)
        private set

    var spatialMode by mutableIntStateOf(AudioSpatialBridge.mode)
        private set
    var spatial3d by mutableStateOf(AudioSpatialBridge.spatial3d)
        private set
    var spatial8d by mutableStateOf(AudioSpatialBridge.spatial8d)
        private set
    var surround by mutableStateOf(AudioSpatialBridge.surround)
        private set
    var spatialWidth by mutableFloatStateOf(AudioSpatialBridge.widthStrength)
        private set
    var rotationSeconds by mutableFloatStateOf(AudioSpatialBridge.rotationSeconds)
        private set
    var panDepth by mutableFloatStateOf(AudioSpatialBridge.panDepth)
        private set
    var hrtfStatus by mutableStateOf(AudioSpatialBridge.processor.hrtfStatus)
        private set
    var hrtfAzimuth by mutableFloatStateOf(AudioSpatialBridge.hrtfAzimuth)
        private set
    var hrtfElevation by mutableFloatStateOf(AudioSpatialBridge.hrtfElevation)
        private set
    var hrtfDistanceMeters by mutableFloatStateOf(AudioSpatialBridge.hrtfDistanceMeters)
        private set
    var hrtfItdScale by mutableFloatStateOf(AudioSpatialBridge.hrtfItdScale)
        private set
    var hrtfRoomWet by mutableFloatStateOf(AudioSpatialBridge.hrtfRoomWet)
        private set
    var hrtfRoomSize by mutableFloatStateOf(AudioSpatialBridge.hrtfRoomSize)
        private set
    var crossfeedAmount by mutableFloatStateOf(AudioSpatialBridge.crossfeedAmount)
        private set
    var headTrackingEnabled by mutableStateOf(AudioSpatialBridge.headTrackingEnabled)
        private set
    var headTrackingStatus by mutableStateOf(AudioSpatialBridge.headTrackingStatus)
        private set

    init {
        viewModelScope.launch {
            AudioSpatialBridge.state.collect { state ->
                spatialMode = state.mode
                spatial3d = state.spatial3d
                spatial8d = state.spatial8d
                surround = state.surround
                hrtfStatus = state.hrtfStatus
                hrtfAzimuth = state.hrtfAzimuth
                hrtfElevation = state.hrtfElevation
                hrtfDistanceMeters = state.hrtfDistanceMeters
                hrtfItdScale = state.hrtfItdScale
                hrtfRoomWet = state.hrtfRoomWet
                hrtfRoomSize = state.hrtfRoomSize
                crossfeedAmount = state.crossfeedAmount
                headTrackingEnabled = state.headTrackingEnabled
                headTrackingStatus = state.headTrackingStatus
            }
        }
    }

    // ---- Penyimpanan EQ (atomik, tidak terikat umur ViewModel) ----

    private var eqPersistJob: Job? = null
    private var pendingBass: Int? = null

    /** Menyimpan band + bass + id "none" dalam satu transaksi setelah gerakan berhenti. */
    private fun persistCustomEqDebounced() {
        eqPersistJob?.cancel()
        eqPersistJob = container.appScope.launch {
            delay(250)
            val gains = container.audioEffects.bandGains.value
                .mapIndexed { index, gain -> index to gain }
                .toMap()
            val bass = pendingBass ?: bassStrength.value.toInt()
            pendingBass = null
            container.settingsRepository.setEqState("none", gains, bass)
        }
    }

    fun applyPreset(preset: Preset) {
        container.audioEffects.applyPreset(preset)
        eqPersistJob?.cancel()
        val gains = container.audioEffects.bandGains.value
            .mapIndexed { index, gain -> index to gain }
            .toMap()
        val bass = bassStrength.value.toInt()
        container.appScope.launch {
            container.settingsRepository.setEqState(preset.id, gains, bass)
        }
    }

    fun saveCurrentPreset(name: String) {
        val cleanName = name.trim().replace("|", " ").replace(System.lineSeparator(), " ")
        if (cleanName.isBlank()) return
        val preset = UserPreset(
            id = "user_" + System.currentTimeMillis().toString(),
            name = cleanName,
            bandGainsMb = container.audioEffects.bandGains.value.mapIndexed { index, gain -> index to gain }.toMap(),
            bassStrength = bassStrength.value,
            balance = balance,
            trebleDb = trebleDb,
            spatialMode = spatialMode,
            spatial3d = spatial3d,
            spatial8d = spatial8d,
            surround = surround,
            spatialWidth = spatialWidth,
            rotationSeconds = rotationSeconds,
            panDepth = panDepth,
            reverbWet = reverbWet,
            reverbRoom = reverbRoom,
            pitchSemitones = playbackPitch,
            headroomDb = AudioHeadroomBridge.headroomDb
        )
        container.appScope.launch { container.settingsRepository.saveUserPreset(preset) }
    }

    fun applyUserPreset(preset: UserPreset) {
        eqPersistJob?.cancel()
        container.audioEffects.restoreCustom(preset.bandGainsMb, preset.bassStrength.toShort(), 0)
        AudioGainBridge.baseGainDb = 0f
        balance = preset.balance.coerceIn(-1f, 1f)
        AudioBalanceBridge.balance = balance
        trebleDb = preset.trebleDb.coerceIn(-6f, 6f)
        AudioToneBridge.trebleDb = trebleDb
        AudioSpatialBridge.mode = preset.spatialMode
        if (preset.spatialMode == SpatialAudioProcessor.MODE_CUSTOM) {
            AudioSpatialBridge.spatial3d = preset.spatial3d
            AudioSpatialBridge.spatial8d = preset.spatial8d
            AudioSpatialBridge.surround = preset.surround
        }
        spatialMode = AudioSpatialBridge.mode
        spatial3d = AudioSpatialBridge.spatial3d
        spatial8d = AudioSpatialBridge.spatial8d
        surround = AudioSpatialBridge.surround
        spatialWidth = preset.spatialWidth.coerceIn(0f, 1f)
        rotationSeconds = preset.rotationSeconds.coerceIn(4f, 60f)
        panDepth = preset.panDepth.coerceIn(0f, 1f)
        AudioSpatialBridge.widthStrength = spatialWidth
        AudioSpatialBridge.rotationSeconds = rotationSeconds
        AudioSpatialBridge.panDepth = panDepth
        reverbWet = preset.reverbWet.coerceIn(0f, 1f)
        reverbRoom = preset.reverbRoom.coerceIn(0f, 1f)
        AudioReverbBridge.wetMix = reverbWet
        AudioReverbBridge.roomSize = reverbRoom
        reverbEnabled = reverbWet > 0f
        if (reverbWet > 0f) lastReverbWet = reverbWet
        AudioHeadroomBridge.headroomDb = preset.headroomDb
        container.playerController.setPitchSemitones(preset.pitchSemitones)
        container.appScope.launch {
            container.settingsRepository.setEqState("none", preset.bandGainsMb, preset.bassStrength)
            container.settingsRepository.setBalance(balance)
            container.settingsRepository.setTrebleDb(trebleDb)
            container.settingsRepository.setSpatial(
                AudioSpatialBridge.mode, spatial3d, spatial8d, surround
            )
            container.settingsRepository.setSpatialWidth(spatialWidth)
            container.settingsRepository.setRotationSeconds(rotationSeconds)
            container.settingsRepository.setPanDepth(panDepth)
            container.settingsRepository.setReverb(reverbWet, reverbRoom)
            container.settingsRepository.setPitchSemitones(preset.pitchSemitones)
            container.settingsRepository.setHeadroomDb(preset.headroomDb)
        }
    }

    fun deleteUserPreset(id: String) {
        container.appScope.launch { container.settingsRepository.deleteUserPreset(id) }
    }

    fun setBandGain(band: Int, gainMb: Int) {
        container.audioEffects.setBandGain(band, gainMb)
        persistCustomEqDebounced()
    }

    fun setBass(value: Int) {
        val clamped = value.coerceIn(0, 1000)
        container.audioEffects.setBassStrength(clamped.toShort())
        pendingBass = clamped
        persistCustomEqDebounced()
    }

    fun updateBalance(value: Float) {
        balance = value.coerceIn(-1f, 1f)
        AudioBalanceBridge.balance = balance
        container.appScope.launch { container.settingsRepository.setBalance(balance) }
    }

    fun selectSpatialMode(mode: Int) {
        spatialMode = mode
        AudioSpatialBridge.mode = mode
        container.headTrackingController.onSpatialModeChanged()
        spatial3d = AudioSpatialBridge.spatial3d
        spatial8d = AudioSpatialBridge.spatial8d
        surround = AudioSpatialBridge.surround
        persistSpatial()
    }

    fun set3dEnabled(enabled: Boolean) {
        AudioSpatialBridge.spatial3d = enabled
        container.headTrackingController.onSpatialModeChanged()
        syncSpatialState()
        persistSpatial()
    }

    fun set8dEnabled(enabled: Boolean) {
        AudioSpatialBridge.spatial8d = enabled
        container.headTrackingController.onSpatialModeChanged()
        syncSpatialState()
        persistSpatial()
    }

    fun setSurroundEnabled(enabled: Boolean) {
        AudioSpatialBridge.surround = enabled
        container.headTrackingController.onSpatialModeChanged()
        syncSpatialState()
        persistSpatial()
    }

    fun updateSpatialWidth(value: Float) {
        spatialWidth = value.coerceIn(0f, 1f)
        AudioSpatialBridge.widthStrength = spatialWidth
        container.appScope.launch { container.settingsRepository.setSpatialWidth(spatialWidth) }
    }

    fun updateRotationSeconds(value: Float) {
        rotationSeconds = value.coerceIn(4f, 60f)
        AudioSpatialBridge.rotationSeconds = rotationSeconds
        container.appScope.launch { container.settingsRepository.setRotationSeconds(rotationSeconds) }
    }

    fun updatePanDepth(value: Float) {
        panDepth = value.coerceIn(0f, 1f)
        AudioSpatialBridge.panDepth = panDepth
        container.appScope.launch { container.settingsRepository.setPanDepth(panDepth) }
    }

    fun updateHrtfAzimuth(value: Float) {
        AudioSpatialBridge.hrtfAzimuth = value
        hrtfAzimuth = AudioSpatialBridge.hrtfAzimuth
        persistSpatialUltra()
    }

    fun updateHrtfElevation(value: Float) {
        AudioSpatialBridge.hrtfElevation = value
        hrtfElevation = AudioSpatialBridge.hrtfElevation
        persistSpatialUltra()
    }

    fun updateHrtfDistance(value: Float) {
        AudioSpatialBridge.hrtfDistanceMeters = value
        hrtfDistanceMeters = AudioSpatialBridge.hrtfDistanceMeters
        persistSpatialUltra()
    }

    fun updateHrtfHeadWidth(value: Float) {
        AudioSpatialBridge.hrtfItdScale = value
        hrtfItdScale = AudioSpatialBridge.hrtfItdScale
        persistSpatialUltra()
    }

    fun updateSpatialRoomWet(value: Float) {
        AudioSpatialBridge.hrtfRoomWet = value
        hrtfRoomWet = AudioSpatialBridge.hrtfRoomWet
        persistSpatialUltra()
    }

    fun updateSpatialRoomSize(value: Float) {
        AudioSpatialBridge.hrtfRoomSize = value
        hrtfRoomSize = AudioSpatialBridge.hrtfRoomSize
        persistSpatialUltra()
    }

    fun updateCrossfeed(value: Float) {
        AudioSpatialBridge.crossfeedAmount = value
        crossfeedAmount = AudioSpatialBridge.crossfeedAmount
        persistSpatialUltra()
    }

    fun updateHeadTrackingEnabled(enabled: Boolean) {
        container.headTrackingController.setEnabled(enabled)
        headTrackingEnabled = AudioSpatialBridge.headTrackingEnabled
        headTrackingStatus = AudioSpatialBridge.headTrackingStatus
        persistSpatialUltra()
    }

    fun recenterHeadTracking() {
        container.headTrackingController.recenter()
        headTrackingStatus = AudioSpatialBridge.headTrackingStatus
    }

    private fun persistSpatialUltra() {
        val bridge = AudioSpatialBridge
        val tracking = bridge.headTrackingEnabled
        container.appScope.launch {
            container.settingsRepository.setSpatialUltra(
                azimuth = bridge.hrtfAzimuth,
                elevation = bridge.hrtfElevation,
                distanceMeters = bridge.hrtfDistanceMeters,
                itdScale = bridge.hrtfItdScale,
                roomWet = bridge.hrtfRoomWet,
                roomSize = bridge.hrtfRoomSize,
                crossfeed = bridge.crossfeedAmount,
                headTrackingEnabled = tracking
            )
        }
    }

    private fun syncSpatialState() {
        spatialMode = AudioSpatialBridge.mode
        spatial3d = AudioSpatialBridge.spatial3d
        spatial8d = AudioSpatialBridge.spatial8d
        surround = AudioSpatialBridge.surround
    }

    private fun persistSpatial() {
        val mode = AudioSpatialBridge.mode
        val s3d = AudioSpatialBridge.spatial3d
        val s8d = AudioSpatialBridge.spatial8d
        val sur = AudioSpatialBridge.surround
        container.appScope.launch {
            container.settingsRepository.setSpatial(mode, s3d, s8d, sur)
        }
    }

    var trebleDb by mutableFloatStateOf(AudioToneBridge.trebleDb)
        private set

    var reverbWet by mutableFloatStateOf(AudioReverbBridge.wetMix)
        private set

    var reverbEnabled by mutableStateOf(AudioReverbBridge.wetMix > 0f)
        private set

    private var lastReverbWet =
        if (AudioReverbBridge.wetMix > 0f) AudioReverbBridge.wetMix else 0.15f

    var reverbRoom by mutableFloatStateOf(AudioReverbBridge.roomSize)
        private set

    val playbackPitch: Float
        get() = container.playerController.uiState.value.playbackPitch

    fun matchesUserPreset(preset: UserPreset, gains: List<Int>, bass: Int, headroom: Float, pitch: Float): Boolean {
        fun close(a: Float, b: Float) = abs(a - b) < 0.02f
        return gains.indices.all { gains[it] == (preset.bandGainsMb[it] ?: 0) } &&
            abs(bass - preset.bassStrength.coerceIn(0, 1000)) <= 1 &&
            close(balance, preset.balance.coerceIn(-1f, 1f)) &&
            close(trebleDb, preset.trebleDb.coerceIn(-6f, 6f)) &&
            spatialMode == preset.spatialMode &&
            spatial3d == preset.spatial3d && spatial8d == preset.spatial8d && surround == preset.surround &&
            close(spatialWidth, preset.spatialWidth.coerceIn(0f, 1f)) &&
            close(rotationSeconds, preset.rotationSeconds.coerceIn(4f, 60f)) &&
            close(panDepth, preset.panDepth.coerceIn(0f, 1f)) &&
            close(reverbWet, preset.reverbWet.coerceIn(0f, 1f)) &&
            close(reverbRoom, preset.reverbRoom.coerceIn(0f, 1f)) &&
            close(pitch, preset.pitchSemitones.coerceIn(-12f, 12f)) &&
            close(headroom, preset.headroomDb)
    }

    fun setLimiter(enabled: Boolean) {
        // Kept for callers from older UI versions; the final safety stage is
        // intentionally always active.
        AudioLimiterBridge.enabled = true
        container.appScope.launch { container.settingsRepository.setLimiterEnabled(true) }
    }

    fun updateTreble(value: Float) {
        trebleDb = value.coerceIn(-6f, 6f)
        AudioToneBridge.trebleDb = trebleDb
        container.appScope.launch { container.settingsRepository.setTrebleDb(trebleDb) }
    }

    fun updateReverbWet(value: Float) {
        reverbWet = value.coerceIn(0f, 1f)
        AudioReverbBridge.wetMix = reverbWet
        if (reverbWet > 0f) lastReverbWet = reverbWet
        persistReverb()
    }

    /** Menyalakan reverb mengembalikan nilai terakhir; mematikan memaksa wetMix = 0. */
    @JvmName("changeReverbEnabled")
    fun setReverbEnabled(enabled: Boolean) {
        reverbEnabled = enabled

        if (enabled) {
            reverbWet = lastReverbWet.coerceIn(0.02f, 0.4f)
        } else {
            if (reverbWet > 0f) lastReverbWet = reverbWet
            reverbWet = 0f
        }

        AudioReverbBridge.wetMix = reverbWet
        persistReverb()
    }

    fun updateReverbRoom(value: Float) {
        reverbRoom = value.coerceIn(0f, 1f)
        AudioReverbBridge.roomSize = reverbRoom
        persistReverb()
    }

    private fun persistReverb() {
        val wet = reverbWet
        val room = reverbRoom
        container.appScope.launch { container.settingsRepository.setReverb(wet, room) }
    }

    fun updatePitch(value: Float) {
        container.playerController.setPitchSemitones(value)
        container.appScope.launch { container.settingsRepository.setPitchSemitones(value.coerceIn(-12f, 12f)) }
    }

    fun resetPitch() {
        container.playerController.resetPitch()
        container.appScope.launch { container.settingsRepository.setPitchSemitones(0f) }
    }

    /** Atur ulang hanya bagian Prasetel Equalizer (band EQ, bass, virtualizer, balance). */
    fun resetPresetSection() {
        eqPersistJob?.cancel()
        pendingBass = null
        container.audioEffects.reset()
        balance = 0f
        AudioBalanceBridge.balance = 0f
        container.appScope.launch {
            container.settingsRepository.setEqState("none", emptyMap(), 0)
            container.settingsRepository.setVirtualizerStrength(0)
            container.settingsRepository.setBalance(0f)
        }
    }

    /** Atur ulang hanya bagian Mode 3D/8D (mode, lebar, kecepatan, kedalaman pan). */
    fun resetSpatialSection() {
        selectSpatialMode(SpatialAudioProcessor.MODE_OFF)
        updateSpatialWidth(SpatialAudioProcessor.DEFAULT_WIDTH_STRENGTH)
        updateRotationSeconds(SpatialAudioProcessor.DEFAULT_ROTATION_SECONDS)
        updatePanDepth(SpatialAudioProcessor.DEFAULT_PAN_DEPTH)
    }

    /** Atur ulang hanya bagian Tone & Efek (treble, reverb, room, pitch, limiter). */
    fun resetToneSection() {
        updateTreble(0f)
        setReverbEnabled(false)
        updateReverbRoom(0.5f)
        resetPitch()
        // Reset returns to the transparent clean baseline. Enable the limiter
        // manually when using aggressive EQ/preset boosts.
        setLimiter(true)
    }

    fun reset() {
        resetPresetSection()
        resetSpatialSection()
        resetToneSection()
    }
}