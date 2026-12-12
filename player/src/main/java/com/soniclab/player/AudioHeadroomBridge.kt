/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

/**
 * User headroom / preamp (-12..0 dB) applied before the effect chain so boosts
 * (EQ, enhancer, preset loudness) have less chance of clipping into the
 * final limiter. 0 dB = passthrough, which is also the default so a flat
 * chain adds no coloration; Auto Preamp lowers it when boosts need room.
 *
 * Loudness compensation only gives back part of the reduction, so some real
 * headroom always remains.
 */
object AudioHeadroomBridge {
    const val MIN_HEADROOM_DB = -12f
    private const val DEFAULT_HEADROOM_DB = 0f
    private const val COMPENSATION_RATIO = 0.5f
    private const val MAX_COMPENSATION_DB = 1.5f

    val processor = GainAudioProcessor().also { it.gainDb = DEFAULT_HEADROOM_DB }

    var headroomDb: Float
        get() = processor.gainDb
        set(value) {
            val db = value.coerceIn(MIN_HEADROOM_DB, 0f)
            processor.gainDb = db
            AudioGainBridge.effectCompensationDb =
                if (AudioGainBridge.loudnessMatchEnabled) {
                    (-db * COMPENSATION_RATIO).coerceIn(0f, MAX_COMPENSATION_DB)
                } else {
                    0f
                }
        }

    init {
        headroomDb = DEFAULT_HEADROOM_DB
    }
}