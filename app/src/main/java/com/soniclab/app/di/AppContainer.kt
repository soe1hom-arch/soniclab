/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.di

import android.content.Context
import com.soniclab.ai.AiEnhancer
import com.soniclab.ai.NeuralEnhancer
import com.soniclab.analyzer.AudioInfoAnalyzer
import com.soniclab.analyzer.PcmReader
import com.soniclab.analyzer.WaveformAnalyzer
import com.soniclab.library.LibraryRepository
import com.soniclab.player.AudioBalanceBridge
import com.soniclab.player.AudioBypassBridge
import com.soniclab.player.AudioEnhanceBridge
import com.soniclab.player.AudioHeadroomBridge
import com.soniclab.player.AudioGainBridge
import com.soniclab.player.AudioLimiterBridge
import com.soniclab.player.AudioMasteringBridge
import com.soniclab.player.AudioReverbBridge
import com.soniclab.player.AudioSpatialBridge
import com.soniclab.player.AudioToneBridge
import com.soniclab.player.AudioOutputBridge
import com.soniclab.player.PlayerController
import com.soniclab.playlist.FavoritesRepository
import com.soniclab.playlist.PlaylistRepository
import com.soniclab.settings.SettingsRepository
import com.soniclab.toolkit.MediaCodecAudioToolkit
import com.soniclab.visualizer.VisualizerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first

/**
 * Manual dependency graph (no DI framework yet; swap for Hilt later if desired).
 * Owned by the Application; every screen resolves its dependencies from here.
 */
class AppContainer(context: Context) {

    val appContext = context.applicationContext

    /**
     * Scope milik aplikasi untuk penyimpanan setelan. Tidak ikut dibatalkan saat
     * sebuah ViewModel atau layar ditutup, sehingga penulisan tidak terputus.
     */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val libraryRepository: LibraryRepository = LibraryRepository(appContext)
    val playlistRepository: PlaylistRepository = PlaylistRepository(appContext)
    val favoritesRepository: FavoritesRepository = FavoritesRepository(appContext)
    val settingsRepository: SettingsRepository = SettingsRepository(appContext)

    val playerController: PlayerController = PlayerController(appContext, settingsRepository)
    val headTrackingController: HeadTrackingController = HeadTrackingController(appContext)
    val audioEffects: EffectsController = EffectsController()
    val visualizerEngine: VisualizerEngine = VisualizerEngine()

    val toolkit: MediaCodecAudioToolkit = MediaCodecAudioToolkit(appContext)
    val enhancer: AiEnhancer = NeuralEnhancer(appContext)

    init {
        // Feed the configured local DSP/AI enhancer into the playback audio pipeline.
        AudioEnhanceBridge.enhancer = enhancer
    }

    val audioInfoAnalyzer: AudioInfoAnalyzer = AudioInfoAnalyzer(appContext)
    val analyzerDecoder: PcmReader = PcmReader(appContext)
    val waveformAnalyzer: WaveformAnalyzer = WaveformAnalyzer(appContext)

    /**
     * Restores persisted effect/playback settings into the live bridges so
     * nothing resets when the app is closed and reopened.
     *
     * Urutan penting: EQ/preset dipulihkan lebih dulu, lalu bagian yang
     * dimiliki menu lain (reverb, spatial, tone), agar tidak saling menimpa.
     */
    fun restoreSettings() {
        val s = kotlinx.coroutines.runBlocking { settingsRepository.loadEffectSettings() }

        // 1) EQ, bass, dan preset.
        val preset = com.soniclab.core.model.Preset.presets.firstOrNull { it.id == s.activePresetId }
        if (preset != null) {
            audioEffects.applyPreset(preset)
        } else {
            audioEffects.restoreCustom(
                s.bandGains,
                s.bassStrength.coerceIn(0, 1000).toShort(),
                s.virtualizerStrength.coerceIn(0, 1000).toShort()
            )
        }

        // 2) Bagian lain, di atas hasil EQ.
        AudioBalanceBridge.balance = s.balance
        AudioToneBridge.trebleDb = s.trebleDb
        AudioReverbBridge.wetMix = s.reverbWet
        AudioReverbBridge.roomSize = s.reverbRoom

        AudioSpatialBridge.mode = s.spatialMode
        if (s.spatialMode == com.soniclab.player.SpatialAudioProcessor.MODE_CUSTOM) {
            AudioSpatialBridge.spatial3d = s.spatial3d
            AudioSpatialBridge.spatial8d = s.spatial8d
            AudioSpatialBridge.surround = s.surround
        }
        AudioSpatialBridge.widthStrength = s.spatialWidth
        AudioSpatialBridge.rotationSeconds = s.rotationSeconds
        AudioSpatialBridge.panDepth = s.panDepth
        AudioSpatialBridge.hrtfAzimuth = s.hrtfAzimuth
        AudioSpatialBridge.hrtfElevation = s.hrtfElevation
        AudioSpatialBridge.hrtfDistanceMeters = s.hrtfDistanceMeters
        AudioSpatialBridge.hrtfItdScale = s.hrtfItdScale
        AudioSpatialBridge.hrtfRoomWet = s.hrtfRoomWet
        AudioSpatialBridge.hrtfRoomSize = s.hrtfRoomSize
        AudioSpatialBridge.crossfeedAmount = s.crossfeedAmount
        headTrackingController.setEnabled(s.headTrackingEnabled)

        // The limiter is a permanent final safety stage. Keep reading the
        // legacy preference for migration compatibility, but do not disable it.
        AudioLimiterBridge.enabled = true
        AudioMasteringBridge.enabled = s.masteringEnabled
        AudioMasteringBridge.thresholdDb = s.masteringThresholdDb
        AudioMasteringBridge.ratio = s.masteringRatio
        AudioGainBridge.loudnessMatchEnabled = s.loudnessMatchEnabled
        AudioBypassBridge.masterEffectsEnabled = s.effectsEnabled
        AudioBypassBridge.abBypass = false
        AudioHeadroomBridge.enabled = s.headroomEnabled
        AudioHeadroomBridge.headroomDb = s.headroomDb

        // Apply the output format first. If Direct mode must be enabled, the
        // subsequent service rebuild will then use the final Hi-Res setting.
        playerController.setHiResOutput(s.hiResOutput)
        playerController.setDirectOutput(s.directOutputEnabled)

        // Crossfade dan normalisasi otomatis ikut dipulihkan saat aplikasi dibuka.
        val crossfadeSeconds = kotlinx.coroutines.runBlocking {
            settingsRepository.crossfadeSeconds.first()
        }
        val autoNormalize = kotlinx.coroutines.runBlocking {
            settingsRepository.autoNormalizeEnabled.first()
        }
        playerController.setCrossfadeMs(crossfadeSeconds * 1000L)
        playerController.setAutoNormalize(autoNormalize)

        playerController.setPitchSemitones(s.pitchSemitones)
        playerController.setSpeed(s.playbackSpeed)
    }
}