/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.soniclab.analyzer.R128Meter
import com.soniclab.analyzer.PcmReader
import com.soniclab.core.model.Track
import com.soniclab.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.ln
import kotlin.math.pow

private const val TAG = "PlayerController"

class PlayerController(
    private val context: Context,
    private val settingsRepository: SettingsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private var controllerConnection: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    private var pendingPlayback: Pair<List<Track>, Int>? = null
    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()
    private var tickerJob: Job? = null
    private var pitchSemitones: Float = 0f
    private var requestedSpeed: Float = 1f
    private var crossfadeMs: Long = 0L
    private var fadeJob: Job? = null
    private val sleepTimer = SleepTimer(scope, onFinished = { controller?.pause() })
    val sleepTimerMinutes: StateFlow<Int> = sleepTimer.minutes
    private var recoveredEndedMediaId: String? = null

    private val sessionListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            Log.i(TAG, "MediaSession disconnected — rebinding")
            if (this@PlayerController.controller !== controller) return
            runCatching { controller.removeListener(playerListener) }
            runCatching { controller.release() }
            this@PlayerController.controller = null
            scope.launch {
                delay(300L)
                if (this@PlayerController.controller == null) bind()
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) {
                fadeJob?.cancel()
                fadeJob = null
                controller?.volume = 1f
            }
            _uiState.value = _uiState.value.copy(isPlaying = isPlaying)
            updateTicker(isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                val c = controller
                val mediaId = c?.currentMediaItem?.mediaId
                if (c != null && c.playWhenReady && c.hasNextMediaItem() && mediaId != null && mediaId != recoveredEndedMediaId) {
                    recoveredEndedMediaId = mediaId
                    c.seekToNextMediaItem()
                    c.play()
                }
            }
            val playing = playbackState == Player.STATE_READY
            _uiState.value = _uiState.value.copy(
                isPlaying = playing && (controller?.playWhenReady == true),
                isBuffering = playbackState == Player.STATE_BUFFERING
            )
            updateTicker(_uiState.value.isPlaying)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            recoveredEndedMediaId = null
            mediaItem?.mediaId?.toLongOrNull()?.let { trackId ->
                scope.launch(Dispatchers.IO) { settingsRepository.recordRecentlyPlayed(trackId) }
            }
            fadeJob?.cancel()
            fadeJob = null
            if (crossfadeMs > 0) {
                scope.launch {
                    controller?.volume = 0f
                    fadeVolume(from = 0f, to = 1f)
                }
            }
            if (autoNormalize) {
                val uri = mediaItem?.localConfiguration?.uri
                scope.launch(Dispatchers.IO) {
                    val gain = computeReplayGainDb(uri)
                    AudioGainBridge.autoGainDb = if (autoNormalize) gain ?: 0f else 0f
                }
            }
            syncFromController()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _uiState.value = _uiState.value.copy(repeatMode = repeatMode)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _uiState.value = _uiState.value.copy(shuffleEnabled = shuffleModeEnabled)
            syncFromController()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            syncFromController()
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            _uiState.value = _uiState.value.copy(
                playbackSpeed = playbackParameters.speed,
                playbackPitch = semitonesFromPitch(playbackParameters.pitch)
            )
        }

        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            syncFormatFromController()
        }
    }

    fun bind() {
        if (controller != null || controllerConnection != null) return
        val sessionToken = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, sessionToken)
            .setListener(sessionListener)
            .buildAsync()
        controllerConnection = future
        future.addListener({
            if (controllerConnection !== future) return@addListener
            controllerConnection = null
            try {
                val connected = future.get()
                controller = connected
                connected.addListener(playerListener)

                // syncFromController() menimpa pitchSemitones dengan nilai pemutar saat ini,
                // jadi simpan dulu pitch yang diminta (hasil pemulihan setelan).
                val desiredPitch = pitchSemitones
                syncFromController()
                pitchSemitones = desiredPitch
                applyPlaybackParameters(requestedSpeed, pitchFactor())

                val pending = pendingPlayback
                if (pending != null) {
                    pendingPlayback = null
                    startQueue(connected, pending.first, pending.second)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to connect to PlaybackService", e)
                if (pendingPlayback != null) {
                    scope.launch {
                        delay(750L)
                        if (controller == null && controllerConnection == null) bind()
                    }
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun playQueue(tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val c = controller
        if (c == null) {
            pendingPlayback = tracks.toList() to safeIndex
            bind()
            return
        }
        startQueue(c, tracks, safeIndex)
    }

    private fun startQueue(c: MediaController, tracks: List<Track>, startIndex: Int) {
        if (tracks.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        if (!c.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
            pendingPlayback = tracks.toList() to safeIndex
            disconnectController(c)
            bind()
            return
        }
        val mediaItems = tracks.map { it.toMediaItem() }
        try {
            c.setMediaItems(mediaItems, safeIndex, 0L)
            c.prepare()
            c.play()
        } catch (error: IllegalStateException) {
            Log.w(TAG, "Unable to start queue; preserving request until controller reconnects", error)
            pendingPlayback = tracks.toList() to safeIndex
            disconnectController(c)
            bind()
        }
    }

    private fun disconnectController(disconnected: MediaController) {
        if (controller !== disconnected) return
        controller = null
        runCatching { disconnected.removeListener(playerListener) }
        runCatching { disconnected.release() }
    }

    fun addToQueueNext(track: Track): Boolean {
        val c = controller ?: return false
        if (!c.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return false
        if (c.mediaItemCount == 0) {
            playQueue(listOf(track), 0)
            return true
        }
        val index = (c.currentMediaItemIndex + 1).coerceAtMost(c.mediaItemCount)
        c.addMediaItems(index, listOf(track.toMediaItem(userQueued = true)))
        return true
    }

    // Songs added by the user go after earlier user-queued songs, ahead of the rest of the library context.
    fun addToQueueEnd(track: Track): Boolean {
        val c = controller ?: return false
        if (!c.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) return false
        if (c.mediaItemCount == 0) {
            playQueue(listOf(track), 0)
            return true
        }
        var index = (c.currentMediaItemIndex + 1).coerceAtMost(c.mediaItemCount)
        while (index < c.mediaItemCount &&
            c.getMediaItemAt(index).mediaMetadata.extras?.getBoolean(EXTRA_USER_QUEUED) == true
        ) index++
        c.addMediaItems(index, listOf(track.toMediaItem(userQueued = true)))
        return true
    }

    private fun Track.toMediaItem(userQueued: Boolean = false): MediaItem =
        MediaItem.Builder()
            .setMediaId(id.toString())
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .apply {
                        if (userQueued) setExtras(android.os.Bundle().apply { putBoolean(EXTRA_USER_QUEUED, true) })
                    }
                    .build()
            )
            .build()

    fun playSingleTrack(uri: Uri, title: String, artist: String = "SonicLab") {
        playQueue(listOf(Track(
            id = -System.currentTimeMillis(),
            title = title,
            artist = artist,
            album = "Hasil SonicLab",
            albumId = -1L,
            durationMs = 0L,
            uri = uri,
            dataPath = "",
            sizeBytes = 0L,
            mimeType = "audio/wav",
            dateAddedMs = 0L
        )), 0)
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun seekTo(positionMs: Long) { controller?.seekTo(positionMs) }
    fun next() = skip { seekToNextMediaItem() }
    fun previous() = skip { seekToPreviousMediaItem() }

    // After the queue ended (or the player dropped to IDLE on an error) a skip must
    // start the new track; a deliberate pause stays paused.
    private fun skip(seek: MediaController.() -> Unit) {
        val c = controller ?: return
        val resume = shouldResumeAfterSkip(c.playbackState, c.playWhenReady)
        c.seek()
        if (c.playbackState == Player.STATE_IDLE && c.mediaItemCount > 0) c.prepare()
        if (resume) c.play()
    }
    fun setRepeatMode(mode: Int) { controller?.repeatMode = mode }
    fun setShuffle(enabled: Boolean) { controller?.shuffleModeEnabled = enabled }

    fun setSpeed(speed: Float) {
        requestedSpeed = speed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
        applyPlaybackParameters(requestedSpeed, pitchFactor())
        // Update optimistically so the speed readout/slider responds immediately;
        // Media3's listener will replace this with the effective platform value.
        _uiState.value = _uiState.value.copy(playbackSpeed = requestedSpeed)
    }

    fun setPitchSemitones(semitones: Float) {
        pitchSemitones = semitones.coerceIn(-12f, 12f)
        applyPlaybackParameters(currentSpeed(), pitchFactor())
    }

    fun resetPitch() = setPitchSemitones(0f)
    private fun currentSpeed(): Float = controller?.playbackParameters?.speed ?: requestedSpeed
    private fun pitchFactor(): Float = 2f.pow(pitchSemitones / 12f)

    private fun applyPlaybackParameters(speed: Float, pitch: Float) {
        val effectivePitch = if (pitch <= 0f) 1f else pitch
        controller?.playbackParameters = PlaybackParameters(speed, effectivePitch)
    }

    private fun semitonesFromPitch(pitch: Float): Float =
        if (pitch <= 0f) 0f else (12f * ln(pitch) / ln(2f)).roundTo2()
    private fun Float.roundTo2(): Float = kotlin.math.round(this * 100f) / 100f

    fun playTrackFromIndex(index: Int) {
        val c = controller ?: return
        if (index !in 0 until c.mediaItemCount) return
        c.seekTo(index, 0L)
        c.play()
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val c = controller ?: return
        val count = c.mediaItemCount
        if (fromIndex !in 0 until count || toIndex !in 0 until count || fromIndex == toIndex) return
        c.moveMediaItem(fromIndex, toIndex)
    }

    fun playTrackFromQueue(trackId: Long) {
        val c = controller ?: return
        for (i in 0 until c.mediaItemCount) {
            if (c.getMediaItemAt(i).mediaId == trackId.toString()) {
                c.seekTo(i, 0L)
                c.play()
                return
            }
        }
    }

    fun setDirectOutput(enabled: Boolean) {
        if (enabled == DirectOutputBridge.enabled) return
        DirectOutputBridge.enabled = enabled
        runCatching {
            context.startService(
                Intent(context, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_SET_DIRECT_OUTPUT)
                    .putExtra(PlaybackService.EXTRA_DIRECT_OUTPUT, enabled)
            )
        }
    }

    fun setHiResOutput(enabled: Boolean) {
        if (enabled == AudioOutputBridge.hiResEnabled) return
        AudioOutputBridge.hiResEnabled = enabled

        // Hi-Res output only changes the stock Media3 sink used by Direct mode.
        // In DSP mode the custom sink already outputs float PCM, so rebuilding
        // the service here is unnecessary and can race MediaController startup.
        if (!DirectOutputBridge.enabled) return

        runCatching {
            context.startService(
                Intent(context, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_RECONFIGURE_OUTPUT)
            )
        }.onFailure { error ->
            Log.w(TAG, "Unable to reconfigure Hi-Res output", error)
        }
    }

    fun setHeadroomDb(db: Float) { AudioHeadroomBridge.headroomDb = db }

    private var autoNormalize = false

    fun setAutoNormalize(enabled: Boolean) {
        autoNormalize = enabled
        if (enabled) {
            val uri = controller?.currentMediaItem?.localConfiguration?.uri
            scope.launch(Dispatchers.IO) {
                val gain = computeReplayGainDb(uri)
                AudioGainBridge.autoGainDb = if (autoNormalize) gain ?: 0f else 0f
            }
        } else {
            AudioGainBridge.autoGainDb = 0f
        }
    }

    fun setCrossfadeMs(ms: Long) {
        crossfadeMs = ms.coerceAtLeast(0L)
        if (crossfadeMs == 0L) {
            fadeJob?.cancel()
            fadeJob = null
            controller?.volume = 1f
        }
    }

    val audioSessionId: Int get() = AudioSessionBridge.sessionId

    fun release() {
        tickerJob?.cancel()
        tickerJob = null
        fadeJob?.cancel()
        fadeJob = null
        controllerConnection?.let { future ->
            controllerConnection = null
            future.cancel(false)
        }
        controller?.let { connected ->
            runCatching { connected.removeListener(playerListener) }
            runCatching { connected.release() }
        }
        controller = null
    }

    private fun syncFromController() {
        val c = controller ?: return
        val mediaItem = c.currentMediaItem
        val track = mediaItem?.mediaMetadata?.let { meta ->
            val uri = mediaItem.localConfiguration?.uri ?: return@let null
            Track(
                id = mediaItem.mediaId.toLongOrNull() ?: -1L,
                title = meta.title?.toString() ?: "Unknown",
                artist = meta.artist?.toString() ?: "Unknown Artist",
                album = meta.albumTitle?.toString() ?: "Unknown Album",
                albumId = -1L,
                durationMs = c.duration.takeIf { it > 0 } ?: 0L,
                uri = uri,
                dataPath = "",
                sizeBytes = 0L,
                mimeType = null,
                dateAddedMs = 0L
            )
        }
        val queue = buildMap {
            for (i in 0 until c.mediaItemCount) {
                val item = c.getMediaItemAt(i)
                val meta = item.mediaMetadata
                item.localConfiguration?.uri?.let { uri ->
                    put(i, Track(
                        id = item.mediaId.toLongOrNull() ?: -1L,
                        title = meta.title?.toString() ?: "Unknown",
                        artist = meta.artist?.toString() ?: "Unknown Artist",
                        album = meta.albumTitle?.toString() ?: "Unknown Album",
                        albumId = -1L,
                        durationMs = 0L,
                        uri = uri,
                        dataPath = "",
                        sizeBytes = 0L,
                        mimeType = null,
                        dateAddedMs = 0L
                    ))
                }
            }
        }
        val timeline = c.currentTimeline
        val upcoming = upcomingQueueIndices(c.currentMediaItemIndex, c.mediaItemCount) { index ->
            timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
        }.mapNotNull { index -> queue[index]?.let { QueueEntry(index, it) } }
        _uiState.value = _uiState.value.copy(
            currentTrack = track,
            upcomingQueue = upcoming,
            durationMs = c.duration.takeIf { it > 0 } ?: track?.durationMs ?: 0L,
            positionMs = c.currentPosition,
            repeatMode = c.repeatMode,
            shuffleEnabled = c.shuffleModeEnabled,
            playbackSpeed = c.playbackParameters.speed,
            playbackPitch = semitonesFromPitch(c.playbackParameters.pitch)
        )
        pitchSemitones = semitonesFromPitch(c.playbackParameters.pitch)
        updateTicker(c.isPlaying)
        syncFormatFromController()
    }

    private fun syncFormatFromController() {
        val c = controller ?: return
        val audioGroup = c.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO }
        val fmt = audioGroup?.getTrackFormat(0) ?: run {
            _uiState.value = _uiState.value.copy(audioInfo = null)
            return
        }
        val bitDepth = when (fmt.pcmEncoding) {
            C.ENCODING_PCM_8BIT -> "8-bit"
            C.ENCODING_PCM_16BIT -> "16-bit"
            C.ENCODING_PCM_24BIT -> "24-bit"
            C.ENCODING_PCM_32BIT -> "32-bit"
            C.ENCODING_PCM_FLOAT -> "Float 32"
            else -> "—"
        }
        _uiState.value = _uiState.value.copy(
            audioInfo = TrackAudioInfo(
                codec = fmt.sampleMimeType?.substringAfter("audio/")?.uppercase() ?: "—",
                sampleRateHz = fmt.sampleRate,
                bitDepth = bitDepth,
                channels = fmt.channelCount
            )
        )
    }

    private fun updateTicker(active: Boolean) {
        tickerJob?.cancel()
        if (!active) return
        tickerJob = scope.launch {
            while (true) {
                val c = controller ?: break
                val duration = c.duration.takeIf { it > 0 } ?: _uiState.value.durationMs
                val position = c.currentPosition
                _uiState.value = _uiState.value.copy(positionMs = position, durationMs = duration)
                maybeStartCrossfade(c, duration, position)
                delay(250L)
            }
        }
    }

    private fun maybeStartCrossfade(c: MediaController, duration: Long, position: Long) {
        if (crossfadeMs <= 0 || fadeJob != null || !c.isPlaying) return
        if (duration <= 0 || position < duration - crossfadeMs) return
        if (!c.hasNextMediaItem()) return
        fadeJob = scope.launch {
            fadeVolume(from = 1f, to = 0f)
            c.seekToNextMediaItem()
        }
    }

    private suspend fun fadeVolume(from: Float, to: Float) {
        val steps = 20
        val stepMs = (crossfadeMs / steps).coerceAtLeast(16L)
        for (i in 1..steps) {
            val fraction = i.toFloat() / steps
            controller?.volume = from + (to - from) * fraction
            delay(stepMs)
        }
        controller?.volume = to
    }

    fun startSleepTimer(minutes: Int) = sleepTimer.start(minutes)

    private fun computeReplayGainDb(uri: Uri?): Float? {
        if (uri == null) return null
        val decoded = PcmReader(context).decode(uri, maxSeconds = 45) ?: return null
        if (decoded.samples.isEmpty()) return null
        val meter = R128Meter(decoded.sampleRate, channels = 1)
        val step = 8192
        var i = 0
        while (i < decoded.samples.size) {
            val end = (i + step).coerceAtMost(decoded.samples.size)
            meter.push(decoded.samples.copyOfRange(i, end))
            i = end
        }
        val lufs = meter.integratedLufs()
        if (lufs <= -60f) return null
        return (-14f - lufs).coerceIn(-12f, 12f)
    }

    private companion object {
        const val MIN_PLAYBACK_SPEED = 0.25f
        const val MAX_PLAYBACK_SPEED = 3f
    }
}

internal fun shouldResumeAfterSkip(playbackState: Int, playWhenReady: Boolean): Boolean =
    playbackState == Player.STATE_ENDED || (playbackState == Player.STATE_IDLE && playWhenReady)

private const val EXTRA_USER_QUEUED = "soniclab.userQueued"