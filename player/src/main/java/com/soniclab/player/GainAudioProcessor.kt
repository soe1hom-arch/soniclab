/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import kotlin.math.abs
import kotlin.math.pow

/**
 * Per-track gain in dB. Independent stages sum together so system
 * toggles never disturb the user's sound:
 *
 * - [gainDb]: fixed gain (e.g. pre-effect headroom),
 * - [baseGainDb]: user/preset loudness boost (never touched by toggles),
 * - [autoGainDb]: ReplayGain auto-normalization (0 when disabled),
 * - [effectCompensationDb]: conservative makeup gain for loudness matching.
 *
 * 0 dB total = passthrough. Runs on the audio thread. Gain changes are
 * ramped linearly across each buffer to avoid clicks, and the processor
 * stays active until the ramp has returned to unity. After a flush or format
 * change the gain snaps to its target instead of ramping from 0 dB.
 */
class GainAudioProcessor : PcmAudioProcessor() {

    @Volatile
    var gainDb: Float = 0f

    /** User/preset loudness boost; only the effects UI writes this. */
    @Volatile
    var baseGainDb: Float = 0f

    /** Auto-normalization gain; the player writes this per track. */
    @Volatile
    var autoGainDb: Float = 0f

    /** Conservative makeup gain that offsets user-selected pre-effect headroom. */
    @Volatile
    var effectCompensationDb: Float = 0f

    // NaN = no gain applied yet; the next buffer snaps to its target.
    private var appliedGain: Float = Float.NaN

    private fun totalDb(): Float =
        (gainDb + baseGainDb + autoGainDb + effectCompensationDb).coerceIn(MIN_DB, MAX_DB)

    private fun targetLinear(): Float {
        val target = 10f.pow(totalDb() / 20f)
        return if (abs(target - 1f) < 1e-6f) 1f else target
    }

    override fun isEffectActive(): Boolean {
        if (targetLinear() != 1f) return true
        val applied = appliedGain
        return !applied.isNaN() && applied != 1f
    }

    override fun onFormatChanged() {
        appliedGain = Float.NaN
    }

    override fun onFlush() {
        appliedGain = Float.NaN
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        val target = targetLinear()
        val start = if (appliedGain.isNaN()) target else appliedGain
        appliedGain = target

        if (frames <= 0 || input.isEmpty()) return input

        if (start == target) {
            if (target == 1f) return input
            for (i in input.indices) input[i] *= target
            return input
        }

        val channels = (input.size / frames).coerceAtLeast(1)
        val step = (target - start) / frames
        val rampEnd = minOf(input.size, frames * channels)
        var idx = 0
        var frame = 0
        while (idx < rampEnd) {
            val g = start + step * (frame + 1)
            val frameEnd = idx + channels
            while (idx < frameEnd && idx < rampEnd) {
                input[idx] *= g
                idx++
            }
            frame++
        }
        while (idx < input.size) {
            input[idx] *= target
            idx++
        }
        return input
    }

    private companion object {
        const val MIN_DB = -80f
        const val MAX_DB = 24f
    }
}