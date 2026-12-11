/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.app.ui.screens

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soniclab.app.di.AppContainer
import com.soniclab.app.ui.common.AlbumArt
import com.soniclab.app.ui.common.appViewModel
import com.soniclab.app.ui.theme.CyanAccent
import com.soniclab.app.ui.theme.PurpleAccent
import com.soniclab.core.model.Track
import com.soniclab.core.permission.AudioPermissions
import com.soniclab.core.util.TimeFormat
import kotlinx.coroutines.launch

private enum class LibraryTab(val label: String) {
    TRACKS("Lagu"),
    ALBUMS("Album"),
    ARTISTS("Artis")
}

private enum class SortMode(val label: String) {
    DEFAULT("Bawaan"),
    TITLE("Judul"),
    ARTIST("Artis"),
    DURATION("Durasi"),
    NEWEST("Terbaru")
}

private fun sortTracks(list: List<Track>, mode: SortMode): List<Track> = when (mode) {
    SortMode.DEFAULT -> list
    SortMode.TITLE -> list.sortedBy { it.title.lowercase() }
    SortMode.ARTIST -> list.sortedWith(
        compareBy<Track>({ it.artist.lowercase() }, { it.title.lowercase() })
    )
    SortMode.DURATION -> list.sortedByDescending { it.durationMs }
    SortMode.NEWEST -> list.sortedByDescending { it.dateAddedMs }
}

@Composable
private fun Modifier.cardSurface(radius: Int = 20): Modifier {
    val shape = RoundedCornerShape(radius.dp)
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
fun LibraryScreen(
    container: AppContainer,
    onOpenPlayer: () -> Unit,
    onOpenStudio: (Track) -> Unit
) {
    val vm: LibraryViewModel = appViewModel { LibraryViewModel(it) }
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val isLoading by vm.isLoading.collectAsStateWithLifecycle()
    val libraryError by vm.libraryError.collectAsStateWithLifecycle()
    val playerState by container.playerController.uiState.collectAsStateWithLifecycle()
    val recentIds by vm.recentTrackIds.collectAsStateWithLifecycle(initialValue = emptyList())
    var tab by remember { mutableStateOf(LibraryTab.TRACKS) }
    var originTab by remember { mutableStateOf(LibraryTab.ALBUMS) }
    val selection = vm.selectionLabel()
    val context = LocalContext.current
    val query = vm.query

    BackHandler(enabled = selection != null) {
        vm.clearSelection()
        tab = originTab
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(CyanAccent.copy(alpha = 0.12f), Color.Transparent)
                )
            )
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Pustaka",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (tracks.isEmpty()) "Belum ada lagu" else tracks.size.toString() + " lagu",
                    style = MaterialTheme.typography.labelMedium,
                    color = CyanAccent,
                    modifier = Modifier
                        .background(CyanAccent.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = vm::onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                placeholder = {
                    Text(
                        when (tab) {
                            LibraryTab.TRACKS -> "Cari lagu, artis, atau album"
                            LibraryTab.ALBUMS -> "Cari album"
                            LibraryTab.ARTISTS -> "Cari artis"
                        }
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = CyanAccent) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { vm.onQueryChange("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "Hapus pencarian")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CyanAccent,
                    cursorColor = CyanAccent,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                )
            )
            Spacer(Modifier.height(10.dp))
            TabPills(selected = tab, onSelect = { tab = it })
            Spacer(Modifier.height(6.dp))
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                isLoading && tracks.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CyanAccent)
                }
                libraryError != null && tracks.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        libraryError.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                    if (!container.libraryRepository.hasAccess()) {
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                (context as? Activity)?.let { AudioPermissions.openAppSettings(it) }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CyanAccent,
                                contentColor = Color.Black
                            )
                        ) {
                            Text("Buka Pengaturan & Izinkan Audio")
                        }
                    }
                }
                else -> when (tab) {
                    LibraryTab.TRACKS -> TracksTab(
                        vm = vm,
                        allTracks = tracks,
                        favorites = favorites,
                        selection = selection,
                        currentTrack = playerState.currentTrack,
                        recentIds = recentIds,
                        onOpenPlayer = onOpenPlayer,
                        onOpenStudio = onOpenStudio,
                        onBackFromSelection = {
                            vm.clearSelection()
                            tab = originTab
                        },
                        onPlayNext = {
                            val sent = container.playerController.addToQueueNext(it)
                            val message = when {
                                !sent -> "Pemutar belum siap"
                                playerState.shuffleEnabled -> "Ditambahkan; urutan mengikuti mode acak"
                                else -> "Akan diputar berikutnya"
                            }
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        },
                        onAddToQueue = {
                            val sent = container.playerController.addToQueueEnd(it)
                            Toast.makeText(
                                context,
                                if (sent) "Ditambahkan ke antrean" else "Pemutar belum siap",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    LibraryTab.ALBUMS -> AlbumsTab(vm, query) { albumId ->
                        vm.onQueryChange("")
                        vm.selectAlbum(albumId)
                        originTab = LibraryTab.ALBUMS
                        tab = LibraryTab.TRACKS
                    }
                    LibraryTab.ARTISTS -> ArtistsTab(vm, query) { name ->
                        vm.onQueryChange("")
                        vm.selectArtist(name)
                        originTab = LibraryTab.ARTISTS
                        tab = LibraryTab.TRACKS
                    }
                }
            }
        }
    }
}

@Composable
private fun TabPills(selected: LibraryTab, onSelect: (LibraryTab) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f), shape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        LibraryTab.entries.forEach { item ->
            val active = item == selected
            Text(
                item.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                color = if (active) CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (active) CyanAccent.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(item) }
                    .padding(vertical = 9.dp)
            )
        }
    }
}

@Composable
private fun SortChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val borderColor = if (selected) CyanAccent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(shape)
            .background(if (selected) CyanAccent.copy(alpha = 0.14f) else Color.Transparent)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

@Composable
private fun TracksTab(
    vm: LibraryViewModel,
    allTracks: List<Track>,
    favorites: Set<Long>,
    selection: String?,
    currentTrack: Track?,
    recentIds: List<Long>,
    onOpenPlayer: () -> Unit,
    onOpenStudio: (Track) -> Unit,
    onBackFromSelection: () -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit
) {
    val query = vm.query
    var sortMode by remember { mutableStateOf(SortMode.DEFAULT) }
    val baseList = remember(allTracks, query, selection) { vm.visibleTracks() }
    val list = remember(baseList, sortMode) { sortTracks(baseList, sortMode) }
    val recentTracks = remember(recentIds, allTracks) { vm.recentTracks(recentIds) }
    val currentTrackId = currentTrack?.id
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showExtras = selection == null && query.isBlank()

    val headerCount = 1 + (if (selection != null) 1 else 0)
    val currentIndex = remember(list, currentTrackId) {
        currentTrackId?.let { id -> list.indexOfFirst { it.id == id } } ?: -1
    }
    val targetItem = currentIndex + headerCount
    val currentVisible by remember(targetItem) {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.any { it.index == targetItem } }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (showExtras && recentTracks.isNotEmpty()) {
                        Text(
                            "Terakhir Diputar",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            recentTracks.take(8).forEach { recent ->
                                Column(
                                    modifier = Modifier
                                        .width(112.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(role = Role.Button) {
                                            vm.play(listOf(recent), 0)
                                            onOpenPlayer()
                                        }
                                ) {
                                    AlbumArt(
                                        albumId = recent.albumId,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                    )
                                    Text(
                                        recent.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 6.dp)
                                    )
                                    Text(
                                        recent.artist,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    if (showExtras && currentTrack != null) {
                        val nowShape = RoundedCornerShape(18.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(nowShape)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(CyanAccent.copy(alpha = 0.20f), PurpleAccent.copy(alpha = 0.12f))
                                    )
                                )
                                .border(1.dp, CyanAccent.copy(alpha = 0.35f), nowShape)
                                .clickable(role = Role.Button, onClick = onOpenPlayer)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AlbumArt(
                                albumId = currentTrack.albumId,
                                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp))
                            )
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(
                                    "SEDANG DIPUTAR",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = CyanAccent
                                )
                                Text(
                                    currentTrack.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    currentTrack.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                Icons.Rounded.PlayCircle,
                                contentDescription = "Buka pemutar",
                                tint = CyanAccent,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                    if (list.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    vm.play(list, 0)
                                    onOpenPlayer()
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CyanAccent,
                                    contentColor = Color.Black
                                )
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Putar Semua")
                            }
                            OutlinedButton(
                                onClick = {
                                    vm.play(list.shuffled(), 0)
                                    onOpenPlayer()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Acak")
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Urutkan",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            SortMode.entries.forEach { mode ->
                                SortChip(
                                    label = mode.label,
                                    selected = sortMode == mode,
                                    onClick = { sortMode = mode }
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                    }
                }
            }
            if (selection != null) {
                item(key = "selection") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button, onClick = onBackFromSelection)
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Kembali",
                            tint = CyanAccent
                        )
                        Text(
                            "  " + selection,
                            style = MaterialTheme.typography.titleMedium,
                            color = CyanAccent,
                            maxLines = 1
                        )
                    }
                }
            }
            if (list.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.Rounded.MusicNote,
                        title = if (selection != null) "Tidak ada lagu" else "Tidak ada hasil",
                        subtitle = if (selection != null) {
                            "Belum ada lagu untuk pilihan ini."
                        } else if (query.isNotBlank()) {
                            "Tidak ditemukan untuk '" + query + "'."
                        } else {
                            "Pustaka audio kosong. Izinkan akses audio untuk memindai lagu."
                        }
                    )
                }
            } else {
                items(list, key = { it.id }) { track ->
                    TrackRow(
                        track = track,
                        isFavorite = track.id in favorites,
                        isCurrent = track.id == currentTrackId,
                        onClick = {
                            vm.play(list, list.indexOf(track))
                            onOpenPlayer()
                        },
                        onFavorite = { vm.toggleFavorite(track.id) },
                        onOpenStudio = { onOpenStudio(track) },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) }
                    )
                }
            }
        }

        if (currentIndex >= 0 && !currentVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .size(52.dp)
                    .shadow(8.dp, CircleShape)
                    .clip(CircleShape)
                    .background(CyanAccent)
                    .clickable(role = Role.Button) {
                        scope.launch { listState.animateScrollToItem(targetItem) }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.GraphicEq,
                    contentDescription = "Ke lagu yang sedang diputar",
                    tint = Color.Black
                )
            }
        }
    }
}

@Composable
private fun EmptyState(icon: ImageVector, title: String, subtitle: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .background(
                    Brush.radialGradient(listOf(CyanAccent.copy(alpha = 0.22f), Color.Transparent)),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = CyanAccent.copy(alpha = 0.8f)
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun AlbumsTab(vm: LibraryViewModel, query: String, onSelect: (Long) -> Unit) {
    val allAlbums = vm.albums
    val albums = remember(allAlbums, query) {
        if (query.isBlank()) allAlbums
        else allAlbums.filter {
            it.name.contains(query, ignoreCase = true) || it.artist.contains(query, ignoreCase = true)
        }
    }
    if (albums.isEmpty()) {
        EmptyState(
            Icons.Rounded.LibraryMusic,
            if (query.isBlank()) "Tidak ada album" else "Tidak ada hasil",
            if (query.isBlank()) "Pustaka kosong atau belum ada izin audio." else "Tidak ditemukan untuk '" + query + "'."
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(albums, key = { it.albumId }) { album ->
            Column(
                modifier = Modifier
                    .cardSurface(18)
                    .clickable(role = Role.Button) { onSelect(album.albumId) }
                    .padding(8.dp)
            ) {
                AlbumArt(
                    albumId = album.albumId,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp))
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    album.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    album.artist + " • " + album.tracks.size + " lagu",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun ArtistsTab(vm: LibraryViewModel, query: String, onSelect: (String) -> Unit) {
    val allArtists = vm.artists
    val artists = remember(allArtists, query) {
        if (query.isBlank()) allArtists
        else allArtists.filter { it.name.contains(query, ignoreCase = true) }
    }
    if (artists.isEmpty()) {
        EmptyState(
            Icons.Rounded.Person,
            if (query.isBlank()) "Tidak ada artis" else "Tidak ada hasil",
            if (query.isBlank()) "Pustaka kosong atau belum ada izin audio." else "Tidak ditemukan untuk '" + query + "'."
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(artists, key = { it.name }) { artist ->
            val initial = artist.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .cardSurface(18)
                    .clickable(role = Role.Button) { onSelect(artist.name) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(CyanAccent, PurpleAccent))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        initial,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(
                        artist.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        artist.tracks.size.toString() + " lagu",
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
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun TrackRow(
    track: Track,
    isFavorite: Boolean,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onFavorite: () -> Unit,
    onOpenStudio: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var menuOpen by remember { mutableStateOf(false) }
    val rowShape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(if (isCurrent) CyanAccent.copy(alpha = 0.12f) else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuOpen = true
                }
            )
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AlbumArt(
            albumId = track.albumId,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp))
        )
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCurrent) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = "Sedang Diputar",
                        tint = CyanAccent,
                        modifier = Modifier.padding(end = 4.dp).size(18.dp)
                    )
                }
                Text(
                    track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isCurrent) CyanAccent else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isFavorite) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = "Favorit",
                        tint = CyanAccent,
                        modifier = Modifier.padding(start = 6.dp).size(14.dp)
                    )
                }
            }
            Text(
                track.artist + " • " + TimeFormat.formatDuration(track.durationMs),
                style = MaterialTheme.typography.bodyMedium,
                color = if (isCurrent) CyanAccent.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = { menuOpen = true }) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Lainnya",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (menuOpen) {
        ModalBottomSheet(onDismissRequest = { menuOpen = false }) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AlbumArt(
                        albumId = track.albumId,
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))
                    )
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(
                            track.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            track.artist + " • " + TimeFormat.formatDuration(track.durationMs),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                TrackAction(Icons.Rounded.SkipNext, "Putar Berikutnya") { menuOpen = false; onPlayNext() }
                TrackAction(Icons.Rounded.QueueMusic, "Tambahkan ke Antrean") { menuOpen = false; onAddToQueue() }
                TrackAction(
                    if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    if (isFavorite) "Hapus dari Favorit" else "Tambahkan ke Favorit"
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuOpen = false
                    onFavorite()
                }
                TrackAction(Icons.Rounded.GraphicEq, "Buka di Studio (Offline)") { menuOpen = false; onOpenStudio() }
            }
        }
    }
}

@Composable
private fun TrackAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = CyanAccent)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 20.dp))
    }
}