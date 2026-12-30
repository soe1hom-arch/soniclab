/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */
package com.soniclab.toolkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class SpectralDenoiseTest {

    @Test
    fun zeroStrengthIsExactPassthrough() {
        val input = PcmData(FloatArray(4096) { (it % 17 - 8) / 20f }, 48_000, 1)
        val output = PcmProcessor.spectralDenoise(input, reductionDb = 0f)
        assertTrue(output === input)
    }

    @Test
    fun noiseProfileReducesSteadyNoiseAndRetainsDominantTone() {
        val sampleRate = 48_000
        val profileFrames = sampleRate / 2
        val measuredFrames = sampleRate
        val totalFrames = profileFrames + measuredFrames
        val rng = Random(1234)
        val mono = FloatArray(totalFrames)

        for (i in 0 until profileFrames) {
            mono[i] = (rng.nextFloat() * 2f - 1f) * 0.025f
        }
        for (i in profileFrames until totalFrames) {
            val tone = 0.22f * sin(2.0 * PI * 440.0 * i / sampleRate).toFloat()
            val noise = (rng.nextFloat() * 2f - 1f) * 0.025f
            mono[i] = tone + noise
        }

        val stereo = FloatArray(totalFrames * 2) { i -> mono[i / 2] }
        val output = PcmProcessor.spectralDenoise(
            PcmData(stereo, sampleRate, 2),
            reductionDb = 12f,
            profileDurationMs = 500
        )

        assertEquals(stereo.size, output.samples.size)
        assertTrue(output.samples.all { it.isFinite() && abs(it) <= 1f })
        for (i in 0 until totalFrames) {
            assertEquals("linked stereo channels must stay identical", output.samples[i * 2], output.samples[i * 2 + 1], 1e-6f)
        }

        // Evaluate a steady post-profile window, away from the transition.
        val start = profileFrames + sampleRate / 4
        val end = totalFrames - sampleRate / 4
        fun residualRms(samples: FloatArray): Pair<Double, Double> {
            var sinDot = 0.0
            var sinEnergy = 0.0
            for (i in start until end) {
                val basis = sin(2.0 * PI * 440.0 * i / sampleRate)
                sinDot += samples[i * 2] * basis
                sinEnergy += basis * basis
            }
            val amplitude = sinDot / sinEnergy
            var residual = 0.0
            for (i in start until end) {
                val estimatedTone = amplitude * sin(2.0 * PI * 440.0 * i / sampleRate)
                val error = samples[i * 2] - estimatedTone
                residual += error * error
            }
            return amplitude to sqrt(residual / (end - start))
        }

        val inputMetrics = residualRms(stereo)
        val outputMetrics = residualRms(output.samples)
        assertTrue("tone amplitude dropped too much: ${outputMetrics.first}", outputMetrics.first > 0.16)
        assertTrue(
            "noise floor did not fall: in=${inputMetrics.second} out=${outputMetrics.second}",
            outputMetrics.second < inputMetrics.second * 0.90
        )
    }

    @Test
    fun silenceRemainsFiniteAndSilent() {
        val silence = PcmData(FloatArray(9600), 48_000, 2)
        val out = PcmProcessor.spectralDenoise(silence, reductionDb = 18f)
        assertTrue(out.samples.all { it.isFinite() })
        assertTrue(out.samples.all { abs(it) < 1e-6f })
    }
}
