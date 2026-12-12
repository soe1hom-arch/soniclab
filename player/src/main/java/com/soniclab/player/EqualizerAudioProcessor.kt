/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time 10-band software equalizer in the playback chain (RBJ peaking
 * biquads, transposed direct form II in double precision). Fixed ISO-ish
 * center frequencies make the EQ behave identically on every device.
 * At all-zero gains the filters are bypassed, so there is no coloration
 * unless the user changes something.
 *
 * The first buffer after a format change or flush uses the target gains
 * directly. Later gain changes are ramped over a fixed ~10 ms to avoid
 * zipper noise; the ramp carries across buffers if needed and the
 * processor stays active until it has finished.
 *
 * State per channel: 10 bands x (z1, z2). Runs on the audio thread.
 */
class EqualizerAudioProcessor : PcmAudioProcessor() {

    @Volatile
    var bandGainsDb: FloatArray = FloatArray(BAND_COUNT)

    /** Gains that [target] coefficients were computed from. */
    private val appliedGains = FloatArray(BAND_COUNT)
    private val current = identityCoeffs()
    private val start = identityCoeffs()
    private val target = identityCoeffs()
    private val work = DoubleArray(BAND_COUNT * COEFF_COUNT)
    private var state = DoubleArray(0)
    private var stateChannels = 0

    private var fresh = true
    private var rampActive = false
    private var rampPos = 0

    override fun isEffectActive(): Boolean {
        if (rampActive) return true
        for (g in bandGainsDb) if (g != 0f) return true
        // Stay active until the filters have returned to identity.
        for (g in appliedGains) if (g != 0f) return true
        return false
    }

    override fun onFormatChanged() {
        resetState()
    }

    override fun onFlush() {
        resetState()
    }

    private fun resetState() {
        state = DoubleArray(0)
        stateChannels = 0
        appliedGains.fill(0f)
        identityInto(current)
        identityInto(start)
        identityInto(target)
        fresh = true
        rampActive = false
        rampPos = 0
    }

    private fun ensureState(channels: Int) {
        if (channels != stateChannels || state.size != channels * BAND_COUNT * 2) {
            stateChannels = channels
            state = DoubleArray(channels * BAND_COUNT * 2)
        }
    }

    private fun computeTarget(gains: FloatArray) {
        val fs = sampleRateHz.toDouble()
        for (b in 0 until BAND_COUNT) {
            val g = gains.getOrElse(b) { 0f }.coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB).toDouble()
            val fc = CENTER_FREQS[b].toDouble()
            if (g == 0.0 || fc >= fs * 0.45) {
                setIdentity(target, b * COEFF_COUNT)
            } else {
                peakingCoeffs(fs, fc, g, target, b * COEFF_COUNT)
            }
        }
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        val ch = inputChannels.coerceAtLeast(1)
        ensureState(ch)

        val gains = bandGainsDb
        var changed = false
        for (b in 0 until BAND_COUNT) {
            if (gains.getOrElse(b) { 0f } != appliedGains[b]) {
                changed = true
                break
            }
        }
        if (changed) {
            computeTarget(gains)
            for (b in 0 until BAND_COUNT) appliedGains[b] = gains.getOrElse(b) { 0f }
            if (fresh) {
                // First buffer after configure/flush: apply the target at once.
                System.arraycopy(target, 0, current, 0, current.size)
                rampActive = false
            } else {
                System.arraycopy(current, 0, start, 0, start.size)
                rampPos = 0
                rampActive = true
            }
        }
        fresh = false

        val totalFrames = input.size / ch
        if (totalFrames <= 0) return input

        val rampFrames = (sampleRateHz * RAMP_SECONDS).toInt().coerceAtLeast(1)

        for (f in 0 until totalFrames) {
            val coef: DoubleArray
            if (rampActive) {
                rampPos++
                val t = if (rampPos >= rampFrames) 1.0 else rampPos.toDouble() / rampFrames
                for (k in work.indices) work[k] = start[k] + (target[k] - start[k]) * t
                coef = work
                if (t >= 1.0) {
                    rampActive = false
                    System.arraycopy(target, 0, current, 0, current.size)
                }
            } else {
                coef = current
            }

            for (c in 0 until ch) {
                val idx = f * ch + c
                val base = c * BAND_COUNT * 2
                var x = input[idx].toDouble()
                for (b in 0 until BAND_COUNT) {
                    val k = b * COEFF_COUNT
                    val o = base + b * 2
                    val y = coef[k] * x + state[o]
                    state[o] = coef[k + 1] * x - coef[k + 3] * y + state[o + 1]
                    state[o + 1] = coef[k + 2] * x - coef[k + 4] * y
                    x = y
                }
                input[idx] = x.toFloat()
            }
        }

        // Buffer ended in the middle of a ramp: remember where we are so a
        // new gain change starts from the current coefficients.
        if (rampActive) System.arraycopy(work, 0, current, 0, current.size)
        return input
    }

    companion object {
        const val BAND_COUNT = 10
        const val MIN_GAIN_MB = -1500
        const val MAX_GAIN_MB = 1500
        private const val MAX_GAIN_DB = 15f
        private const val COEFF_COUNT = 5
        private const val BAND_Q = 0.71
        private const val RAMP_SECONDS = 0.01

        val CENTER_FREQS = floatArrayOf(
            31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
        )

        private fun identityCoeffs(): DoubleArray {
            val arr = DoubleArray(BAND_COUNT * COEFF_COUNT)
            identityInto(arr)
            return arr
        }

        private fun identityInto(arr: DoubleArray) {
            for (b in 0 until BAND_COUNT) setIdentity(arr, b * COEFF_COUNT)
        }

        private fun setIdentity(arr: DoubleArray, offset: Int) {
            arr[offset] = 1.0
            arr[offset + 1] = 0.0
            arr[offset + 2] = 0.0
            arr[offset + 3] = 0.0
            arr[offset + 4] = 0.0
        }

        /** RBJ peaking EQ. Output layout: b0, b1, b2, a1, a2 (all divided by a0). */
        private fun peakingCoeffs(fs: Double, fc: Double, gainDb: Double, out: DoubleArray, offset: Int) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * fc / fs
            val c = cos(w0)
            val alpha = sin(w0) / (2.0 * BAND_Q)
            val b0 = 1.0 + alpha * a
            val b1 = -2.0 * c
            val b2 = 1.0 - alpha * a
            val a0 = 1.0 + alpha / a
            val a1 = -2.0 * c
            val a2 = 1.0 - alpha / a
            val norm = 1.0 / a0
            out[offset] = b0 * norm
            out[offset + 1] = b1 * norm
            out[offset + 2] = b2 * norm
            out[offset + 3] = a1 * norm
            out[offset + 4] = a2 * norm
        }

        /**
         * Highest point (dB, never below 0) of the combined EQ frequency
         * response. Overlapping bands add up, so this is a better estimate of
         * the real boost than the largest single band gain.
         */
        fun maxResponseDb(gainsDb: FloatArray, sampleRate: Double = 48000.0): Float {
            val coef = DoubleArray(COEFF_COUNT)
            var peak = 0.0
            val points = 120
            for (p in 0 until points) {
                val freq = 20.0 * (20000.0 / 20.0).pow(p / (points - 1.0))
                if (freq >= sampleRate * 0.45) break
                val w = 2.0 * PI * freq / sampleRate
                val cw = cos(w)
                val sw = sin(w)
                val c2 = cos(2.0 * w)
                val s2 = sin(2.0 * w)
                var totalDb = 0.0
                for (b in 0 until BAND_COUNT) {
                    val g = gainsDb.getOrElse(b) { 0f }.coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB).toDouble()
                    val fc = CENTER_FREQS[b].toDouble()
                    if (g == 0.0 || fc >= sampleRate * 0.45) continue
                    peakingCoeffs(sampleRate, fc, g, coef, 0)
                    val numRe = coef[0] + coef[1] * cw + coef[2] * c2
                    val numIm = -(coef[1] * sw + coef[2] * s2)
                    val denRe = 1.0 + coef[3] * cw + coef[4] * c2
                    val denIm = -(coef[3] * sw + coef[4] * s2)
                    val num = sqrt(numRe * numRe + numIm * numIm)
                    val den = sqrt(denRe * denRe + denIm * denIm)
                    if (den > 0.0 && num > 0.0) totalDb += 20.0 * log10(num / den)
                }
                peak = max(peak, totalDb)
            }
            return peak.toFloat()
        }
    }
}