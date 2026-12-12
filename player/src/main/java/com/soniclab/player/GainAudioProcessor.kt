/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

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
 * ramped linearly across each buffer to avoid clicks.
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

    private var appliedGain: Float = 1f

    private fun totalDb(): Float = gainDb + baseGainDb + autoGainDb + effectCompensationDb

    override fun isEffectActive(): Boolean {
        val active = gainDb != 0f || baseGainDb != 0f || autoGainDb != 0f || effectCompensationDb != 0f
        if (!active) appliedGain = 1f
        return active
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        val target = 10f.pow(totalDb() / 20f)
        val start = appliedGain
        appliedGain = target

        if (start == target || frames <= 0) {
            for (i in input.indices) input[i] *= target
            return input
        }

        val channels = (input.size / frames).coerceAtLeast(1)
        val step = (target - start) / frames
        for (i in input.indices) {
            val frame = i / channels
            val g = if (frame < frames) start + step * (frame + 1) else target
            input[i] *= g
        }
        return input
    }
}