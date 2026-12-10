/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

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
            store = out * (1f - damp) + store * damp
            buf[idx] = x + store * feedback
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

    private val combsL = listOf(1116, 1188, 1277, 1356).map { Comb(n(it), 0.82f, 0.25f) }
    private val combsR = listOf(1139, 1211, 1300, 1379).map { Comb(n(it), 0.82f, 0.25f) }
    private val apL = listOf(Allpass(n(556)), Allpass(n(441)))
    private val apR = listOf(Allpass(n(579)), Allpass(n(464)))

    fun process(input: Float) {
        val x = input * 0.25f

        var l = 0f
        var r = 0f
        for (c in combsL) l += c.process(x)
        for (c in combsR) r += c.process(x)
        for (a in apL) l = a.process(l)
        for (a in apR) r = a.process(r)

        left = l
        right = r
    }
}