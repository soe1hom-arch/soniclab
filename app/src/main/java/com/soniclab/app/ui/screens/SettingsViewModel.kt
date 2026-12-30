/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.soniclab.app.di.AppContainer
import kotlinx.coroutines.launch

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    val amoled = container.settingsRepository.amoledTheme
    val crossfadeSeconds = container.settingsRepository.crossfadeSeconds
    val sleepTimerMinutes = container.playerController.sleepTimerMinutes
    val aiEnhanceEnabled = container.settingsRepository.aiEnhanceEnabled
    val autoNormalizeEnabled = container.settingsRepository.autoNormalizeEnabled
    val playbackSpeed = container.settingsRepository.playbackSpeed
    val directOutputEnabled = container.settingsRepository.directOutputEnabled
    val hiResOutputEnabled = container.settingsRepository.hiResOutputEnabled
    val headroomDb = container.settingsRepository.headroomDb
    val headroomEnabled = container.settingsRepository.headroomEnabled
    val masteringEnabled = container.settingsRepository.masteringEnabled
    val masteringThresholdDb = container.settingsRepository.masteringThresholdDb
    val masteringRatio = container.settingsRepository.masteringRatio

    fun setAmoled(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setAmoledTheme(enabled) }
    }

    fun setCrossfade(seconds: Int) {
        viewModelScope.launch { container.settingsRepository.setCrossfadeSeconds(seconds) }
    }

    fun setSleepTimer(minutes: Int) {
        container.playerController.startSleepTimer(minutes)
    }

    fun setAiEnhance(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setAiEnhanceEnabled(enabled) }
    }

    fun setAutoNormalize(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setAutoNormalizeEnabled(enabled) }
    }

    fun setDirectOutput(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setDirectOutputEnabled(enabled) }
    }

    fun setHiResOutput(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setHiResOutputEnabled(enabled) }
    }

    fun setHeadroom(db: Float) {
        viewModelScope.launch { container.settingsRepository.setHeadroomDb(db) }
    }

    fun setHeadroomEnabled(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setHeadroomEnabled(enabled) }
    }

    fun setMasteringEnabled(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setMasteringEnabled(enabled) }
    }

    fun setMasteringThresholdDb(value: Float) {
        viewModelScope.launch { container.settingsRepository.setMasteringThresholdDb(value) }
    }

    fun setMasteringRatio(value: Float) {
        viewModelScope.launch { container.settingsRepository.setMasteringRatio(value) }
    }
}
