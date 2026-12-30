/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

/**
 * Real-time "Room" reverb using a freeverb-style Schroeder network
 * (4 comb filters feeding 2 all-pass filters per channel). The right channel
 * gets slightly longer delays for a wider stereo image.
 *
 * [wetMix] 0..1 blends dry/reverb, [roomSize] 0..1 scales the comb feedback.
 * Live wet/room-size changes are ramped over 20 ms; wetMix=0 is passthrough.
 * Runs on the audio thread; all state lives here.
 */
class ReverbAudioProcessor : PcmAudioProcessor() {

    @Volatile
    var wetMix: Float = 0f

    @Volatile
    var roomSize: Float = 0.5f

    private var chains = emptyArray<Chain>()
    private var currentWetMix = 0f
    private var targetWetMix = 0f
    private var currentFeedback = FEEDBACK_MIN + 0.5f * (FEEDBACK_MAX - FEEDBACK_MIN)
    private var targetFeedback = currentFeedback
    private var wetMixStep = 0f
    private var feedbackStep = 0f
    private var smoothingFramesRemaining = 0

    override fun isEffectActive(): Boolean =
        wetMix > 0f || currentWetMix > 0.0001f

    override fun onFormatChanged() {
        buildChains()
    }

    override fun onFlush() {
        buildChains()
    }

    private fun buildChains() {
        val rate = sampleRateHz.coerceAtLeast(1)
        val channels = inputChannels.coerceAtLeast(1)

        // A track/seek starts from the selected values; live slider changes
        // below are ramped to avoid abrupt wet/dry or room-size jumps.
        currentWetMix = wetMix.coerceIn(0f, 1f)
        targetWetMix = currentWetMix
        currentFeedback = feedbackForRoomSize(roomSize)
        targetFeedback = currentFeedback
        wetMixStep = 0f
        feedbackStep = 0f
        smoothingFramesRemaining = 0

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

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        val channels = inputChannels.coerceAtLeast(1)

        if (chains.size != channels) {
            buildChains()
        }
        updateParameterTargets()
        val count = minOf(input.size, frames * channels)

        for (i in 0 until count) {
            if (i % channels == 0) advanceParameters()
            val mix = currentWetMix
            val feedback = currentFeedback
            val chain = chains[i % channels]

            var sample = input[i]
            if (!sample.isFinite()) sample = 0f

            var wet = 0f
            for (comb in chain.combs) {
                val delayed = comb.buffer[comb.position]
                comb.damped += (delayed - comb.damped) * DAMPING
                comb.buffer[comb.position] = sample + comb.damped * feedback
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

            input[i] = sample * (1f - mix) + wet * mix * REVERB_GAIN
        }

        return input
    }

    private fun updateParameterTargets() {
        val nextWetMix = wetMix.coerceIn(0f, 1f)
        val nextFeedback = feedbackForRoomSize(roomSize)
        if (nextWetMix == targetWetMix && nextFeedback == targetFeedback) return

        targetWetMix = nextWetMix
        targetFeedback = nextFeedback
        smoothingFramesRemaining = (sampleRateHz * PARAMETER_SMOOTHING_MS / 1000f)
            .toInt().coerceAtLeast(1)
        wetMixStep = (targetWetMix - currentWetMix) / smoothingFramesRemaining
        feedbackStep = (targetFeedback - currentFeedback) / smoothingFramesRemaining
    }

    private fun advanceParameters() {
        if (smoothingFramesRemaining <= 0) return
        currentWetMix += wetMixStep
        currentFeedback += feedbackStep
        smoothingFramesRemaining--
        if (smoothingFramesRemaining == 0) {
            currentWetMix = targetWetMix
            currentFeedback = targetFeedback
        }
    }

    private fun feedbackForRoomSize(value: Float): Float =
        FEEDBACK_MIN + value.coerceIn(0f, 1f) * (FEEDBACK_MAX - FEEDBACK_MIN)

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

        // Wet tail gain: ~0.3 menjaga kesan ruangan wajar.
        private const val REVERB_GAIN = 0.3f
        private const val PARAMETER_SMOOTHING_MS = 20f
    }
}