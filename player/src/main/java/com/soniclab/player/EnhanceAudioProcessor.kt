/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import com.soniclab.ai.AiEnhancer

/**
 * Real-time Media3 [AudioProcessor] that runs the optional on-device enhancer on
 * the playback path. Accepts PCM16 and PCM float (so hi-res/FLAC tracks keep
 * the enhancement too). When disabled (or no enhancer is attached) audio is
 * passed through untouched.
 *
 * Audio is accumulated in linked interleaved frames of ~10 ms ([frameChunk]
 * follows the sample rate: 441 @ 44.1 kHz, 960 @ 96 kHz). Stereo-aware
 * enhancers can share their gain detector across channels to preserve the
 * stereo image. Runs on the audio thread, so the enhancer must be cheap.
 *
 * Enhancer output is never hard-clamped here: a per-sample clamp at ±1 would
 * flat-top peaks into harsh "pecah" distortion before the final limiter ever
 * sees them. Overshoot is smoothed by the enhancer's own soft limiter and
 * caught by [LimiterAudioProcessor] at the end of the chain instead.
 */
class EnhanceAudioProcessor : PcmAudioProcessor() {

    @Volatile
    var enhancer: AiEnhancer? = null

    @Volatile
    var enabled: Boolean = false

    // Primitive buffers avoid boxing every sample on the real-time audio thread.
    private var pending = FloatArray(0)
    private var pendingSize = 0
    private var chunkScratch = FloatArray(0)

    override fun isEffectActive(): Boolean {
        val active = enabled && enhancer != null
        // Called on the audio thread by PcmAudioProcessor. If the switch was
        // turned off between buffers, discard the incomplete old chunk here so
        // it cannot be replayed when the user turns enhancement on again.
        if (!active) pendingSize = 0
        return active
    }

    override fun onFormatChanged() {
        pendingSize = 0
        chunkScratch = FloatArray(frameChunk * inputChannels)
        pending = FloatArray(chunkScratch.size * 2)
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        val e = enhancer
        if (!enabled || e == null) {
            pendingSize = 0
            return input
        }
        ensurePendingCapacity(pendingSize + input.size)
        System.arraycopy(input, 0, pending, pendingSize, input.size)
        pendingSize += input.size

        val chunkSamples = frameChunk * inputChannels
        val chunks = pendingSize / chunkSamples
        if (chunks == 0) return FloatArray(0)

        val result = FloatArray(chunks * chunkSamples)
        var sourceOffset = 0
        var write = 0
        repeat(chunks) {
            System.arraycopy(pending, sourceOffset, chunkScratch, 0, chunkSamples)
            sourceOffset += chunkSamples
            val enhanced = try {
                e.enhanceInterleaved(chunkScratch, inputChannels, sampleRateHz)
            } catch (_: RuntimeException) {
                // A faulty optional enhancer must not stop music playback.
                chunkScratch
            }
            for (i in 0 until chunkSamples) {
                result[write++] = guardSample(enhanced.getOrElse(i) { chunkScratch[i] })
            }
        }

        val remaining = pendingSize - sourceOffset
        if (remaining > 0) {
            System.arraycopy(pending, sourceOffset, pending, 0, remaining)
        }
        pendingSize = remaining
        return result
    }

    override fun onEndOfStream() {
        val e = enhancer
        if (!enabled || e == null) {
            // Stale frames buffered while the effect was active must not be
            // released at EOS after the user switched it off mid-track.
            pendingSize = 0
            return
        }
        val samplesToFlush = pendingSize - (pendingSize % inputChannels.coerceAtLeast(1))
        if (samplesToFlush <= 0) {
            pendingSize = 0
            return
        }
        val slice = pending.copyOf(samplesToFlush)
        val enhanced = try {
            e.enhanceInterleaved(slice, inputChannels, sampleRateHz)
        } catch (_: RuntimeException) {
            slice
        }
        val result = FloatArray(samplesToFlush)
        for (i in result.indices) {
            result[i] = guardSample(enhanced.getOrElse(i) { slice[i] })
        }
        appendOutput(result)
        pendingSize = 0
    }

    override fun onFlush() {
        pendingSize = 0
    }

    private fun ensurePendingCapacity(required: Int) {
        if (required <= pending.size) return
        var capacity = pending.size.coerceAtLeast(chunkScratch.size * 2).coerceAtLeast(1024)
        while (capacity < required) capacity = (capacity * 2).coerceAtLeast(required)
        pending = pending.copyOf(capacity)
    }

    /** Passes real samples through; guards NaN/Inf from a broken model. */
    private fun guardSample(v: Float): Float = if (v.isFinite()) v else 0f

    /** ~10 ms of frames at the current sample rate (256..4096). */
    private val frameChunk: Int
        get() = (sampleRateHz / 100).coerceIn(256, 4096)
}
