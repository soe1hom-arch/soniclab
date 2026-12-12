/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time bass/treble tone control using RBJ low/high-shelf biquads
 * (transposed direct form II, double precision).
 *
 * Works on every device (no AudioEffect session required) and on PCM16/float
 * tracks, and applies immediately to the currently playing track. At 0 dB
 * for both bands the filters are bypassed, so there is no coloration unless
 * the user changes something. The first buffer after a format change or
 * flush uses the target coefficients directly; later changes are ramped
 * across each buffer to avoid zipper noise, and the processor stays active
 * until the filters have ramped back to identity.
 *
 * State per channel: bass (z1, z2) then treble (z1, z2).
 */
class ToneAudioProcessor : PcmAudioProcessor() {

    @Volatile
    var bassDb: Float = 0f

    @Volatile
    var trebleDb: Float = 0f

    private var appliedBassDb = 0f
    private var appliedTrebleDb = 0f
    private var fresh = true

    // Layout: [bass b0 b1 b2 a1 a2][treble b0 b1 b2 a1 a2]
    private val current = identityCoeffs()
    private val target = identityCoeffs()
    private val work = DoubleArray(COEFF_TOTAL)
    private var state = DoubleArray(0)
    private var stateChannels = 0

    override fun isEffectActive(): Boolean =
        bassDb != 0f || trebleDb != 0f || appliedBassDb != 0f || appliedTrebleDb != 0f

    override fun onFormatChanged() {
        resetState()
    }

    override fun onFlush() {
        resetState()
    }

    private fun resetState() {
        state = DoubleArray(0)
        stateChannels = 0
        appliedBassDb = 0f
        appliedTrebleDb = 0f
        fresh = true
        identityInto(current)
        identityInto(target)
    }

    private fun ensureState(channels: Int) {
        if (channels != stateChannels || state.size != channels * STATE_PER_CHANNEL) {
            stateChannels = channels
            state = DoubleArray(channels * STATE_PER_CHANNEL)
        }
    }

    private fun computeTarget(bass: Float, treble: Float) {
        val fs = sampleRateHz.toDouble()
        if (bass == 0f) {
            setIdentity(target, 0)
        } else {
            shelfCoeffs(fs, BASS_FREQ_HZ.toDouble(), bass.toDouble(), true, target, 0)
        }
        if (treble == 0f) {
            setIdentity(target, COEFF_COUNT)
        } else {
            shelfCoeffs(fs, TREBLE_FREQ_HZ.toDouble(), treble.toDouble(), false, target, COEFF_COUNT)
        }
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        val ch = inputChannels.coerceAtLeast(1)
        ensureState(ch)

        val bass = bassDb.coerceIn(-6f, 6f)
        val treble = trebleDb.coerceIn(-6f, 6f)
        val changed = bass != appliedBassDb || treble != appliedTrebleDb
        if (changed) computeTarget(bass, treble)

        var ramping = changed
        if (changed && fresh) {
            // First buffer after configure/flush: apply the target at once.
            System.arraycopy(target, 0, current, 0, current.size)
            appliedBassDb = bass
            appliedTrebleDb = treble
            ramping = false
        }
        fresh = false

        val totalFrames = input.size / ch
        if (totalFrames <= 0) return input

        for (f in 0 until totalFrames) {
            val coef: DoubleArray
            if (ramping) {
                val t = (f + 1).toDouble() / totalFrames
                for (k in work.indices) work[k] = current[k] + (target[k] - current[k]) * t
                coef = work
            } else {
                coef = current
            }

            for (c in 0 until ch) {
                val idx = f * ch + c
                val base = c * STATE_PER_CHANNEL
                var x = input[idx].toDouble()

                // Bass shelf.
                var y = coef[0] * x + state[base]
                state[base] = coef[1] * x - coef[3] * y + state[base + 1]
                state[base + 1] = coef[2] * x - coef[4] * y
                x = y

                // Treble shelf (cascaded after bass).
                y = coef[5] * x + state[base + 2]
                state[base + 2] = coef[6] * x - coef[8] * y + state[base + 3]
                state[base + 3] = coef[7] * x - coef[9] * y

                input[idx] = y.toFloat()
            }
        }

        if (ramping) {
            System.arraycopy(target, 0, current, 0, current.size)
            appliedBassDb = bass
            appliedTrebleDb = treble
        }
        return input
    }

    private fun shelfCoeffs(
        fs: Double,
        fc: Double,
        gainDb: Double,
        isLow: Boolean,
        out: DoubleArray,
        offset: Int
    ) {
        // RBJ audio-eq-cookbook low/high shelf.
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * fc / fs
        val c = cos(w0)
        val alpha = sin(w0) / (2.0 * SHELF_Q)
        val sqrtA = sqrt(a)
        val signC = if (isLow) -1.0 else 1.0
        val signA1 = if (isLow) 1.0 else -1.0

        val ap1 = a + 1.0
        val am1 = a - 1.0
        val b0 = a * (ap1 + am1 * c * signC + 2.0 * sqrtA * alpha)
        val b1 = -2.0 * a * (ap1 * c + am1 * signC)
        val b2 = a * (ap1 + am1 * c * signC - 2.0 * sqrtA * alpha)
        val a0 = ap1 - am1 * c * signC + 2.0 * sqrtA * alpha
        val a1 = -2.0 * (am1 * signA1 + ap1 * c)
        val a2 = ap1 - am1 * c * signC - 2.0 * sqrtA * alpha

        val norm = 1.0 / a0
        out[offset] = b0 * norm
        out[offset + 1] = b1 * norm
        out[offset + 2] = b2 * norm
        out[offset + 3] = a1 * norm
        out[offset + 4] = a2 * norm
    }

    companion object {
        private const val BASS_FREQ_HZ = 150f
        private const val TREBLE_FREQ_HZ = 3200f
        private const val SHELF_Q = 0.71
        private const val COEFF_COUNT = 5
        private const val COEFF_TOTAL = COEFF_COUNT * 2
        private const val STATE_PER_CHANNEL = 4

        private fun identityCoeffs(): DoubleArray {
            val arr = DoubleArray(COEFF_TOTAL)
            identityInto(arr)
            return arr
        }

        private fun identityInto(arr: DoubleArray) {
            setIdentity(arr, 0)
            setIdentity(arr, COEFF_COUNT)
        }

        private fun setIdentity(arr: DoubleArray, offset: Int) {
            arr[offset] = 1.0
            arr[offset + 1] = 0.0
            arr[offset + 2] = 0.0
            arr[offset + 3] = 0.0
            arr[offset + 4] = 0.0
        }
    }
}