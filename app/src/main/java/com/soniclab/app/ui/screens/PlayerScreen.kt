/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.ui.screens

import android.content.Intent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soniclab.app.di.AppContainer
import com.soniclab.app.ui.common.AlbumArt
import com.soniclab.app.ui.common.appViewModel
import com.soniclab.app.ui.theme.CyanAccent
import com.soniclab.app.ui.theme.PurpleAccent
import com.soniclab.core.model.Track
import com.soniclab.core.util.TimeFormat
import com.soniclab.player.QueueEntry
import com.soniclab.player.SpatialAudioProcessor
import com.soniclab.player.SpatialState
import com.soniclab.visualizer.SpectrumVisualizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private enum class PlayerSheet { Speed, Spatial, Timer, Queue }

private const val SWIPE_TRACK_THRESHOLD_PX = 120f
private const val SWIPE_CLOSE_THRESHOLD_PX = 240f

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PlayerScreen(container: AppContainer, onOpenEqualizer: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val vm: PlayerViewModel = appViewModel { PlayerViewModel(it) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val spectrum by vm.spectrum.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val sleepTimer by vm.sleepTimerMinutes.collectAsStateWithLifecycle(initialValue = 0)
    val spatialState by vm.spatialState.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }

    val track = state.currentTrack
    val isFavorite = track != null && track.id in favorites

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        CyanAccent.copy(alpha = 0.20f),
                        PurpleAccent.copy(alpha = 0.10f),
                        Color.Transparent
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp)
                .pointerInput(Unit) {
                    var dragY = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dragY = 0f },
                        onDragEnd = { if (dragY > SWIPE_CLOSE_THRESHOLD_PX) onClose() },
                        onVerticalDrag = { _, delta -> dragY += delta }
                    )
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Tutup pemutar")
                }
                Text(
                    when {
                        track == null -> "PEMUTAR"
                        state.isBuffering -> "MEMUAT"
                        state.isPlaying -> "SEDANG DIPUTAR"
                        else -> "TIDAK DIPUTAR"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.isPlaying) CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant
                )
                IconButton(
                    enabled = track != null,
                    onClick = { track?.let { shareTrack(context, it) } }
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = "Bagikan")
                }
            }

            // Sampul mengambil sisa tinggi layar, sehingga kontrol tidak pernah
            // bergeser atau keluar layar di perangkat berukuran apa pun.
            BoxWithConstraints(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                val coverSize = min(maxWidth.value, maxHeight.value).coerceAtLeast(120f).dp
                val coverShape = RoundedCornerShape(28.dp)
                val scale by animateFloatAsState(
                    targetValue = if (state.isPlaying) 1f else 0.9f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessLow
                    ),
                    label = "coverScale"
                )
                val glowAlpha by animateFloatAsState(
                    targetValue = if (state.isPlaying) 0.30f else 0.10f,
                    label = "coverGlow"
                )
                Box(
                    modifier = Modifier
                        .size(coverSize)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .requiredSize(coverSize * 1.3f)
                            .background(
                                Brush.radialGradient(
                                    listOf(CyanAccent.copy(alpha = glowAlpha), Color.Transparent)
                                ),
                                CircleShape
                            )
                    )
                    Surface(
                        modifier = Modifier
                            .size(coverSize)
                            .shadow(20.dp, coverShape)
                            .pointerInput(Unit) {
                                var dragX = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { dragX = 0f },
                                    onDragEnd = {
                                        when {
                                            dragX < -SWIPE_TRACK_THRESHOLD_PX -> vm.next()
                                            dragX > SWIPE_TRACK_THRESHOLD_PX -> vm.previous()
                                        }
                                    },
                                    onHorizontalDrag = { _, delta -> dragX += delta }
                                )
                            },
                        shape = coverShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(
                            1.5f.dp,
                            Brush.linearGradient(
                                listOf(CyanAccent.copy(alpha = 0.7f), PurpleAccent.copy(alpha = 0.7f))
                            )
                        ),
                        tonalElevation = 2.dp
                    ) {
                        AlbumArt(
                            albumId = track?.albumId ?: -1L,
                            modifier = Modifier.fillMaxSize().clip(coverShape)
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track?.title ?: "Tidak Ada yang Diputar",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.fillMaxWidth().basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Text(
                        track?.artist ?: "Pilih lagu dari pustaka Anda",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        track?.album.orEmpty().ifBlank { " " },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    enabled = track != null,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        track?.let { vm.toggleFavorite(it.id) }
                    }
                ) {
                    Icon(
                        if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isFavorite) "Hapus dari favorit" else "Tambahkan ke favorit",
                        tint = if (isFavorite) CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Slot dengan tinggi tetap agar lencana format tidak menggeser tata letak.
            Row(
                modifier = Modifier.fillMaxWidth().height(32.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.audioInfo?.let { info ->
                    val parts = buildList {
                        add(info.codec)
                        if (info.sampleRateHz > 0) {
                            add(String.format(Locale.US, "%.1f kHz", info.sampleRateHz / 1000f))
                        }
                        add(info.bitDepth)
                        if (info.channels > 0) add(if (info.channels == 1) "Mono" else "Stereo")
                    }
                    val hiRes = info.sampleRateHz > 48000 ||
                        info.bitDepth.startsWith("24") ||
                        info.bitDepth.startsWith("32") ||
                        info.bitDepth.startsWith("Float")
                    if (hiRes) {
                        FormatBadge("HI-RES", highlighted = true)
                    }
                    FormatBadge(parts.joinToString(" • "), highlighted = false)
                }
            }

            SpectrumVisualizer(buckets = spectrum, modifier = Modifier.height(40.dp))

            SeekBar(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                onSeek = { vm.seekTo(it) }
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ToggleIconButton(
                    active = state.shuffleEnabled,
                    onClick = { vm.setShuffle(!state.shuffleEnabled) }
                ) { tint ->
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = if (state.shuffleEnabled) "Acak aktif" else "Acak mati",
                        tint = tint
                    )
                }
                IconButton(onClick = { vm.previous() }) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Sebelumnya", modifier = Modifier.size(42.dp))
                }
                FilledIconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.togglePlayPause()
                    },
                    modifier = Modifier.size(76.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = CyanAccent,
                        contentColor = Color.Black
                    )
                ) {
                    Icon(
                        if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "Jeda" else "Putar",
                        modifier = Modifier.size(46.dp)
                    )
                }
                IconButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.next()
                }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Berikutnya", modifier = Modifier.size(42.dp))
                }
                ToggleIconButton(
                    active = state.repeatEnabled,
                    onClick = { vm.cycleRepeat() }
                ) { tint ->
                    Icon(
                        if (state.repeatOne) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = when {
                            state.repeatOne -> "Ulangi satu lagu"
                            state.repeatAll -> "Ulangi semua lagu"
                            else -> "Ulangi mati"
                        },
                        tint = tint
                    )
                }
            }

            val shortcutShape = RoundedCornerShape(20.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .clip(shortcutShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f), shortcutShape)
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                ShortcutButton(Icons.Rounded.Equalizer, "Equalizer", false, onOpenEqualizer)
                ShortcutButton(Icons.Rounded.Speed, "Kecepatan", abs(state.playbackSpeed - 1f) > 0.01f) { sheet = PlayerSheet.Speed }
                ShortcutButton(Icons.Rounded.SurroundSound, "Spasial", spatialState.enabled) { sheet = PlayerSheet.Spatial }
                ShortcutButton(Icons.Rounded.Timer, "Timer", sleepTimer > 0) { sheet = PlayerSheet.Timer }
                ShortcutButton(Icons.Rounded.QueueMusic, "Antrean", state.upcomingQueue.isNotEmpty()) { sheet = PlayerSheet.Queue }
            }
        }
    }

    sheet?.let { current ->
        ModalBottomSheet(onDismissRequest = { sheet = null }) {
            if (current == PlayerSheet.Queue) {
                QueueSheet(state.upcomingQueue, state.shuffleEnabled, vm)
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp)
                        .navigationBarsPadding()
                        .padding(bottom = 16.dp)
                ) {
                    when (current) {
                        PlayerSheet.Speed -> SpeedSheet(state.playbackSpeed, vm, haptic)
                        PlayerSheet.Spatial -> SpatialSheet(spatialState, vm, haptic)
                        PlayerSheet.Timer -> TimerSheet(sleepTimer, haptic) { vm.setSleepTimer(it) }
                        PlayerSheet.Queue -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun FormatBadge(text: String, highlighted: Boolean) {
    val shape = RoundedCornerShape(10.dp)
    val color = if (highlighted) CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(shape)
            .background(color.copy(alpha = if (highlighted) 0.16f else 0.10f))
            .border(1.dp, color.copy(alpha = if (highlighted) 0.6f else 0.25f), shape)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

/**
 * Seek bar kustom: seek hanya dikirim saat jari diangkat atau saat diketuk,
 * sehingga menggeser tidak memicu seek berulang. Waktu mengikuti jari.
 */
@Composable
private fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val duration = max(durationMs, 1L)
    val shownFraction = dragFraction ?: (positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    val shownMs = (shownFraction * duration).toLong()
    val remainingMs = (durationMs - shownMs).coerceAtLeast(0L)
    val latestOnSeek by rememberUpdatedState(onSeek)
    val thumbRadius by animateDpAsState(
        targetValue = if (dragFraction != null) 11.dp else 7.dp,
        label = "seekThumb"
    )
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
    val description = TimeFormat.formatDuration(positionMs) + " dari " + TimeFormat.formatDuration(durationMs)

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .pointerInput(duration) {
                    detectTapGestures { offset ->
                        val f = (offset.x / size.width).coerceIn(0f, 1f)
                        latestOnSeek((f * duration).toLong())
                    }
                }
                .pointerInput(duration) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragFraction = (offset.x / size.width).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            dragFraction?.let { latestOnSeek((it * duration).toLong()) }
                            dragFraction = null
                        },
                        onDragCancel = { dragFraction = null },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                        }
                    )
                }
                .semantics {
                    contentDescription = "Posisi lagu"
                    stateDescription = description
                }
        ) {
            val pad = 12.dp.toPx()
            val startX = pad
            val endX = size.width - pad
            val y = size.height / 2f
            val x = startX + (endX - startX) * shownFraction
            drawLine(
                color = trackColor,
                start = Offset(startX, y),
                end = Offset(endX, y),
                strokeWidth = 5.dp.toPx(),
                cap = StrokeCap.Round
            )
            if (x > startX) {
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(CyanAccent, PurpleAccent),
                        startX = startX,
                        endX = endX
                    ),
                    start = Offset(startX, y),
                    end = Offset(x, y),
                    strokeWidth = 5.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
            drawCircle(
                color = CyanAccent.copy(alpha = 0.25f),
                radius = thumbRadius.toPx() * 1.8f,
                center = Offset(x, y)
            )
            drawCircle(color = Color.White, radius = thumbRadius.toPx(), center = Offset(x, y))
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                TimeFormat.formatDuration(shownMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "-" + TimeFormat.formatDuration(remainingMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ToggleIconButton(
    active: Boolean,
    onClick: () -> Unit,
    content: @Composable (tint: Color) -> Unit
) {
    val tint = if (active) CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant
    IconButton(
        onClick = onClick,
        modifier = Modifier.background(
            if (active) CyanAccent.copy(alpha = 0.16f) else Color.Transparent,
            CircleShape
        )
    ) {
        content(tint)
    }
}

@Composable
private fun ShortcutButton(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    val tint = if (active) CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .clip(shape)
            .background(if (active) CyanAccent.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = tint)
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
    }
}

@Composable
private fun SheetChip(label: String, selected: Boolean, onClick: () -> Unit) {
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

private fun speedLabel(speed: Float): String =
    String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.') + "×"

@Composable
private fun SpeedSheet(speed: Float, vm: PlayerViewModel, haptic: HapticFeedback) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Kecepatan pemutaran",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        Text(
            speedLabel(speed),
            style = MaterialTheme.typography.titleMedium,
            color = CyanAccent
        )
    }
    Slider(
        value = speed.coerceIn(0.25f, 3f),
        onValueChange = { vm.previewSpeed(it) },
        onValueChangeFinished = { vm.persistSpeed(speed) },
        valueRange = 0.25f..3f,
        colors = SliderDefaults.colors(
            thumbColor = CyanAccent,
            activeTrackColor = CyanAccent,
            inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        )
    )
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { preset ->
            SheetChip(
                label = speedLabel(preset),
                selected = abs(speed - preset) < 0.01f,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    vm.setSpeed(preset)
                }
            )
        }
    }
}

@Composable
private fun SpatialSheet(state: SpatialState, vm: PlayerViewModel, haptic: HapticFeedback) {
    Text(
        "Audio spasial",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
    if (state.mode == SpatialAudioProcessor.MODE_CUSTOM) {
        Text(
            "Kombinasi khusus diatur di Equalizer",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        Text(
            "Gunakan headphone untuk HRTF dan 8D",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Spacer(Modifier.height(10.dp))
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(
            SpatialAudioProcessor.MODE_OFF to "Mati",
            SpatialAudioProcessor.MODE_3D to "3D",
            SpatialAudioProcessor.MODE_8D to "8D",
            SpatialAudioProcessor.MODE_3D_8D to "3D + 8D",
            SpatialAudioProcessor.MODE_SURROUND to "Surround",
            SpatialAudioProcessor.MODE_HRTF to "HRTF",
            SpatialAudioProcessor.MODE_HRTF_8D to "HRTF + 8D"
        ).forEach { (mode, label) ->
            SheetChip(
                label = label,
                selected = state.mode == mode,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.selectSpatialMode(mode)
                }
            )
        }
    }
}

@Composable
private fun TimerSheet(current: Int, haptic: HapticFeedback, onSelect: (Int) -> Unit) {
    Text(
        "Sleep timer",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
    Text(
        if (current > 0) "Aktif — musik berhenti setelah " + current + " menit" else "Pemutaran tidak dibatasi waktu",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(10.dp))
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(0 to "Mati", 15 to "15 m", 30 to "30 m", 45 to "45 m", 60 to "60 m", 90 to "90 m")
            .forEach { (minutes, label) ->
                SheetChip(
                    label = label,
                    selected = current == minutes,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSelect(minutes)
                    }
                )
            }
    }
}

@Composable
private fun QueueSheet(upcoming: List<QueueEntry>, shuffleEnabled: Boolean, vm: PlayerViewModel) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 480.dp)
            .padding(horizontal = 24.dp)
            .navigationBarsPadding()
            .padding(bottom = 16.dp)
    ) {
        item {
            Text(
                "Antrean berikutnya",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            if (shuffleEnabled) {
                Text(
                    "Urutan acak aktif",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (upcoming.isEmpty()) {
                Text(
                    "Tidak ada lagu berikutnya dalam urutan saat ini.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        }
        itemsIndexed(upcoming, key = { _, entry -> entry.index }) { position, entry ->
            val item = entry.track
            val absoluteIndex = entry.index
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) { vm.playQueueAt(absoluteIndex) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(CyanAccent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.MusicNote,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = CyanAccent
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        item.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!shuffleEnabled) {
                    IconButton(onClick = { vm.moveQueueItem(absoluteIndex, absoluteIndex - 1) }, enabled = position > 0) {
                        Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Naik")
                    }
                    IconButton(onClick = { vm.moveQueueItem(absoluteIndex, absoluteIndex + 1) }, enabled = position < upcoming.lastIndex) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Turun")
                    }
                }
            }
        }
    }
}

// Membagikan detail lagu sebagai teks; berkas audionya tidak dilampirkan.
private fun shareTrack(context: android.content.Context, track: Track) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(
            Intent.EXTRA_TEXT,
            "Sedang mendengarkan " + track.title + " — " + track.artist + " di SonicLab"
        )
    }
    context.startActivity(Intent.createChooser(send, "Bagikan lagu").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}