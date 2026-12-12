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
import com.soniclab.player.EqualizerAudioProcessor
import com.soniclab.player.SpatialAudioProcessor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val DEFAULT_HEADROOM_DB = -1.5f
private const val HEADROOM_MIN_DB = AudioHeadroomBridge.MIN_HEADROOM_DB
private const val HEADROOM_MAX_DB = 0f
private const val REVERB_WET_MAX = 0.4f
private const val PITCH_MAX_ST = 12f
private const val PERSIST_DEBOUNCE_MS = 250L

class EqualizerViewModel(private val container: AppContainer) : ViewModel() {

    val bandGains = container.audioEffects.bandGains
    val activePreset = container.audioEffects.activePreset
    val bassStrength = container.audioEffects.bassStrength
    val presets: List<Preset> = Preset.presets
    val effectsEnabled = container.settingsRepository.effectsEnabled
    val loudnessMatchEnabled = container.settingsRepository.loudnessMatchEnabled
    val userPresets = container.settingsRepository.userPresets

    // Headroom yang dipilih pengguna (slider). Disimpan ke DataStore dengan debounce.
    private val _headroomDb = MutableStateFlow(
        AudioHeadroomBridge.headroomDb.coerceIn(HEADROOM_MIN_DB, HEADROOM_MAX_DB)
    )
    val headroomDb: StateFlow<Float> = _headroomDb.asStateFlow()

    // Headroom yang benar-benar dipakai (sudah memperhitungkan Preamp Otomatis).
    private val _effectiveHeadroomDb = MutableStateFlow(_headroomDb.value)
    val effectiveHeadroomDb: StateFlow<Float> = _effectiveHeadroomDb.asStateFlow()

    var autoPreamp by mutableStateOf(true)
        private set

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

    // ---- Penyimpanan bertahap (menjamin nilai terakhir yang tersimpan) ----

    private val persistJobs = HashMap<String, Job>()

    private fun persistDebounced(key: String, block: suspend () -> Unit) {
        persistJobs[key]?.cancel()
        persistJobs[key] = container.appScope.launch {
            delay(PERSIST_DEBOUNCE_MS)
            block()
        }
    }

    private fun cancelPendingPersists() {
        persistJobs.values.forEach { it.cancel() }
        persistJobs.clear()
    }

    fun setEffectsBypassed(enabled: Boolean) {
        effectsBypassActive = enabled
        AudioBypassBridge.abBypass = enabled
    }

    fun setEffectsEnabled(enabled: Boolean) {
        if (!enabled) setEffectsBypassed(false)
        AudioBypassBridge.masterEffectsEnabled = enabled
        container.appScope.launch { container.settingsRepository.setEffectsEnabled(enabled) }
    }

    fun setLoudnessMatchEnabled(enabled: Boolean) {
        AudioGainBridge.loudnessMatchEnabled = enabled
        applyHeadroom()
        container.appScope.launch { container.settingsRepository.setLoudnessMatchEnabled(enabled) }
    }

    // ---- Headroom / Preamp ----

    fun setHeadroom(value: Float) {
        _headroomDb.value = value.coerceIn(HEADROOM_MIN_DB, HEADROOM_MAX_DB)
        applyHeadroom()
        persistDebounced("headroom") {
            container.settingsRepository.setHeadroomDb(_headroomDb.value)
        }
    }

    @JvmName("changeAutoPreamp")
    fun setAutoPreamp(enabled: Boolean) {
        autoPreamp = enabled
        applyHeadroom()
    }

    /** Preamp minimum agar boost EQ/treble/bass tidak melewati 0 dBFS. */
    private fun requiredPreampDb(): Float {
        val gainsDb = FloatArray(EqualizerAudioProcessor.BAND_COUNT) { band ->
            (container.audioEffects.bandGains.value.getOrNull(band) ?: 0) / 100f
        }
        val eqPeakDb = EqualizerAudioProcessor.maxResponseDb(gainsDb).coerceAtLeast(0f)
        val trebleBoost = trebleDb.coerceAtLeast(0f)
        val bassBoost = bassStrength.value.toInt().coerceIn(0, 1000) / 1000f * 3f
        return -(eqPeakDb + trebleBoost * 0.5f + bassBoost)
    }

    /** Menghitung headroom efektif dan mengirimkannya ke bridge. */
    private fun applyHeadroom() {
        val manual = _headroomDb.value
        val effective = if (autoPreamp) minOf(manual, requiredPreampDb()) else manual
        val safe = effective.coerceIn(HEADROOM_MIN_DB, HEADROOM_MAX_DB)
        _effectiveHeadroomDb.value = safe
        AudioHeadroomBridge.headroomDb = safe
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

    init {
        viewModelScope.launch {
            AudioSpatialBridge.state.collect { state ->
                spatialMode = state.mode
                spatial3d = state.spatial3d
                spatial8d = state.spatial8d
                surround = state.surround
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
            delay(PERSIST_DEBOUNCE_MS)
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
        applyHeadroom()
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
            headroomDb = _headroomDb.value
        )
        container.appScope.launch { container.settingsRepository.saveUserPreset(preset) }
    }

    fun applyUserPreset(preset: UserPreset) {
        eqPersistJob?.cancel()
        cancelPendingPersists()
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
        syncSpatialState()
        spatialWidth = preset.spatialWidth.coerceIn(0f, 1f)
        rotationSeconds = preset.rotationSeconds.coerceIn(4f, 60f)
        panDepth = preset.panDepth.coerceIn(0f, 1f)
        AudioSpatialBridge.widthStrength = spatialWidth
        AudioSpatialBridge.rotationSeconds = rotationSeconds
        AudioSpatialBridge.panDepth = panDepth
        reverbWet = preset.reverbWet.coerceIn(0f, REVERB_WET_MAX)
        reverbRoom = preset.reverbRoom.coerceIn(0f, 1f)
        AudioReverbBridge.wetMix = reverbWet
        AudioReverbBridge.roomSize = reverbRoom
        reverbEnabled = reverbWet > 0f
        if (reverbWet > 0f) lastReverbWet = reverbWet

        val headroom = preset.headroomDb.coerceIn(HEADROOM_MIN_DB, HEADROOM_MAX_DB)
        _headroomDb.value = headroom
        applyHeadroom()

        val pitch = preset.pitchSemitones.coerceIn(-PITCH_MAX_ST, PITCH_MAX_ST)
        container.playerController.setPitchSemitones(pitch)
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
            container.settingsRepository.setPitchSemitones(pitch)
            container.settingsRepository.setHeadroomDb(headroom)
        }
    }

    fun deleteUserPreset(id: String) {
        container.appScope.launch { container.settingsRepository.deleteUserPreset(id) }
    }

    fun setBandGain(band: Int, gainMb: Int) {
        container.audioEffects.setBandGain(band, gainMb)
        applyHeadroom()
        persistCustomEqDebounced()
    }

    fun setBass(value: Int) {
        val clamped = value.coerceIn(0, 1000)
        container.audioEffects.setBassStrength(clamped.toShort())
        applyHeadroom()
        pendingBass = clamped
        persistCustomEqDebounced()
    }

    fun updateBalance(value: Float) {
        balance = value.coerceIn(-1f, 1f)
        AudioBalanceBridge.balance = balance
        persistDebounced("balance") { container.settingsRepository.setBalance(balance) }
    }

    fun selectSpatialMode(mode: Int) {
        spatialMode = mode
        AudioSpatialBridge.mode = mode
        syncSpatialState()
        persistSpatial()
    }

    fun set3dEnabled(enabled: Boolean) {
        AudioSpatialBridge.spatial3d = enabled
        syncSpatialState()
        persistSpatial()
    }

    fun set8dEnabled(enabled: Boolean) {
        AudioSpatialBridge.spatial8d = enabled
        syncSpatialState()
        persistSpatial()
    }

    fun setSurroundEnabled(enabled: Boolean) {
        AudioSpatialBridge.surround = enabled
        syncSpatialState()
        persistSpatial()
    }

    fun updateSpatialWidth(value: Float) {
        spatialWidth = value.coerceIn(0f, 1f)
        AudioSpatialBridge.widthStrength = spatialWidth
        persistDebounced("spatialWidth") { container.settingsRepository.setSpatialWidth(spatialWidth) }
    }

    fun updateRotationSeconds(value: Float) {
        rotationSeconds = value.coerceIn(4f, 60f)
        AudioSpatialBridge.rotationSeconds = rotationSeconds
        persistDebounced("rotation") { container.settingsRepository.setRotationSeconds(rotationSeconds) }
    }

    fun updatePanDepth(value: Float) {
        panDepth = value.coerceIn(0f, 1f)
        AudioSpatialBridge.panDepth = panDepth
        persistDebounced("panDepth") { container.settingsRepository.setPanDepth(panDepth) }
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
        persistDebounced("spatial") {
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

    init {
        // Dipanggil setelah semua properti (trebleDb, dll.) terinisialisasi.
        applyHeadroom()
    }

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
            close(reverbWet, preset.reverbWet.coerceIn(0f, REVERB_WET_MAX)) &&
            close(reverbRoom, preset.reverbRoom.coerceIn(0f, 1f)) &&
            close(pitch, preset.pitchSemitones.coerceIn(-PITCH_MAX_ST, PITCH_MAX_ST)) &&
            close(headroom, preset.headroomDb.coerceIn(HEADROOM_MIN_DB, HEADROOM_MAX_DB))
    }

    @Deprecated("Limiter akhir selalu aktif; fungsi ini hanya untuk pemanggil lama.")
    fun setLimiter(@Suppress("UNUSED_PARAMETER") enabled: Boolean) {
        AudioLimiterBridge.enabled = true
        container.appScope.launch { container.settingsRepository.setLimiterEnabled(true) }
    }

    fun updateTreble(value: Float) {
        trebleDb = value.coerceIn(-6f, 6f)
        AudioToneBridge.trebleDb = trebleDb
        applyHeadroom()
        persistDebounced("treble") { container.settingsRepository.setTrebleDb(trebleDb) }
    }

    fun updateReverbWet(value: Float) {
        reverbWet = value.coerceIn(0f, REVERB_WET_MAX)
        AudioReverbBridge.wetMix = reverbWet
        if (reverbWet > 0f) lastReverbWet = reverbWet
        persistReverb()
    }

    /** Menyalakan reverb mengembalikan nilai terakhir; mematikan memaksa wetMix = 0. */
    @JvmName("changeReverbEnabled")
    fun setReverbEnabled(enabled: Boolean) {
        reverbEnabled = enabled

        if (enabled) {
            reverbWet = lastReverbWet.coerceIn(0.02f, REVERB_WET_MAX)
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
        persistDebounced("reverb") {
            container.settingsRepository.setReverb(reverbWet, reverbRoom)
        }
    }

    fun updatePitch(value: Float) {
        val pitch = value.coerceIn(-PITCH_MAX_ST, PITCH_MAX_ST)
        container.playerController.setPitchSemitones(pitch)
        persistDebounced("pitch") { container.settingsRepository.setPitchSemitones(pitch) }
    }

    fun resetPitch() {
        persistJobs["pitch"]?.cancel()
        container.playerController.resetPitch()
        container.appScope.launch { container.settingsRepository.setPitchSemitones(0f) }
    }

    /** Atur ulang bagian Prasetel Equalizer (band EQ, bass, virtualizer, balance, headroom). */
    fun resetPresetSection() {
        eqPersistJob?.cancel()
        persistJobs["balance"]?.cancel()
        pendingBass = null
        container.audioEffects.reset()
        balance = 0f
        AudioBalanceBridge.balance = 0f
        setHeadroom(DEFAULT_HEADROOM_DB)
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

    /** Atur ulang bagian Tone & Efek (treble, reverb, room, pitch). Limiter selalu aktif. */
    fun resetToneSection() {
        updateTreble(0f)
        setReverbEnabled(false)
        updateReverbRoom(0.5f)
        resetPitch()
    }

    fun reset() {
        resetPresetSection()
        resetSpatialSection()
        resetToneSection()
    }
}