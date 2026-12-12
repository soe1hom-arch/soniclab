/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/**
 * Stereo balance: [-1..1], -1 = full left, 0 = center, +1 = full right.
 *
 * Only the far channel is attenuated, by cos(|balance| * pi/2); the near
 * channel stays at unity. The center is exactly unity (no level jump when
 * leaving 0) and nothing is ever boosted. Gain changes are ramped across
 * each buffer to avoid clicks, and the processor stays active until both
 * gains have returned to unity. Passthrough for mono. Runs on the audio thread.
 */
class BalanceAudioProcessor : PcmAudioProcessor() {

    @Volatile
    var balance: Float = 0f

    // NaN = nothing applied yet; the next buffer snaps to its target.
    private var appliedL = Float.NaN
    private var appliedR = Float.NaN

    override fun isEffectActive(): Boolean {
        if (inputChannels < 2) return false
        if (balance != 0f) return true
        val l = appliedL
        val r = appliedR
        return (!l.isNaN() && l != 1f) || (!r.isNaN() && r != 1f)
    }

    override fun onFormatChanged() {
        appliedL = Float.NaN
        appliedR = Float.NaN
    }

    override fun onFlush() {
        appliedL = Float.NaN
        appliedR = Float.NaN
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        val channels = inputChannels
        if (channels < 2 || frames <= 0) return input

        val b = balance.coerceIn(-1f, 1f)
        val far = snap(cos(abs(b) * (PI / 2.0)).toFloat())
        val targetL = if (b > 0f) far else 1f
        val targetR = if (b < 0f) far else 1f

        val startL = if (appliedL.isNaN()) targetL else appliedL
        val startR = if (appliedR.isNaN()) targetR else appliedR
        appliedL = targetL
        appliedR = targetR

        if (startL == 1f && startR == 1f && targetL == 1f && targetR == 1f) return input

        val frameCount = minOf(frames, input.size / channels)
        val stepL = (targetL - startL) / frameCount
        val stepR = (targetR - startR) / frameCount

        var index = 0
        for (f in 0 until frameCount) {
            input[index] *= startL + stepL * (f + 1)
            input[index + 1] *= startR + stepR * (f + 1)
            index += channels
        }
        return input
    }

    private fun snap(value: Float): Float = when {
        value < 1e-4f -> 0f
        value > 1f - 1e-6f -> 1f
        else -> value
    }
}