/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soniclab.app.di.AppContainer
import com.soniclab.app.ui.common.appViewModel
import com.soniclab.app.ui.common.SonicConfirmDialog
import com.soniclab.app.ui.theme.CyanAccent
import com.soniclab.app.ui.theme.SurfaceVariantDark
import com.soniclab.player.SpatialAudioProcessor
import java.util.Locale

private data class ResetConfirm(val title: String, val body: String, val action: () -> Unit)

@Composable
fun EqualizerScreen(container: AppContainer) {
    val haptic = LocalHapticFeedback.current
    val vm: EqualizerViewModel = appViewModel { EqualizerViewModel(it) }
    val gains by vm.bandGains.collectAsStateWithLifecycle()
    val preset by vm.activePreset.collectAsStateWithLifecycle()
    val bass by vm.bassStrength.collectAsStateWithLifecycle()
    val playerState by container.playerController.uiState.collectAsStateWithLifecycle()
    val headroom by vm.headroomDb.collectAsStateWithLifecycle(initialValue = -1.5f)
    val effectsEnabled by vm.effectsEnabled.collectAsStateWithLifecycle(initialValue = true)
    val loudnessMatchEnabled by vm.loudnessMatchEnabled.collectAsStateWithLifecycle(initialValue = true)
    val userPresets by vm.userPresets.collectAsStateWithLifecycle(initialValue = emptyList())
    val balance = vm.balance
    val spatialMode = vm.spatialMode
    val spatial3d = vm.spatial3d
    val spatial8d = vm.spatial8d
    val surround = vm.surround
    val spatialWidth = vm.spatialWidth
    val rotationSeconds = vm.rotationSeconds
    val panDepth = vm.panDepth
    var resetConfirm by remember { mutableStateOf<ResetConfirm?>(null) }
    var showSavePreset by rememberSaveable { mutableStateOf(false) }
    var newPresetName by rememberSaveable { mutableStateOf("") }
    val directOutput by container.settingsRepository.directOutputEnabled
        .collectAsStateWithLifecycle(initialValue = false)
    val matchingUserPreset = if (preset == null) {
        userPresets.firstOrNull { vm.matchesUserPreset(it, gains, bass, headroom, playerState.playbackPitch) }
    } else null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Equalizer",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                resetConfirm = ResetConfirm(
                    "Atur Ulang Semua",
                    "Semua penyetelan EQ, efek 3D/8D, dan tone akan kembali ke nilai bawaan.",
                    vm::reset
                )
            }) { Text("Atur Ulang") }
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Efek Equalizer", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            directOutput -> "Mode Langsung: efek DSP dilewati"
                            !effectsEnabled -> "Efek dimatikan"
                            vm.effectsBypassActive -> "A/B: suara asli (efek dilewati)"
                            else -> "Efek aktif"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = effectsEnabled,
                    onCheckedChange = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.setEffectsEnabled(it)
                    }
                )
            }
        }

        if (directOutput) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(
                            "Mode Langsung aktif",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            "Semua efek DSP dilewati di jalur output. Nonaktifkan Mode Langsung di Pengaturan untuk mendengar penyetelan ini.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = vm.effectsBypassActive,
                enabled = effectsEnabled && !directOutput,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.setEffectsBypassed(!vm.effectsBypassActive)
                },
                label = { Text(if (vm.effectsBypassActive) "A/B: Asli" else "A/B: Efek") }
            )
            Text(
                "Bandingkan suara asli dan efek",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SettingSection(
            title = "Prasetel Equalizer",
            subtitle = "Prasetel suara, band EQ, bass & balance",
            icon = Icons.Rounded.Tune,
            help = "Preset mengubah karakter suara secara menyeluruh. Band EQ mengatur frekuensi tertentu, Bass menambah energi rendah, Balance mengatur distribusi kiri-kanan, dan Headroom memberi ruang aman sebelum efek diproses.",
            initiallyExpanded = true,
            onReset = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                resetConfirm = ResetConfirm(
                    "Atur Ulang Prasetel & EQ",
                    "Prasetel, band EQ, bass, dan balance akan kembali ke nilai bawaan.",
                    vm::resetPresetSection
                )
            }
        ) {
            Text(
                preset?.let { "Preset EQ: ${it.name}" }
                    ?: matchingUserPreset?.let { "Sesuai preset: ${it.name}" }
                    ?: "Penyetelan kustom",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(vertical = 4.dp)
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                items(vm.presets) { p ->
                    FilterChip(
                        selected = preset?.id == p.id,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.applyPreset(p)
                        },
                        label = { Text(p.name) }
                    )
                }
            }
            EqVisualizer(
                gains = gains,
                onBandChange = { band, gainMb -> vm.setBandGain(band, gainMb) }
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Preset Saya", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    newPresetName = ""
                    showSavePreset = true
                }) {
                    Icon(Icons.Rounded.Save, contentDescription = null)
                    Text(" Simpan Saat Ini")
                }
            }
            if (userPresets.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    userPresets.forEach { userPreset ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            FilterChip(
                                selected = matchingUserPreset?.id == userPreset.id,
                                onClick = { vm.applyUserPreset(userPreset) },
                                label = { Text(userPreset.name) },
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { vm.deleteUserPreset(userPreset.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Hapus ${userPreset.name}")
                            }
                        }
                    }
                }
            } else {
                Text(
                    "Belum ada preset pengguna. Simpan penyetelan saat ini untuk menggunakannya lagi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                "Equalizer software 10-band — konsisten di semua perangkat dan langsung berlaku saat diputar.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
            )
            ToneSlider(
                label = "Bass",
                value = bass.toFloat(),
                valueRange = 0f..1000f,
                valueText = "${bass / 10}%",
                onValueChange = { vm.setBass(it.toInt()) }
            )
            val balanceText = when {
                balance <= -0.05f -> "L ${(balance * -100).toInt()}%"
                balance >= 0.05f -> "R ${(balance * 100).toInt()}%"
                else -> "C"
            }
            ToneSlider(
                label = "Balance",
                value = balance,
                valueRange = -1f..1f,
                valueText = balanceText,
                onValueChange = vm::updateBalance
            )
            ToneSlider(
                label = "Headroom / Preamp",
                value = headroom,
                valueRange = -3f..0f,
                valueText = String.format(Locale.US, "%.1f dB", headroom),
                onValueChange = vm::setHeadroom
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Kompensasi Loudness", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Menjaga level efek saat headroom digunakan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = loudnessMatchEnabled,
                    onCheckedChange = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.setLoudnessMatchEnabled(it)
                    }
                )
            }
            if (directOutput) {
                Text(
                    "Meter DSP tidak tersedia dalam Mode Langsung.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                OutputMeter(vm.outputPeakDb, vm.gainReductionDb)
            }
        }

        SettingSection(
            title = "Mode 3D / 8D",
            subtitle = "Efek ruang: pilih prasetel atau racik sendiri 3D, 8D, Surround & HRTF",
            icon = Icons.Rounded.SurroundSound,
            help = "3D memperlebar panggung stereo. 8D menggerakkan suara kiri-kanan. Surround menambahkan gema ruang. HRTF membuat suara terasa datang dari ruang di sekitar kepala (gunakan headphone), dan HRTF + 8D memutarnya mengelilingi kepala. Gunakan intensitas sedang karena nilai tinggi dapat membuat vokal menjauh atau suara terasa pecah.",
            initiallyExpanded = false,
            onReset = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                resetConfirm = ResetConfirm(
                    "Atur Ulang Mode 3D/8D",
                    "Efek ruang, surround, dan lebar panggung akan kembali ke nilai bawaan.",
                    vm::resetSpatialSection
                )
            }
        ) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                items(
                    listOf(
                        SpatialAudioProcessor.MODE_OFF to "Mati",
                        SpatialAudioProcessor.MODE_3D to "3D",
                        SpatialAudioProcessor.MODE_8D to "8D",
                        SpatialAudioProcessor.MODE_3D_8D to "8D + Tengah",
                        SpatialAudioProcessor.MODE_SURROUND to "Surround",
                        SpatialAudioProcessor.MODE_HRTF to "HRTF",
                        SpatialAudioProcessor.MODE_HRTF_8D to "HRTF + 8D"
                    )
                ) { (mode, label) ->
                    FilterChip(
                        selected = spatialMode == mode,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.selectSpatialMode(mode)
                        },
                        label = { Text(label) }
                    )
                }
            }

            Text(
                "Racik sendiri (kombinasi bebas 3D, 8D & Surround):",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text("3D (lebar stereo)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Switch(checked = spatial3d, onCheckedChange = vm::set3dEnabled)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text("8D (putaran kiri-kanan)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Switch(checked = spatial8d, onCheckedChange = vm::set8dEnabled)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text("Surround (gema ruang)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Switch(checked = surround, onCheckedChange = vm::setSurroundEnabled)
            }

            if (spatial3d) {
                ToneSlider(
                    label = "Kekuatan 3D",
                    value = spatialWidth,
                    valueRange = 0f..1f,
                    valueText = "${(spatialWidth * 100).toInt()}%",
                    onValueChange = vm::updateSpatialWidth
                )
            }
            if (spatial8d) {
                ToneSlider(
                    label = "Kecepatan Putaran",
                    value = rotationSeconds,
                    valueRange = 4f..60f,
                    valueText = "${rotationSeconds.toInt()} dtk/putaran",
                    onValueChange = vm::updateRotationSeconds
                )
                if (spatialMode != SpatialAudioProcessor.MODE_HRTF_8D) {
                    ToneSlider(
                        label = "Kedalaman Pan 8D",
                        value = panDepth,
                        valueRange = 0.1f..1f,
                        valueText = "${(panDepth * 100).toInt()}%",
                        onValueChange = vm::updatePanDepth
                    )
                }
            }
        }

        SettingSection(
            title = "Tone & Efek",
            subtitle = "Treble, reverb, limiter, ukuran ruangan & pitch langsung",
            icon = Icons.Rounded.GraphicEq,
            help = "Treble mengatur detail frekuensi tinggi. Reverb menambahkan ruang dan baru aktif setelah dinyalakan; ukuran ruangan mengubah karakter gema. Pitch mengubah tinggi nada. Limiter final aktif permanen untuk mencegah clipping.",
            initiallyExpanded = false,
            onReset = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                resetConfirm = ResetConfirm(
                    "Atur Ulang Tone & Efek",
                    "Treble, reverb, limiter, ukuran ruangan, dan pitch akan kembali ke nilai bawaan.",
                    vm::resetToneSection
                )
            }
        ) {
            Text("Limiter final aktif", style = MaterialTheme.typography.titleSmall)
            Text(
                "Proteksi permanen mencegah clipping saat preset boost, Surround, atau lagu keras digunakan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            ToneSlider(
                label = "Treble",
                value = vm.trebleDb,
                valueRange = -6f..6f,
                valueText = String.format(Locale.US, "%+d dB", vm.trebleDb.toInt()),
                onValueChange = vm::updateTreble
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Reverb (Room)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Mati secara bawaan. Nyalakan untuk menambah kesan ruangan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = vm.reverbEnabled,
                    onCheckedChange = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.setReverbEnabled(it)
                    }
                )
            }
            if (vm.reverbEnabled) {
                ToneSlider(
                    label = "Jumlah Reverb",
                    value = vm.reverbWet,
                    valueRange = 0f..0.4f,
                    valueText = "${(vm.reverbWet * 100).toInt()}%",
                    onValueChange = vm::updateReverbWet
                )
                ToneSlider(
                    label = "Ukuran Ruangan",
                    value = vm.reverbRoom,
                    valueRange = 0f..1f,
                    valueText = "${(vm.reverbRoom * 100).toInt()}%",
                    onValueChange = vm::updateReverbRoom
                )
            }
            ToneSlider(
                label = "Pitch (langsung)",
                value = playerState.playbackPitch,
                valueRange = -6f..6f,
                valueText = String.format(Locale.US, "%+.0f st", playerState.playbackPitch),
                onValueChange = vm::updatePitch
            )
        }

        Spacer(Modifier.height(8.dp))
    }
    resetConfirm?.let { confirm ->
        SonicConfirmDialog(
            title = confirm.title,
            message = confirm.body,
            confirmLabel = "Atur Ulang",
            onConfirm = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                resetConfirm = null
                confirm.action()
            },
            onDismiss = { resetConfirm = null }
        )
    }
    if (showSavePreset) {
        AlertDialog(
            onDismissRequest = { showSavePreset = false },
            title = { Text("Simpan Preset Pengguna") },
            text = {
                OutlinedTextField(
                    value = newPresetName,
                    onValueChange = { newPresetName = it },
                    label = { Text("Nama preset") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newPresetName.trim().isNotEmpty(),
                    onClick = {
                        vm.saveCurrentPreset(newPresetName)
                        showSavePreset = false
                    }
                ) { Text("Simpan") }
            },
            dismissButton = {
                TextButton(onClick = { showSavePreset = false }) { Text("Batal") }
            }
        )
    }
}

@Composable
private fun OutputMeter(peakDb: Float, reductionDb: Float) {
    val normalized = ((peakDb + 60f) / 60f).coerceIn(0f, 1f)
    val peakLabel = if (peakDb <= -59.5f) "—" else String.format(Locale.US, "%.1f dBFS", peakDb)
    val reductionLabel = if (reductionDb < -0.1f) {
        String.format(Locale.US, "Proteksi %.1f dB", reductionDb)
    } else {
        "Tidak ada clipping"
    }
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Level output", style = MaterialTheme.typography.labelLarge)
            Text(peakLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        LinearProgressIndicator(
            progress = { normalized },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            color = if (peakDb > -1f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        )
        Text(reductionLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingSection(
    title: String,
    subtitle: String,
    icon: ImageVector,
    help: String,
    initiallyExpanded: Boolean,
    onReset: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    var helpExpanded by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Tutup" else "Buka",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(top = 4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onReset != null) {
                        TextButton(onClick = onReset) { Text("Atur Ulang") }
                    }
                    IconButton(onClick = { helpExpanded = !helpExpanded }) {
                        Icon(
                            Icons.Rounded.Info,
                            contentDescription = if (helpExpanded) "Sembunyikan penjelasan" else "Tampilkan penjelasan",
                            tint = if (helpExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                AnimatedVisibility(visible = helpExpanded) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) {
                        Text(
                            help,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                content()
            }
        }
    }
}

/**
 * 10-band EQ: a row of vertical sliders, boost up, cut down.
 * Frequencies shown as 31 Hz … 16 kHz (the software EQ band centers).
 */
@Composable
private fun EqVisualizer(
    gains: List<Int>,
    onBandChange: (band: Int, gainMb: Int) -> Unit
) {
    val freqs = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    Column {
        Text(
            "Geser ke samping untuk melihat semua band",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            gains.forEachIndexed { band, gainMb ->
                Column(
                    modifier = Modifier.width(48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        String.format(Locale.US, "%+d", gainMb / 100),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (gainMb == 0) MaterialTheme.colorScheme.onSurfaceVariant else CyanAccent
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .clipToBounds(),
                        contentAlignment = Alignment.Center
                    ) {
                        Slider(
                            value = gainMb.toFloat(),
                            onValueChange = { onBandChange(band, it.toInt()) },
                            valueRange = -1500f..1500f,
                            modifier = Modifier
                                .requiredWidth(150.dp)
                                .height(48.dp)
                                .rotate(270f)
                                .semantics { contentDescription = "Band ${freqs[band]} Hz" }
                        )
                    }
                    Text(
                        freqs[band],
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ToneSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(end = 8.dp)
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.weight(1f)
        )
        Text(
            valueText,
            style = MaterialTheme.typography.labelMedium,
            color = CyanAccent,
            modifier = Modifier
                .padding(start = 8.dp)
                .background(SurfaceVariantDark, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}