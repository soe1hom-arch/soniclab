/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soniclab.app.di.AppContainer
import com.soniclab.app.ui.common.appViewModel
import com.soniclab.app.ui.common.SonicConfirmDialog
import com.soniclab.app.ui.theme.CyanAccent
import com.soniclab.app.ui.theme.SurfaceVariantDark
import com.soniclab.player.SpatialAudioProcessor
import java.util.Locale
import kotlin.math.roundToInt

private data class ResetConfirm(val title: String, val body: String, val action: () -> Unit)

private val VioletAccent = Color(0xFF8E7CFF)
private const val EQ_MAX_MB = 1500f
private const val EQ_STEP_MB = 50

private fun formatBandDb(gainMb: Int): String =
    if (gainMb == 0) "0" else String.format(Locale.US, "%+.1f", gainMb / 100f)

private fun yToGainMb(y: Float, heightPx: Float, padPx: Float): Int {
    val usable = (heightPx - 2f * padPx).coerceAtLeast(1f)
    val fraction = ((y - padPx) / usable).coerceIn(0f, 1f)
    val raw = (0.5f - fraction) * 2f * EQ_MAX_MB
    val snapped = (raw / EQ_STEP_MB).roundToInt() * EQ_STEP_MB
    val limit = EQ_MAX_MB.toInt()
    return snapped.coerceIn(-limit, limit)
}

@Composable
fun EqualizerScreen(container: AppContainer) {
    val haptic = LocalHapticFeedback.current
    val vm: EqualizerViewModel = appViewModel { EqualizerViewModel(it) }
    val gains by vm.bandGains.collectAsStateWithLifecycle()
    val preset by vm.activePreset.collectAsStateWithLifecycle()
    val bass by vm.bassStrength.collectAsStateWithLifecycle()
    val playerState by container.playerController.uiState.collectAsStateWithLifecycle()
    val headroom by vm.headroomDb.collectAsStateWithLifecycle(initialValue = -1.5f)
    val headroomEnabled by vm.headroomEnabled.collectAsStateWithLifecycle(initialValue = true)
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
                fontWeight = FontWeight.Bold,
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
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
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
                shape = RoundedCornerShape(14.dp),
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
            help = "Preset mengubah karakter suara. Band EQ mengatur frekuensi, Bass menambah energi rendah, dan Balance mengatur kiri-kanan. Headroom menurunkan level sebelum EQ; Kompensasi Loudness dapat menaikkannya kembali sebelum EQ. Limiter akhir mengendalikan puncak, tetapi tidak menjamin suara bebas distorsi.",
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
                color = CyanAccent,
                modifier = Modifier.padding(vertical = 4.dp)
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 8.dp)
            ) {
                items(vm.presets) { p ->
                    PresetCard(
                        name = p.name,
                        selected = preset?.id == p.id,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.applyPreset(p)
                        }
                    )
                }
            }
            EqBandPanel(
                gains = gains,
                onBandChange = { band, gainMb -> vm.setBandGain(band, gainMb) }
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            ) {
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
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    userPresets.forEach { userPreset ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            PresetCard(
                                name = userPreset.name,
                                selected = matchingUserPreset?.id == userPreset.id,
                                onClick = { vm.applyUserPreset(userPreset) },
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
                modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
            )
            ToneSlider(
                label = "Bass Boost",
                value = bass.toFloat(),
                valueRange = 0f..1000f,
                valueText = String.format(Locale.US, "+%.1f dB", bass / 1000f * 6f),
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
            title = "Headroom (Lanjutan)",
            subtitle = if (headroomEnabled) "Aktif" else "Nonaktif",
            icon = Icons.Rounded.Tune,
            help = "Headroom menurunkan level sebelum EQ. Kompensasi Loudness dapat menaikkannya kembali sebelum EQ. Limiter akhir mengendalikan puncak, tetapi tidak menjamin suara bebas distorsi.",
            initiallyExpanded = false
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Headroom", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Switch(checked = headroomEnabled, onCheckedChange = vm::setHeadroomEnabled)
            }
            ToneSlider(
                label = "Headroom / Preamp",
                value = headroom,
                valueRange = -3f..0f,
                valueText = String.format(Locale.US, "%.1f dB", headroom),
                onValueChange = vm::setHeadroom,
                enabled = headroomEnabled
            )
            Text(
                "Saat nonaktif, level 0 dB digunakan dan nilai slider disimpan. Matikan Kompensasi Loudness agar penurunan tetap berlaku sebelum EQ. Tidak berlaku di Mode Langsung.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Kompensasi Loudness", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Dapat menaikkan kembali level sebelum EQ sebesar penurunan headroom.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = loudnessMatchEnabled,
                    enabled = headroomEnabled,
                    onCheckedChange = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.setLoudnessMatchEnabled(it)
                    }
                )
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
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 8.dp)
            ) {
                items(
                    listOf(
                        SpatialAudioProcessor.MODE_OFF to "Mati",
                        SpatialAudioProcessor.MODE_3D to "3D",
                        SpatialAudioProcessor.MODE_8D to "8D",
                        SpatialAudioProcessor.MODE_3D_8D to "3D + 8D",
                        SpatialAudioProcessor.MODE_SURROUND to "Surround",
                        SpatialAudioProcessor.MODE_HRTF to "HRTF",
                        SpatialAudioProcessor.MODE_HRTF_8D to "HRTF + 8D"
                    )
                ) { (mode, label) ->
                    PresetCard(
                        name = label,
                        selected = spatialMode == mode,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.selectSpatialMode(mode)
                        }
                    )
                }
            }

            Text(
                "Racik sendiri (kombinasi bebas 3D, 8D & Surround):",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (spatialMode == SpatialAudioProcessor.MODE_HRTF ||
                spatialMode == SpatialAudioProcessor.MODE_HRTF_8D
            ) {
                val hrtfMessage = when (vm.hrtfStatus) {
                    com.soniclab.player.HrtfStatus.ACTIVE -> "HRTF aktif — pemrosesan binaural berjalan. Gunakan headphone."
                    com.soniclab.player.HrtfStatus.PENDING -> "HRTF sedang menyiapkan renderer binaural."
                    com.soniclab.player.HrtfStatus.UNAVAILABLE -> "HRTF tidak tersedia untuk format kanal atau aset perangkat ini; audio diteruskan tanpa HRTF."
                    com.soniclab.player.HrtfStatus.FAILED -> "HRTF gagal diproses; audio diteruskan tanpa efek HRTF. Coba ganti track atau mulai ulang playback."
                    com.soniclab.player.HrtfStatus.OFF -> "HRTF belum aktif. Mulai playback untuk menginisialisasi renderer."
                }
                Text(
                    hrtfMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (vm.hrtfStatus == com.soniclab.player.HrtfStatus.ACTIVE) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text("3D (lebar stereo)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Switch(
                    checked = spatial3d,
                    onCheckedChange = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.set3dEnabled(it)
                    }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text("8D (putaran kiri-kanan)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Switch(
                    checked = spatial8d,
                    onCheckedChange = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.set8dEnabled(it)
                    }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text("Surround (gema ruang)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Switch(
                    checked = surround,
                    onCheckedChange = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.setSurroundEnabled(it)
                    }
                )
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
            title = "Spatial Audio Ultra",
            subtitle = "Binaural 360°, headphone head tracking, virtual room & audiophile crossfeed",
            icon = Icons.Rounded.SurroundSound,
            help = "Gunakan headphone. HRTF memakai dataset SOFA generik bawaan. Penyesuaian lebar kepala mengubah perkiraan perbedaan waktu antartelinga (ITD), bukan hasil pemindaian telinga pribadi. Head tracking memerlukan headset Bluetooth/USB kompatibel yang mengekspos sensor TYPE_HEAD_TRACKER (Android 13+), dan aktif saat aplikasi berada di depan.",
            initiallyExpanded = false,
            onReset = {
                resetConfirm = ResetConfirm(
                    "Atur Ulang Spatial Audio Ultra",
                    "Posisi binaural, personal fit, ruang, crossfeed, dan head tracking akan dikembalikan ke nilai bawaan.",
                    {
                        vm.updateHrtfAzimuth(0f)
                        vm.updateHrtfElevation(0f)
                        vm.updateHrtfDistance(1f)
                        vm.updateHrtfHeadWidth(1f)
                        vm.updateSpatialRoomWet(0.12f)
                        vm.updateSpatialRoomSize(0.5f)
                        vm.updateCrossfeed(0f)
                        vm.updateHeadTrackingEnabled(false)
                    }
                )
            }
        ) {
            if (directOutput) {
                Text(
                    "Direct Output sedang aktif. Jalur ini melewati rantai DSP, sehingga HRTF, room acoustics, dan crossfeed tidak diproses. Matikan Direct Output di Pengaturan untuk menggunakan Spatial Audio Ultra.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                )
            }
            val hrtfSelected = spatialMode == SpatialAudioProcessor.MODE_HRTF ||
                spatialMode == SpatialAudioProcessor.MODE_HRTF_8D

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Headphone Head Tracking", style = MaterialTheme.typography.titleSmall)
                    Text(
                        when (vm.headTrackingStatus) {
                            com.soniclab.player.HeadTrackingStatus.ACTIVE -> "Sensor gerak kepala pada headset aktif — sumber virtual dikunci pada ruang."
                            com.soniclab.player.HeadTrackingStatus.READY -> if (hrtfSelected) "Head tracker headset siap; gerakan kepala akan diikuti ketika sensor mengirim data." else "Aktif setelah mode HRTF dipilih; sensor belum dipakai sekarang."
                            com.soniclab.player.HeadTrackingStatus.UNAVAILABLE -> "Sensor head tracker headset tidak tersedia. Sambungkan headphone kompatibel yang menyediakan head tracking (Android 13+)."
                            com.soniclab.player.HeadTrackingStatus.OFF -> "Nonaktif. Aktifkan untuk mengikuti gerakan kepala dari sensor headset yang kompatibel."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Switch(
                        checked = vm.headTrackingEnabled,
                        onCheckedChange = { vm.updateHeadTrackingEnabled(it) }
                    )
                    if (vm.headTrackingEnabled && hrtfSelected) {
                        TextButton(onClick = vm::recenterHeadTracking) {
                            Text("Recenter")
                        }
                    }
                }
            }
            if (!hrtfSelected) {
                Text(
                    "Pilih mode HRTF atau HRTF + 8D dan sambungkan headset dengan sensor head tracker agar posisi binaural serta pelacakan kepala aktif.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            } else {
                Text("360° Binaural Positioning", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Azimuth: 0° depan, +90° kiri, -90° kanan, ±180° belakang. Elevation positif di atas dan negatif di bawah.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ToneSlider(
                    label = "Azimuth",
                    value = vm.hrtfAzimuth,
                    valueRange = -180f..180f,
                    valueText = "${vm.hrtfAzimuth.toInt()}°",
                    onValueChange = vm::updateHrtfAzimuth
                )
                ToneSlider(
                    label = "Elevation",
                    value = vm.hrtfElevation,
                    valueRange = -45f..45f,
                    valueText = "${vm.hrtfElevation.toInt()}°",
                    onValueChange = vm::updateHrtfElevation
                )
                ToneSlider(
                    label = "Jarak Sumber",
                    value = vm.hrtfDistanceMeters,
                    valueRange = 0.4f..3f,
                    valueText = String.format(Locale.US, "%.1f m", vm.hrtfDistanceMeters),
                    onValueChange = vm::updateHrtfDistance
                )
                Text("Personal Fit — estimasi lebar kepala (ITD)", style = MaterialTheme.typography.titleSmall)
                ToneSlider(
                    label = "Head Width",
                    value = vm.hrtfItdScale,
                    valueRange = 0.8f..1.2f,
                    valueText = String.format(Locale.US, "%.2fx", vm.hrtfItdScale),
                    onValueChange = vm::updateHrtfHeadWidth
                )
                Text("Virtual Room Acoustics", style = MaterialTheme.typography.titleSmall)
                ToneSlider(
                    label = "Room Size / Decay",
                    value = vm.hrtfRoomSize,
                    valueRange = 0f..1f,
                    valueText = "${(vm.hrtfRoomSize * 100).toInt()}%",
                    onValueChange = vm::updateSpatialRoomSize
                )
                ToneSlider(
                    label = "Room Wet",
                    value = vm.hrtfRoomWet,
                    valueRange = 0f..0.45f,
                    valueText = "${(vm.hrtfRoomWet / 0.45f * 100).toInt()}%",
                    onValueChange = vm::updateSpatialRoomWet
                )
                Text(
                    "Room Size mengatur feedback dan damping reverb native. Ini ruang virtual algoritmik, bukan convolution dari impulse response gedung nyata.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            Text("Audiophile Crossfeed", style = MaterialTheme.typography.titleSmall)
            Text(
                "Mencampurkan salinan low-pass yang sangat pelan dan sedikit tertunda ke telinga seberang untuk mengurangi kesan stereo headphone yang terlalu keras.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ToneSlider(
                label = "Crossfeed",
                value = vm.crossfeedAmount,
                valueRange = 0f..1f,
                valueText = "${(vm.crossfeedAmount * 100).toInt()}%",
                onValueChange = vm::updateCrossfeed
            )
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
                valueText = String.format(Locale.US, "%+.1f dB", vm.trebleDb),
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
                onValueChange = vm::updatePitch,
                steps = 11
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
private fun PresetCard(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    val borderColor = if (selected) CyanAccent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val background = if (selected) CyanAccent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    val dotColor = if (selected) CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val textColor = if (selected) CyanAccent else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .clip(shape)
            .background(background)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            color = textColor,
            maxLines = 1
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
        "Proteksi tidak terdeteksi saat ini"
    }
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Level output", style = MaterialTheme.typography.labelLarge)
            Text(peakLabel, style = MaterialTheme.typography.labelMedium, color = CyanAccent)
        }
        LinearProgressIndicator(
            progress = { normalized },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            color = if (peakDb > -1f) MaterialTheme.colorScheme.error else CyanAccent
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
    val sectionShape = RoundedCornerShape(20.dp)
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(sectionShape)
            .background(
                Brush.verticalGradient(
                    listOf(surfaceVariant.copy(alpha = 0.5f), surfaceVariant.copy(alpha = 0.25f))
                )
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), sectionShape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(CyanAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(20.dp))
            }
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
                            tint = if (helpExpanded) CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant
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

private fun Path.appendSmooth(points: List<Offset>) {
    for (i in 0 until points.size - 1) {
        val p0 = points[maxOf(i - 1, 0)]
        val p1 = points[i]
        val p2 = points[i + 1]
        val p3 = points[minOf(i + 2, points.size - 1)]
        val c1 = Offset(p1.x + (p2.x - p0.x) / 6f, p1.y + (p2.y - p0.y) / 6f)
        val c2 = Offset(p2.x - (p3.x - p1.x) / 6f, p2.y - (p3.y - p1.y) / 6f)
        cubicTo(c1.x, c1.y, c2.x, c2.y, p2.x, p2.y)
    }
}

/** Kurva respons frekuensi: garis halus melalui 10 band, dengan isian gradien. */
@Composable
private fun EqCurve(gains: List<Int>, modifier: Modifier = Modifier) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val n = gains.size
            if (n < 2) return@Canvas
            val w = size.width
            val h = size.height
            val vPad = 14.dp.toPx()
            val centerY = h / 2f
            val half = centerY - vPad
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

            listOf(-1f, -0.5f, 0.5f, 1f).forEach { f ->
                val y = centerY - f * half
                drawLine(
                    color = gridColor.copy(alpha = 0.35f),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1f,
                    pathEffect = dash
                )
            }
            drawLine(
                color = gridColor.copy(alpha = 0.9f),
                start = Offset(0f, centerY),
                end = Offset(w, centerY),
                strokeWidth = 1.5f.dp.toPx()
            )

            val points = gains.mapIndexed { i, g ->
                Offset(
                    w * (i + 0.5f) / n,
                    centerY - (g / EQ_MAX_MB).coerceIn(-1f, 1f) * half
                )
            }

            val curve = Path().apply {
                moveTo(points.first().x, points.first().y)
                appendSmooth(points)
            }
            val fill = Path().apply {
                moveTo(points.first().x, centerY)
                lineTo(points.first().x, points.first().y)
                appendSmooth(points)
                lineTo(points.last().x, centerY)
                close()
            }

            drawPath(
                path = fill,
                brush = Brush.verticalGradient(
                    listOf(
                        CyanAccent.copy(alpha = 0.28f),
                        Color.Transparent,
                        VioletAccent.copy(alpha = 0.22f)
                    )
                )
            )

            val lineBrush = Brush.horizontalGradient(listOf(CyanAccent, VioletAccent))
            drawPath(
                path = curve,
                brush = lineBrush,
                alpha = 0.25f,
                style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = curve,
                brush = lineBrush,
                style = Stroke(width = 2.5f.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            points.forEach { p ->
                drawCircle(color = Color.White.copy(alpha = 0.9f), radius = 3.dp.toPx(), center = p)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(start = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text("+15", style = labelStyle, color = labelColor)
            Text("0", style = labelStyle, color = labelColor)
            Text("-15", style = labelStyle, color = labelColor)
        }
    }
}

/**
 * Slider vertikal satu band: tarik untuk mengatur, ketuk untuk melompat,
 * ketuk dua kali untuk kembali ke 0 dB. Langkah 0,5 dB, haptic saat melewati 0.
 */
@Composable
private fun BandSlider(
    gainMb: Int,
    freqLabel: String,
    onGainChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val latestGain by rememberUpdatedState(gainMb)
    val latestOnChange by rememberUpdatedState(onGainChange)
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    val description = "Band " + freqLabel + " Hz"
    val stateText = formatBandDb(gainMb) + " dB"

    fun commit(newGain: Int) {
        if (newGain == latestGain) return
        if (newGain == 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        latestOnChange(newGain)
    }

    Canvas(
        modifier = modifier
            .height(170.dp)
            .pointerInput(Unit) {
                val pad = 14.dp.toPx()
                detectTapGestures(
                    onDoubleTap = { commit(0) },
                    onTap = { offset -> commit(yToGainMb(offset.y, size.height.toFloat(), pad)) }
                )
            }
            .pointerInput(Unit) {
                val pad = 14.dp.toPx()
                detectVerticalDragGestures { change, _ ->
                    change.consume()
                    commit(yToGainMb(change.position.y, size.height.toFloat(), pad))
                }
            }
            .semantics {
                contentDescription = description
                stateDescription = stateText
            }
    ) {
        val w = size.width
        val h = size.height
        val pad = 14.dp.toPx()
        val cx = w / 2f
        val centerY = h / 2f
        val top = pad
        val bottom = h - pad
        val thumbY = centerY - (gainMb / EQ_MAX_MB) * ((bottom - top) / 2f)
        val tint = if (gainMb >= 0) CyanAccent else VioletAccent

        drawLine(
            color = trackColor.copy(alpha = 0.6f),
            start = Offset(cx, top),
            end = Offset(cx, bottom),
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = trackColor,
            start = Offset(cx - 9.dp.toPx(), centerY),
            end = Offset(cx + 9.dp.toPx(), centerY),
            strokeWidth = 1.5f.dp.toPx()
        )
        if (gainMb != 0) {
            drawLine(
                color = tint,
                start = Offset(cx, centerY),
                end = Offset(cx, thumbY),
                strokeWidth = 4.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
        val thumbCenter = Offset(cx, thumbY)
        drawCircle(
            color = tint.copy(alpha = if (gainMb != 0) 0.25f else 0.12f),
            radius = 13.dp.toPx(),
            center = thumbCenter
        )
        drawCircle(color = tint, radius = 7.dp.toPx(), center = thumbCenter)
        drawCircle(color = Color.White.copy(alpha = 0.9f), radius = 2.5f.dp.toPx(), center = thumbCenter)
    }
}

@Composable
private fun EqBandPanel(
    gains: List<Int>,
    onBandChange: (band: Int, gainMb: Int) -> Unit
) {
    val freqs = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    val smallStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp)
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth()) {
        EqCurve(gains = gains, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            gains.forEachIndexed { band, gainMb ->
                val freq = freqs.getOrElse(band) { "" }
                val valueColor = when {
                    gainMb == 0 -> neutral
                    gainMb > 0 -> CyanAccent
                    else -> VioletAccent
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        formatBandDb(gainMb),
                        style = smallStyle,
                        color = valueColor,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    BandSlider(
                        gainMb = gainMb,
                        freqLabel = freq,
                        onGainChange = { onBandChange(band, it) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        freq,
                        style = smallStyle,
                        color = neutral,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        Text(
            "Tarik band untuk mengatur. Ketuk dua kali untuk kembali ke 0 dB.",
            style = MaterialTheme.typography.bodySmall,
            color = neutral,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun ToneSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    onValueChange: (Float) -> Unit,
    steps: Int = 0,
    enabled: Boolean = true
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
            steps = steps,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = CyanAccent,
                activeTrackColor = CyanAccent,
                inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            ),
            modifier = Modifier.weight(1f)
        )
        Text(
            valueText,
            style = MaterialTheme.typography.labelMedium,
            color = CyanAccent,
            modifier = Modifier
                .padding(start = 8.dp)
                .background(SurfaceVariantDark, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}