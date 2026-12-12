/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import kotlin.math.abs
import kotlin.math.exp

/**
 * Real-time "Room" reverb using a freeverb-style Schroeder network
 * (4 comb filters feeding 2 all-pass filters per channel). The right channel
 * gets slightly longer delays for a wider stereo image.
 *
 * [wetMix] 0..1 blends dry/reverb, [roomSize] 0..1 scales the comb feedback.
 * Applies immediately to the currently playing track; wetMix=0 is passthrough
 * once the tail has faded out. Mix and feedback changes are smoothed per
 * sample to avoid clicks, and the buffers are cleared when the effect turns
 * off so an old tail never replays. Runs on the audio thread; all state
 * lives here.
 */
class ReverbAudioProcessor : PcmAudioProcessor() {

    @Volatile
    var wetMix: Float = 0f

    @Volatile
    var roomSize: Float = 0.5f

    private var chains = emptyArray<Chain>()
    private var mixSmooth = 0f
    private var feedbackSmooth = feedbackFor(0.5f)

    override fun isEffectActive(): Boolean = wetMix > 0f || mixSmooth > MIN_MIX

    override fun onFormatChanged() {
        buildChains()
        snapParameters()
    }

    override fun onFlush() {
        buildChains()
        snapParameters()
    }

    private fun snapParameters() {
        mixSmooth = wetMix.coerceIn(0f, 1f)
        feedbackSmooth = feedbackFor(roomSize)
    }

    private fun buildChains() {
        val rate = sampleRateHz.coerceAtLeast(1)
        val channels = inputChannels.coerceAtLeast(1)

        chains = Array(channels) { channel ->
            val offset = if (channel % 2 == 1) STEREO_OFFSET else 0

            Chain(
                combs = Array(COMB_TUNINGS.size) { index ->
                    val size = (COMB_TUNINGS[index] * rate).toInt() + offset
                    Comb(FloatArray(size.coerceAtLeast(1)))
                },
                allpasses = Array(ALLPASS_TUNINGS.size) { index ->
                    val size = (ALLPASS_TUNINGS[index] * rate).toInt()
                    Allpass(FloatArray(size.coerceAtLeast(1)))
                }
            )
        }
    }

    private fun clearBuffers() {
        for (chain in chains) {
            for (comb in chain.combs) {
                comb.buffer.fill(0f)
                comb.damped = 0f
                comb.position = 0
            }
            for (ap in chain.allpasses) {
                ap.buffer.fill(0f)
                ap.position = 0
            }
        }
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        val channels = inputChannels.coerceAtLeast(1)

        if (chains.size != channels) {
            buildChains()
        }

        val rate = sampleRateHz.coerceAtLeast(1)
        val smooth = 1f - exp(-1f / (SMOOTH_SECONDS * rate))
        val mixTarget = wetMix.coerceIn(0f, 1f)
        val feedbackTarget = feedbackFor(roomSize)
        val frameCount = minOf(frames, input.size / channels)

        var index = 0
        for (f in 0 until frameCount) {
            mixSmooth += (mixTarget - mixSmooth) * smooth
            feedbackSmooth += (feedbackTarget - feedbackSmooth) * smooth
            val dry = 1f - mixSmooth
            val wetGain = mixSmooth * REVERB_GAIN
            val feedback = feedbackSmooth

            for (channel in 0 until channels) {
                val chain = chains[channel]
                var sample = input[index]

                if (!sample.isFinite()) {
                    sample = 0f
                }

                var wet = 0f

                for (comb in chain.combs) {
                    val delayed = comb.buffer[comb.position]
                    var damped = comb.damped + (delayed - comb.damped) * DAMPING
                    if (abs(damped) < DENORMAL_GUARD) damped = 0f
                    comb.damped = damped
                    comb.buffer[comb.position] = sample + damped * feedback
                    comb.position++
                    if (comb.position >= comb.buffer.size) comb.position = 0
                    wet += delayed
                }

                for (ap in chain.allpasses) {
                    val buffered = ap.buffer[ap.position]
                    val out = -wet + buffered
                    ap.buffer[ap.position] = wet + buffered * ALLPASS_FEEDBACK
                    ap.position++
                    if (ap.position >= ap.buffer.size) ap.position = 0
                    wet = out
                }

                input[index] = sample * dry + wet * wetGain
                index++
            }
        }

        // Tail has faded out after the effect was switched off: clear it.
        if (mixTarget == 0f && mixSmooth <= MIN_MIX) {
            mixSmooth = 0f
            clearBuffers()
        }

        return input
    }

    private class Comb(val buffer: FloatArray) {
        var position = 0
        var damped = 0f
    }

    private class Allpass(val buffer: FloatArray) {
        var position = 0
    }

    private class Chain(val combs: Array<Comb>, val allpasses: Array<Allpass>)

    companion object {
        private val COMB_TUNINGS = floatArrayOf(0.0297f, 0.0371f, 0.0411f, 0.0437f)
        private val ALLPASS_TUNINGS = floatArrayOf(0.0051f, 0.0017f)
        private const val STEREO_OFFSET = 23

        // Koefisien low-pass satu kutub di dalam loop feedback: makin KECIL
        // makin gelap. 0.35 ≈ 3 kHz; 0.65 ≈ 8 kHz (terlalu terang, cempreng).
        // Rentang aman: 0.25–0.45.
        private const val DAMPING = 0.35f
        private const val ALLPASS_FEEDBACK = 0.5f
        private const val FEEDBACK_MIN = 0.6f
        private const val FEEDBACK_MAX = 0.82f

        // Wet tail gain. Nada bass yang bertahan dikuatkan sampai ~5x oleh
        // comb, jadi 0.2 memberi margin agar puncak tidak melonjak.
        private const val REVERB_GAIN = 0.2f

        private const val SMOOTH_SECONDS = 0.03f
        private const val MIN_MIX = 0.0005f
        private const val DENORMAL_GUARD = 1e-15f

        private fun feedbackFor(room: Float): Float =
            FEEDBACK_MIN + room.coerceIn(0f, 1f) * (FEEDBACK_MAX - FEEDBACK_MIN)
    }
}