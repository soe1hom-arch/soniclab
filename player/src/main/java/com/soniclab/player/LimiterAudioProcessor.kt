/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Final safety stage of the playback chain. The peak of each input buffer
 * determines the maximum gain applied to its frames, with linked channels.
 * This is a sample-peak limiter, not a true-peak or delayed lookahead limiter.
 *
 * Attack is instantaneous; release returns smoothly toward the allowed gain.
 */
class LimiterAudioProcessor : PcmAudioProcessor() {

    @Volatile
    /** Kept for settings/API compatibility; the safety stage is always active. */
    @Deprecated("The final safety limiter is always active")
    var enabled: Boolean = true

    /** Most recent output peak in dBFS, exposed for the UI meter. */
    @Volatile
    var outputPeakDb: Float = -60f
        private set

    /** Most recent gain reduction in dB, where 0 means no reduction. */
    @Volatile
    var gainReductionDb: Float = 0f
        private set

    /** Peak level above which gain reduction kicks in (0..1). */
    @Volatile
    var threshold: Float = DEFAULT_THRESHOLD

    private var currentGain = 1f

    override fun isEffectActive(): Boolean = true

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        if (frames == 0) return input

        var bufferPeak = 0f
        for (sample in input) bufferPeak = max(bufferPeak, abs(sample))

        val target = if (bufferPeak > threshold && bufferPeak > 0f) threshold / bufferPeak else 1f
        currentGain = minOf(currentGain, target)
        val releaseCoef = 1f - exp(-1f / (RELEASE_MS / 1000f * sampleRateHz))
        var peak = 0f
        var appliedGain = currentGain
        var index = 0
        repeat(frames) {
            appliedGain = currentGain
            repeat(outputChannels) {
                val value = input[index] * appliedGain
                input[index++] = value
                peak = max(peak, abs(value))
            }
            currentGain += (target - currentGain) * releaseCoef
        }
        outputPeakDb = if (peak > 0f) (20f * kotlin.math.log10(peak)).coerceAtLeast(-60f) else -60f
        gainReductionDb = if (appliedGain in 0f..1f && appliedGain > 0f) {
            (20f * kotlin.math.log10(appliedGain)).coerceAtMost(0f)
        } else 0f
        return input
    }

    override fun onFormatChanged() {
        currentGain = 1f
        outputPeakDb = -60f
        gainReductionDb = 0f
    }

    override fun onFlush() {
        currentGain = 1f
        outputPeakDb = -60f
        gainReductionDb = 0f
    }

    companion object {
        // A -0.18 dB ceiling protects against overs while preserving more
        // transient headroom than the old 0.90 ceiling (~-0.9 dB).
        const val DEFAULT_THRESHOLD = 0.98f
        private const val RELEASE_MS = 120f
    }
}
