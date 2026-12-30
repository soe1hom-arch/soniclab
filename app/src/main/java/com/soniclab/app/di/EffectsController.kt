/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.di

import com.soniclab.core.model.Preset
import com.soniclab.player.AudioEqualizerBridge
import com.soniclab.player.AudioGainBridge
import com.soniclab.player.AudioSpatialBridge
import com.soniclab.player.AudioToneBridge
import com.soniclab.player.SpatialAudioProcessor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * Software-only effects controller — the replacement for the old Android
 * AudioEffect (Equalizer/BassBoost/Virtualizer) engine. Everything drives the
 * DSP processors inside the playback chain, so the 10-band EQ and bass
 * shelf behave identically on every device and work even before playback starts.
 *
 * Sebuah preset hanya mengatur bagian yang dimilikinya:
 * - [Preset.bandGainsMb] -> 10-band peaking EQ (mB -> dB),
 * - [Preset.bassStrength] 0..1000 -> bass low-shelf 0..+6 dB,
 * - [Preset.loudnessBoostDb] -> gain dasar per lagu.
 *
 * Reverb, 3D, 8D, HRTF, dan Surround dimiliki bagian menunya sendiri dan tidak
 * disentuh oleh preset, sehingga memilih preset tidak mengubah pilihan tersebut.
 */
class EffectsController {

    private val _activePreset = MutableStateFlow<Preset?>(null)
    val activePreset: StateFlow<Preset?> = _activePreset.asStateFlow()

    private val _bandGains = MutableStateFlow<List<Int>>(List(EqualizerBandCount) { 0 })
    val bandGains: StateFlow<List<Int>> = _bandGains.asStateFlow()

    private val _bassStrength = MutableStateFlow(0)
    val bassStrength: StateFlow<Int> = _bassStrength.asStateFlow()

    private val _virtualizerStrength = MutableStateFlow(0)
    val virtualizerStrength: StateFlow<Int> = _virtualizerStrength.asStateFlow()

    val bandCount: Int get() = AudioEqualizerBridge.bandCount

    fun centerFreqHz(band: Int): Int = AudioEqualizerBridge.centerFreqHz(band)

    fun bandLevelRange(): IntRange = AudioEqualizerBridge.bandLevelRange()

    fun applyPreset(preset: Preset) {
        _activePreset.value = preset
        // Full EQ definition from the preset (mB -> dB).
        AudioEqualizerBridge.resetAll()
        preset.bandGainsMb.forEach { (band, gainMb) ->
            AudioEqualizerBridge.setBandGain(band, gainMb)
        }
        // Bass: 0..1000 -> 0..+6 dB low-shelf, matching AudioToneBridge.
        AudioToneBridge.bassDb = (preset.bassStrength.coerceIn(0, 1000) / 1000f) * BASS_MAX_DB
        // The boost lives in baseGainDb so system toggles (auto-normalize,
        // Direct mode) never wipe it.
        AudioGainBridge.baseGainDb = preset.loudnessBoostDb
        refreshState()
    }

    fun setBandGain(band: Int, gainMb: Int) {
        AudioEqualizerBridge.setBandGain(band, gainMb)
        _activePreset.value = null
        refreshState()
    }

    fun setBassStrength(strength: Short) {
        AudioToneBridge.bassDb = (strength.coerceIn(0, 1000) / 1000f) * BASS_MAX_DB
        _activePreset.value = null
        refreshState()
    }

    fun setVirtualizerStrength(strength: Short) {
        val v = strength.coerceIn(0, 1000)
        if (v > 0) {
            AudioSpatialBridge.widthStrength = (v / 1000f) * VIRT_MAX_WIDTH
            // Jangan menjatuhkan mode preset spasial (8D/HRTF/dll.) yang sedang dipilih.
            val mode = AudioSpatialBridge.mode
            val modeIsFree = mode == SpatialAudioProcessor.MODE_OFF ||
                mode == SpatialAudioProcessor.MODE_CUSTOM
            if (!AudioSpatialBridge.spatial3d && modeIsFree) {
                AudioSpatialBridge.spatial3d = true
            }
        }
        _activePreset.value = null
        refreshState()
    }

    /** Restores saved custom EQ/bass/virtualizer values at app startup. */
    fun restoreCustom(gains: Map<Int, Int>, bass: Short, virtualizer: Short) {
        _activePreset.value = null
        AudioEqualizerBridge.resetAll()
        gains.forEach { (band, gainMb) -> AudioEqualizerBridge.setBandGain(band, gainMb) }
        setBassStrength(bass)
        setVirtualizerStrength(virtualizer)
        refreshState()
    }

    /**
     * Mengembalikan bagian EQ ke dasar bersih: band, bass, dan gain dasar dari
     * preset. Reverb, 3D/8D/HRTF, balance, dan treble dimiliki bagian lain.
     */
    fun reset() {
        AudioEqualizerBridge.resetAll()
        AudioToneBridge.bassDb = 0f
        AudioGainBridge.baseGainDb = 0f
        _activePreset.value = null
        refreshState()
    }

    private fun refreshState() {
        _bandGains.value = AudioEqualizerBridge.gainsMb()
        _bassStrength.value = (AudioToneBridge.bassDb / BASS_MAX_DB * 1000f).roundToInt().coerceIn(0, 1000)
        _virtualizerStrength.value =
            (AudioSpatialBridge.widthStrength / VIRT_MAX_WIDTH * 1000f).roundToInt().coerceIn(0, 1000)
    }

    companion object {
        private const val EqualizerBandCount = 10
        private const val BASS_MAX_DB = 6f
        private const val VIRT_MAX_WIDTH = 0.8f
    }
}