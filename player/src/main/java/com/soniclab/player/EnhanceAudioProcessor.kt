/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import com.soniclab.ai.AiEnhancer

/**
 * Real-time Media3 [AudioProcessor] that runs the on-device AI Enhancer on
 * the playback path. Accepts PCM16 and PCM float (so hi-res/FLAC tracks keep
 * the enhancement too). When disabled (or no enhancer is attached) audio is
 * passed through untouched.
 *
 * Audio is accumulated in per-channel frames of ~10 ms ([frameChunk] follows
 * the sample rate: 441 @ 44.1 kHz, 960 @ 96 kHz); each channel is enhanced
 * independently (the bundled model is mono) and re-interleaved. A fixed
 * 512-frame chunk would shrink to ~5 ms at 96 kHz and make the enhancer's
 * gain adaptation audibly grainy on hi-res tracks. Runs on the audio thread,
 * so the enhancer must be cheap.
 *
 * Enhancer output is never hard-clamped here: a per-sample clamp at ±1 would
 * flat-top peaks into harsh "pecah" distortion before the final limiter ever
 * sees them. Overshoot is caught by [LimiterAudioProcessor] at the end of
 * the chain instead.
 *
 * Pending samples live in a primitive FloatArray (no boxing) so the audio
 * thread does not trigger garbage collection.
 */
class EnhanceAudioProcessor : PcmAudioProcessor() {

    @Volatile
    var enhancer: AiEnhancer? = null

    @Volatile
    var enabled: Boolean = false

    private var pending = FloatArray(0)
    private var pendingSize = 0
    private var channelBuf: Array<FloatArray> = emptyArray()

    override fun isEffectActive(): Boolean {
        val active = enabled && enhancer != null
        // processSamples() is not called while inactive, so stale frames
        // buffered earlier must be dropped here or they replay on re-enable.
        if (!active) pendingSize = 0
        return active
    }

    private fun appendPending(input: FloatArray) {
        val needed = pendingSize + input.size
        if (needed > pending.size) pending = pending.copyOf(maxOf(pending.size * 2, needed))
        System.arraycopy(input, 0, pending, pendingSize, input.size)
        pendingSize = needed
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        val e = enhancer
        if (!enabled || e == null) {
            pendingSize = 0
            return input
        }
        appendPending(input)

        val chunkFrames = frameChunk
        val channels = inputChannels
        val chunkSamples = chunkFrames * channels
        val chunks = pendingSize / chunkSamples
        if (chunks == 0) return FloatArray(0)

        if (channelBuf.size != channels || channelBuf.firstOrNull()?.size != chunkFrames) {
            channelBuf = Array(channels) { FloatArray(chunkFrames) }
        }

        val result = FloatArray(chunks * chunkSamples)
        var write = 0
        var read = 0
        repeat(chunks) {
            for (c in 0 until channels) {
                val buf = channelBuf[c]
                for (f in 0 until chunkFrames) buf[f] = pending[read + f * channels + c]
            }
            val enhanced = Array(channels) { c -> e.enhance(channelBuf[c]) }
            for (f in 0 until chunkFrames) {
                for (c in 0 until channels) {
                    result[write++] = guardSample(enhanced[c][f])
                }
            }
            read += chunkSamples
        }

        val remaining = pendingSize - read
        if (remaining > 0) System.arraycopy(pending, read, pending, 0, remaining)
        pendingSize = remaining
        return result
    }

    override fun onEndOfStream() {
        val e = enhancer ?: return
        if (!enabled) {
            // Stale frames buffered while the effect was active must not be
            // released at EOS after the user switched it off mid-track.
            pendingSize = 0
            return
        }
        val channels = inputChannels
        val remainingFrames = pendingSize / channels
        if (remainingFrames <= 0) return
        val perChannel = Array(channels) { c ->
            FloatArray(remainingFrames) { pending[it * channels + c] }
        }
        val enhanced = Array(channels) { c -> e.enhance(perChannel[c]) }
        val result = FloatArray(remainingFrames * channels)
        var write = 0
        for (frame in 0 until remainingFrames) {
            for (c in 0 until channels) {
                result[write++] = guardSample(enhanced[c][frame])
            }
        }
        appendOutput(result)
        pendingSize = 0
    }

    override fun onFlush() {
        pendingSize = 0
    }

    /** Passes real samples through; guards NaN/Inf from a broken model. */
    private fun guardSample(v: Float): Float = if (v.isFinite()) v else 0f

    /** ~10 ms of frames at the current sample rate (256..4096). */
    private val frameChunk: Int
        get() = (sampleRateHz / 100).coerceIn(256, 4096)
}