/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import kotlin.math.abs

private const val ROOM_FEEDBACK = 0.82f

// Koefisien umpan balik low-pass di loop comb: makin BESAR makin gelap.
// 0.65 ≈ 3 kHz. 0.25 (nilai lama) ≈ 10 kHz, terlalu terang dan cempreng.
private const val ROOM_DAMP = 0.65f
private const val ROOM_INPUT_GAIN = 0.25f
private const val ROOM_DENORMAL_GUARD = 1e-15f

private val COMB_TUNING_L = intArrayOf(1116, 1188, 1277, 1356)
private val COMB_TUNING_R = intArrayOf(1139, 1211, 1300, 1379)
private val ALLPASS_TUNING_L = intArrayOf(556, 441)
private val ALLPASS_TUNING_R = intArrayOf(579, 464)

internal class RoomReverb(sampleRate: Int) {

    var left = 0f
        private set
    var right = 0f
        private set

    private class Comb(size: Int, private val feedback: Float, private val damp: Float) {
        private val buf = FloatArray(size.coerceAtLeast(8))
        private var idx = 0
        private var store = 0f

        fun process(x: Float): Float {
            val out = buf[idx]
            var s = out * (1f - damp) + store * damp
            if (abs(s) < ROOM_DENORMAL_GUARD) s = 0f
            store = s
            buf[idx] = x + s * feedback
            if (++idx >= buf.size) idx = 0
            return out
        }
    }

    private class Allpass(size: Int) {
        private val buf = FloatArray(size.coerceAtLeast(8))
        private var idx = 0

        fun process(x: Float): Float {
            val delayed = buf[idx]
            val out = -x + delayed
            buf[idx] = x + delayed * 0.5f
            if (++idx >= buf.size) idx = 0
            return out
        }
    }

    private val scale = sampleRate / 44100.0
    private fun n(base: Int) = (base * scale).toInt()

    private val combsL = Array(COMB_TUNING_L.size) { Comb(n(COMB_TUNING_L[it]), ROOM_FEEDBACK, ROOM_DAMP) }
    private val combsR = Array(COMB_TUNING_R.size) { Comb(n(COMB_TUNING_R[it]), ROOM_FEEDBACK, ROOM_DAMP) }
    private val apL = Array(ALLPASS_TUNING_L.size) { Allpass(n(ALLPASS_TUNING_L[it])) }
    private val apR = Array(ALLPASS_TUNING_R.size) { Allpass(n(ALLPASS_TUNING_R[it])) }

    fun process(input: Float) {
        val x = input * ROOM_INPUT_GAIN

        var l = 0f
        var r = 0f
        for (i in combsL.indices) l += combsL[i].process(x)
        for (i in combsR.indices) r += combsR[i].process(x)
        for (i in apL.indices) l = apL[i].process(l)
        for (i in apR.indices) r = apR[i].process(r)

        left = l
        right = r
    }
}