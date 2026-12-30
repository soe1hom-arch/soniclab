/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soniclab.app.BuildConfig
import com.soniclab.app.di.AppContainer
import com.soniclab.app.ui.common.appViewModel
import com.soniclab.app.ui.theme.CyanAccent
import com.soniclab.app.ui.theme.PurpleAccent
import com.soniclab.player.AudioMasteringBridge
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(container: AppContainer, onOpenAbout: () -> Unit, onOpenEqualizer: () -> Unit) {
    val vm: SettingsViewModel = appViewModel { SettingsViewModel(it) }
    val haptic = LocalHapticFeedback.current
    val amoled by vm.amoled.collectAsStateWithLifecycle(initialValue = false)
    val crossfade by vm.crossfadeSeconds.collectAsStateWithLifecycle(initialValue = 0)
    val sleepTimer by vm.sleepTimerMinutes.collectAsStateWithLifecycle(initialValue = 0)
    val aiEnhance by vm.aiEnhanceEnabled.collectAsStateWithLifecycle(initialValue = false)
    val autoNormalize by vm.autoNormalizeEnabled.collectAsStateWithLifecycle(initialValue = false)
    val directOutput by vm.directOutputEnabled.collectAsStateWithLifecycle(initialValue = false)
    val hiRes by vm.hiResOutputEnabled.collectAsStateWithLifecycle(initialValue = false)
    val headroom by vm.headroomDb.collectAsStateWithLifecycle(initialValue = -1.5f)
    val headroomEnabled by vm.headroomEnabled.collectAsStateWithLifecycle(initialValue = true)
    val masteringEnabled by vm.masteringEnabled.collectAsStateWithLifecycle(initialValue = false)
    val masteringThreshold by vm.masteringThresholdDb.collectAsStateWithLifecycle(initialValue = -18f)
    val masteringRatio by vm.masteringRatio.collectAsStateWithLifecycle(initialValue = 2f)
    var thresholdDraft by remember { mutableStateOf(masteringThreshold) }
    var ratioDraft by remember { mutableStateOf(masteringRatio) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            "Pengaturan",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Atur tampilan, suara, dan pemutaran",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        SettingsCard(title = "Tampilan", icon = Icons.Rounded.DarkMode) {
            ToggleRow(
                icon = Icons.Rounded.DarkMode,
                title = "Tema AMOLED",
                subtitle = "Hitam pekat untuk layar OLED",
                checked = amoled,
                onCheckedChange = vm::setAmoled
            )
        }

        SettingsCard(title = "Suara", icon = Icons.Rounded.GraphicEq) {
            ToggleRow(
                icon = Icons.Rounded.AutoAwesome,
                title = if (container.enhancer.isAiModelLoaded) "AI Enhance" else "DSP Leveler",
                subtitle = if (directOutput) {
                    "Nonaktif saat Mode Langsung aktif — nyalakan kembali untuk pemrosesan DSP"
                } else if (container.enhancer.isAiModelLoaded) {
                    "Pemrosesan model AI lokal saat playback"
                } else {
                    "Meratakan level secara adaptif; bukan pemulihan detail atau pengurang noise AI"
                },
                checked = aiEnhance,
                enabled = !directOutput,
                onCheckedChange = vm::setAiEnhance
            )
            RowDivider()
            ToggleRow(
                icon = Icons.Rounded.VolumeUp,
                title = "Auto Normalisasi (ReplayGain)",
                subtitle = "Samakan volume antar-lagu ke -14 LUFS (pengukuran EBU R128)",
                checked = autoNormalize,
                onCheckedChange = vm::setAutoNormalize
            )
            RowDivider()
            ToggleRow(
                icon = Icons.Rounded.GraphicEq,
                title = "Mode Langsung (Direct)",
                subtitle = "Lewati semua efek DSP untuk jalur output paling bersih (semua efek dimatikan)",
                checked = directOutput,
                onCheckedChange = vm::setDirectOutput
            )
            RowDivider()
            ToggleRow(
                icon = Icons.Rounded.AutoAwesome,
                title = "Mastering Dynamics Pro",
                subtitle = if (directOutput) "Tidak aktif saat Mode Langsung digunakan" else "Kompresi stereo-tertaut dengan soft knee dan parallel mix",
                checked = masteringEnabled,
                enabled = !directOutput,
                onCheckedChange = { vm.setMasteringEnabled(it); AudioMasteringBridge.enabled = it }
            )
            if (masteringEnabled && !directOutput) {
                RowDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Threshold", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        ValuePill(String.format(Locale.US, "%.0f dB", thresholdDraft))
                    }
                    Slider(
                        value = thresholdDraft,
                        onValueChange = { thresholdDraft = it; AudioMasteringBridge.thresholdDb = it },
                        onValueChangeFinished = { vm.setMasteringThresholdDb(thresholdDraft) },
                        valueRange = -36f..-6f,
                        colors = accentSliderColors()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Ratio", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        ValuePill(String.format(Locale.US, "%.1f:1", ratioDraft))
                    }
                    Slider(
                        value = ratioDraft,
                        onValueChange = { ratioDraft = it; AudioMasteringBridge.ratio = it },
                        onValueChangeFinished = { vm.setMasteringRatio(ratioDraft) },
                        valueRange = 1f..8f,
                        colors = accentSliderColors()
                    )
                    Text(
                        "Gunakan ringan untuk menjaga dinamika musik. Pengaturan tersimpan otomatis.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        NavCard(
            icon = Icons.Rounded.Tune,
            tint = CyanAccent,
            title = "Equalizer & Efek Suara",
            subtitle = if (directOutput) {
                "Dilewati di Mode Langsung — nonaktifkan Direct untuk memakai efek"
            } else {
                "Bass, 10-band EQ, 3D/8D, reverb, tone & balance"
            },
            onClick = onOpenEqualizer
        )

        SettingsCard(
            title = "Output Audio",
            icon = Icons.Rounded.Speed,
            subtitle = "Kualitas jalur keluaran sebelum dan setelah DSP"
        ) {
            // This requests Android's float output path; it is not a bit-perfect
            // or guaranteed 24-bit hardware-output promise.
            ToggleRow(
                icon = Icons.Rounded.HighQuality,
                title = "Output PCM Float (Direct)",
                subtitle = if (directOutput) {
                    "Meminta jalur PCM float bila perangkat mendukung; bukan jaminan 24-bit bit-perfect"
                } else {
                    "Hanya berlaku di Mode Langsung — nyalakan Mode Langsung untuk mengubahnya"
                },
                checked = hiRes,
                enabled = directOutput,
                onCheckedChange = vm::setHiResOutput
            )
            RowDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp, start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(Icons.Rounded.Speed)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Headroom", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Menurunkan level sebelum EQ. Kompensasi Loudness di Equalizer dapat menaikkannya kembali. Tidak berlaku di Mode Langsung.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                ValuePill(
                    if (!headroomEnabled) "Nonaktif"
                    else if (headroom <= -0.05f) String.format(Locale.US, "%.1f dB", headroom) else "0 dB"
                )
            }
            ToggleRow(
                icon = Icons.Rounded.Speed,
                title = "Aktifkan Headroom",
                subtitle = "Nilai slider disimpan saat dinonaktifkan.",
                checked = headroomEnabled,
                onCheckedChange = vm::setHeadroomEnabled
            )
            Slider(
                value = headroom,
                onValueChange = vm::setHeadroom,
                valueRange = -3f..0f,
                enabled = headroomEnabled,
                colors = accentSliderColors()
            )
        }

        Text(
            text = "Pemroses lokal: " + container.enhancer.displayName,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 4.dp)
        )

        SettingsCard(title = "Pemutaran", icon = Icons.Rounded.PlayArrow) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(Icons.Rounded.SwapHoriz)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Fade Antar Lagu", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Fade-out lagu lama lalu fade-in lagu berikutnya; belum overlap dua lagu",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                ValuePill(if (crossfade == 0) "Mati" else crossfade.toString() + " dtk")
            }
            Slider(
                value = crossfade.toFloat(),
                onValueChange = { vm.setCrossfade(it.roundToInt()) },
                valueRange = 0f..12f,
                steps = 11,
                colors = accentSliderColors()
            )

            RowDivider()

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(Icons.Rounded.Timer)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Sleep Timer", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (sleepTimer > 0) {
                            "Aktif — musik berhenti setelah " + sleepTimer + " menit"
                        } else {
                            "Hentikan musik otomatis setelah waktu tertentu"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0 to "Mati", 15 to "15 m", 30 to "30 m", 45 to "45 m", 60 to "60 m", 90 to "90 m")
                    .forEach { (minutes, label) ->
                        OptionChip(
                            label = label,
                            selected = sleepTimer == minutes,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                vm.setSleepTimer(minutes)
                            }
                        )
                    }
            }
        }

        NavCard(
            icon = Icons.Rounded.Info,
            tint = PurpleAccent,
            title = "Tentang Aplikasi & Developer",
            subtitle = "Versi, fitur, dan informasi pengembang",
            onClick = onOpenAbout
        )

        Spacer(Modifier.height(8.dp))
        Text(
            "SonicLab v" + BuildConfig.VERSION_NAME + " — sepenuhnya offline",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp, bottom = 16.dp)
        )
    }
}

@Composable
private fun Modifier.cardSurface(): Modifier {
    val shape = RoundedCornerShape(24.dp)
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    return this
        .clip(shape)
        .background(
            Brush.verticalGradient(
                listOf(surfaceVariant.copy(alpha = 0.5f), surfaceVariant.copy(alpha = 0.25f))
            )
        )
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), shape)
}

@Composable
private fun accentSliderColors() = SliderDefaults.colors(
    thumbColor = CyanAccent,
    activeTrackColor = CyanAccent,
    inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
)

@Composable
private fun IconBadge(icon: ImageVector, tint: Color = CyanAccent) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun ValuePill(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = CyanAccent,
        modifier = Modifier
            .background(CyanAccent.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

@Composable
private fun RowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 4.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
    )
}

@Composable
private fun SettingsCard(
    title: String,
    icon: ImageVector,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .cardSurface()
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 4.dp, height = 16.dp)
                    .clip(CircleShape)
                    .background(CyanAccent)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 6.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        )

        Spacer(Modifier.height(8.dp))
        Text(
            "SonicLab v${BuildConfig.VERSION_NAME} — About App",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant

        )
        content()
    }
}

@Composable
private fun NavCard(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .cardSurface()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(icon, tint)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun OptionChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val borderColor = if (selected) CyanAccent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val background = if (selected) CyanAccent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) CyanAccent else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .clip(shape)
            .background(background)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp)
    )
}

@Composable
private fun ToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onCheckedChange(it)
                }
            )
            .padding(horizontal = 4.dp, vertical = 10.dp)
            .alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(icon)
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}