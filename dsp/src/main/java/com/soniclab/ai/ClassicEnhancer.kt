/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.ai

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Transparent DSP leveler fallback — no EQ coloring, no hard
 * clipping. Adaptive gain toward a moderate loudness target (fast attack,
 * slow release, so quiet/loud passages stay even without pumping) plus a
 * soft-knee peak limiter that smooths overshoot instead of truncating it.
 * Constant input passes through unchanged in level, so the tone is not
 * altered.
 */
class ClassicEnhancer : AiEnhancer {

    override val isAiModelLoaded = false
    override val displayName = "DSP Enhance (transparan)"

    private var currentGain = 1f

    override fun enhance(samples: FloatArray): FloatArray {
        if (samples.isEmpty()) return samples
        return applyLinkedGain(samples, rmsDb(samples), sampleRateHz = DEFAULT_SAMPLE_RATE_HZ, channelCount = 1)
    }

    /** Uses one RMS detector and one gain envelope for all channels. */
    override fun enhanceInterleaved(samples: FloatArray, channelCount: Int): FloatArray =
        enhanceInterleaved(samples, channelCount, DEFAULT_SAMPLE_RATE_HZ)

    override fun enhanceInterleaved(
        samples: FloatArray,
        channelCount: Int,
        sampleRateHz: Int
    ): FloatArray {
        if (samples.isEmpty()) return samples
        return applyLinkedGain(
            samples,
            rmsDb(samples),
            sampleRateHz = sampleRateHz.coerceAtLeast(1),
            channelCount = channelCount.coerceIn(1, 8)
        )
    }

    private fun rmsDb(samples: FloatArray): Double {
        var sumSq = 0.0
        for (sample in samples) {
            val finite = if (sample.isFinite()) sample else 0f
            sumSq += finite.toDouble() * finite
        }
        return 20.0 * log10(sqrt(sumSq / samples.size).coerceAtLeast(1e-9))
    }

    private fun applyLinkedGain(
        samples: FloatArray,
        measuredRmsDb: Double,
        sampleRateHz: Int,
        channelCount: Int
    ): FloatArray {
        val desiredDb = (TARGET_RMS_DB - measuredRmsDb)
            .toFloat()
            .coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB)
        val targetGain = 10f.pow(desiredDb / 20f)
        // Smooth the gain every frame. A single envelope is shared across L/R,
        // preventing image drift and avoiding 10 ms block-to-block gain steps.
        val attackCoefficient = smoothingCoefficient(ATTACK_SECONDS, sampleRateHz)
        val releaseCoefficient = smoothingCoefficient(RELEASE_SECONDS, sampleRateHz)
        val channels = channelCount.coerceAtLeast(1)
        var frameOffset = 0
        while (frameOffset < samples.size) {
            val coefficient = if (targetGain < currentGain) attackCoefficient else releaseCoefficient
            currentGain += (targetGain - currentGain) * coefficient
            val frameEnd = minOf(frameOffset + channels, samples.size)
            for (i in frameOffset until frameEnd) {
                val sample = if (samples[i].isFinite()) samples[i] else 0f
                samples[i] = softLimit(sample * currentGain)
            }
            frameOffset = frameEnd
        }
        return samples
    }

    private fun smoothingCoefficient(seconds: Float, sampleRateHz: Int): Float =
        (1.0 - exp(-1.0 / (seconds * sampleRateHz).coerceAtLeast(1f))).toFloat()

    /** Smooth overshoot limiter — continuous, never a hard clip. Linear below
     *  1.0, then bends toward a hard ceiling of 1 + 1/[LIMIT_SHARPNESS], so a
     *  hot passage can never be truncated into a flat top. */
    private fun softLimit(x: Float): Float {
        val a = abs(x)
        if (a <= 1f) return x
        val over = a - 1f
        return sign(x) * (1f + over / (1f + LIMIT_SHARPNESS * over))
    }

    private fun sign(x: Float): Float = if (x < 0f) -1f else 1f

    companion object {
        /** RMS target in dBFS — moderate, matched to a hot-mastered library. */
        private const val TARGET_RMS_DB = -20f
        private const val DEFAULT_SAMPLE_RATE_HZ = 44100
        private const val ATTACK_SECONDS = 0.012f
        private const val RELEASE_SECONDS = 0.250f
        /** Ceiling for the adaptive boost — gentle, so quiet passages gain
         *  presence without the limiter "breathing". */
        private const val MAX_GAIN_DB = 4.5f
        /** Higher = tighter ceiling (1 + 1/8 = 1.125 max overshoot). */
        private const val LIMIT_SHARPNESS = 8f
    }
}
