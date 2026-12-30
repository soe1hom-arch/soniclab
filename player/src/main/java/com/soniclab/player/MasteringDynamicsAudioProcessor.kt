/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow

/**
 * Conservative stereo-linked full-band mastering compressor. Uses a shared
 * detector, soft knee, attack/release smoothing and parallel mix. This is not
 * a multiband compressor or a true-peak limiter.
 */
class MasteringDynamicsAudioProcessor : PcmAudioProcessor() {
    @Volatile var enabled: Boolean = false
    @Volatile var thresholdDb: Float = -18f
    @Volatile var ratio: Float = 2f
    @Volatile var attackMs: Float = 15f
    @Volatile var releaseMs: Float = 140f
    @Volatile var kneeDb: Float = 6f
    @Volatile var makeupDb: Float = 0f
    @Volatile var mix: Float = 1f
    @Volatile var gainReductionDb: Float = 0f
        private set

    private var envelope = 0f
    override fun isEffectActive(): Boolean = enabled && mix > 0f && ratio > 1f

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        if (frames <= 0 || outputChannels <= 0) return input
        val attack = coefficient(attackMs)
        val release = coefficient(releaseMs)
        val makeup = 10f.pow(makeupDb.coerceIn(-12f, 12f) / 20f)
        val wetMix = mix.coerceIn(0f, 1f)
        val dryMix = 1f - wetMix
        val safeRatio = ratio.coerceIn(1f, 12f)
        val threshold = thresholdDb.coerceIn(-48f, 0f)
        val knee = kneeDb.coerceIn(0f, 18f)
        var maxReduction = 0f
        var index = 0
        repeat(frames) {
            var linkedPeak = 0f
            val frameStart = index
            repeat(outputChannels) { linkedPeak = max(linkedPeak, abs(input[index++])); }
            val detectorCoefficient = if (linkedPeak > envelope) attack else release
            envelope += (linkedPeak - envelope) * detectorCoefficient
            val levelDb = if (envelope > 1e-9f) 20f * kotlin.math.log10(envelope) else -180f
            val over = levelDb - threshold
            val reduction = when {
                knee <= 0f -> if (over > 0f) over * (1f - 1f / safeRatio) else 0f
                over <= -knee / 2f -> 0f
                over >= knee / 2f -> over * (1f - 1f / safeRatio)
                else -> { val x = over + knee / 2f; (1f - 1f / safeRatio) * x * x / (2f * knee) }
            }
            val compressedGain = 10f.pow(-reduction / 20f) * makeup
            maxReduction = max(maxReduction, reduction)
            repeat(outputChannels) { channel ->
                val dry = input[frameStart + channel]
                input[frameStart + channel] = dry * dryMix + dry * compressedGain * wetMix
            }
        }
        gainReductionDb = -maxReduction
        return input
    }

    private fun coefficient(timeMs: Float): Float {
        val seconds = timeMs.coerceIn(1f, 1000f) / 1000f
        return 1f - exp(-1f / (seconds * sampleRateHz.coerceAtLeast(1)))
    }
    override fun onFormatChanged() { envelope = 0f; gainReductionDb = 0f }
    override fun onFlush() { envelope = 0f; gainReductionDb = 0f }
}
