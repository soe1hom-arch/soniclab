/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Real-time 10-band software equalizer in the playback chain (RBJ peaking
 * biquads). Fixed ISO-ish center frequencies make the EQ behave identically
 * on every device — no dependence on the deprecated Android AudioEffect
 * session API. At all-zero gains every coefficient collapses to identity,
 * so there is no coloration unless the user changes something.
 *
 * State per channel: 10 bands x (x1, x2, y1, y2). Runs on the audio thread.
 */
class EqualizerAudioProcessor : PcmAudioProcessor() {

    @Volatile
    var bandGainsDb: FloatArray = FloatArray(BAND_COUNT)

    private var cachedGains = FloatArray(BAND_COUNT) { Float.NaN }
    private var coeffs = Array(BAND_COUNT) { identityCoefficients() }
    private var targetCoeffs = Array(BAND_COUNT) { identityCoefficients() }
    private var coeffSteps = Array(BAND_COUNT) { FloatArray(5) }
    private var smoothingFramesRemaining = 0
    private var state = FloatArray(0)

    override fun isEffectActive(): Boolean {
        val gains = bandGainsDb
        for (i in gains.indices) {
            if (gains[i] != 0f || gains[i] != cachedGains[i]) return true
        }
        // Continue processing briefly while coefficients ramp back to flat.
        return smoothingFramesRemaining > 0
    }

    override fun onFormatChanged() {
        resetState()
    }

    override fun onFlush() {
        resetState()
    }

    private fun resetState() {
        cachedGains = FloatArray(BAND_COUNT) { Float.NaN }
        state = FloatArray(inputChannels * BAND_COUNT * 4)
        coeffs = Array(BAND_COUNT) { identityCoefficients() }
        targetCoeffs = Array(BAND_COUNT) { identityCoefficients() }
        coeffSteps = Array(BAND_COUNT) { FloatArray(5) }
        smoothingFramesRemaining = 0
        updateCoeffs(immediate = true)
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        updateCoeffs()
        val ch = inputChannels.coerceAtLeast(1)
        for (i in input.indices) {
            if (i % ch == 0) advanceCoefficients()
            val base = (i % ch) * (BAND_COUNT * 4)
            var x = input[i]
            for (b in 0 until BAND_COUNT) {
                val o = base + b * 4
                val x1 = state[o]
                val x2 = state[o + 1]
                val y1 = state[o + 2]
                val y2 = state[o + 3]
                val c = coeffs[b]
                val y = c[0] * x + c[1] * x1 + c[2] * x2 - c[3] * y1 - c[4] * y2
                state[o] = x
                state[o + 1] = x1
                state[o + 2] = y
                state[o + 3] = y1
                x = y
            }
            input[i] = x
        }
        return input
    }

    private fun updateCoeffs(immediate: Boolean = false) {
        val gains = bandGainsDb
        var changed = immediate
        for (b in 0 until BAND_COUNT) {
            if (gains[b] != cachedGains[b]) {
                changed = true
                break
            }
        }
        if (!changed) return

        val rampFrames = smoothingFrameCount()
        for (b in 0 until BAND_COUNT) {
            cachedGains[b] = gains[b]
            val target = peakingCoeffs(sampleRateHz, CENTER_FREQS[b], gains[b].coerceIn(-15f, 15f))
            targetCoeffs[b] = target
            for (i in target.indices) {
                coeffSteps[b][i] = if (immediate) 0f else
                    (target[i] - coeffs[b][i]) / rampFrames.toFloat()
                if (immediate) coeffs[b][i] = target[i]
            }
        }
        smoothingFramesRemaining = if (immediate) 0 else rampFrames
    }

    private fun advanceCoefficients() {
        if (smoothingFramesRemaining <= 0) return
        for (band in 0 until BAND_COUNT) {
            for (i in 0 until 5) coeffs[band][i] += coeffSteps[band][i]
        }
        smoothingFramesRemaining--
        if (smoothingFramesRemaining == 0) {
            for (band in 0 until BAND_COUNT) {
                System.arraycopy(targetCoeffs[band], 0, coeffs[band], 0, 5)
            }
        }
    }

    private fun smoothingFrameCount(): Int =
        (sampleRateHz * PARAMETER_SMOOTHING_MS / 1000f).toInt().coerceAtLeast(1)

    private fun identityCoefficients() = floatArrayOf(1f, 0f, 0f, 0f, 0f)

    private fun peakingCoeffs(fs: Int, fc: Float, gainDb: Float): FloatArray {
        val a = 10f.pow(gainDb / 40f)
        val w0 = 2f * PI.toFloat() * fc / fs
        val c = cos(w0)
        val alpha = sin(w0) / (2f * BAND_Q)
        val b0 = 1f + alpha * a
        val b1 = -2f * c
        val b2 = 1f - alpha * a
        val a0 = 1f + alpha / a
        val a1 = -2f * c
        val a2 = 1f - alpha / a
        val norm = 1f / a0
        return floatArrayOf(b0 * norm, b1 * norm, b2 * norm, a1 * norm, a2 * norm)
    }

    companion object {
        const val BAND_COUNT = 10
        const val MIN_GAIN_MB = -1500
        const val MAX_GAIN_MB = 1500
        val CENTER_FREQS = floatArrayOf(
            31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
        )
        private const val BAND_Q = 0.71f
        private const val PARAMETER_SMOOTHING_MS = 20f
    }
}
