/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.soniclab.ai.AiEnhancer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

class AudioProcessorsTest {

    private val stereoPcm16 = AudioProcessor.AudioFormat(44100, 2, C.ENCODING_PCM_16BIT)
    private val monoPcm16 = AudioProcessor.AudioFormat(44100, 1, C.ENCODING_PCM_16BIT)
    private val stereoFloat = AudioProcessor.AudioFormat(44100, 2, C.ENCODING_PCM_FLOAT)
    private val monoFloat = AudioProcessor.AudioFormat(44100, 1, C.ENCODING_PCM_FLOAT)

    private fun pcm16(vararg values: Short): ByteBuffer {
        val b = ByteBuffer.allocate(values.size * 2).order(ByteOrder.nativeOrder())
        values.forEach { b.putShort(it) }
        b.flip()
        return b
    }

    private fun floats(vararg values: Float): ByteBuffer {
        val b = ByteBuffer.allocate(values.size * 4).order(ByteOrder.nativeOrder())
        values.forEach { b.putFloat(it) }
        b.flip()
        return b
    }

    private fun readShorts(buffer: ByteBuffer): ShortArray {
        val out = ShortArray(buffer.remaining() / 2)
        var i = 0
        while (buffer.hasRemaining()) out[i++] = buffer.short
        return out
    }

    private fun readFloats(buffer: ByteBuffer): FloatArray {
        val out = FloatArray(buffer.remaining() / 4)
        var i = 0
        while (buffer.hasRemaining()) out[i++] = buffer.float
        return out
    }

    private class FakeHrtfRenderer(var fails: Boolean = false, val failAfter: Int = Int.MAX_VALUE) : HrtfRenderer {
        val angles = mutableListOf<Float>()
        var lastElevation = 0f
        var lastWet = 0f
        var lastDistance = 1f
        var lastRoomSize = 0.5f
        var lastItdScale = 1f
        var released = false

        override fun process(
            input: FloatArray,
            output: FloatArray,
            frames: Int,
            azimuthDegrees: Float,
            elevationDegrees: Float,
            reverbWet: Float
        ): Boolean {
            angles.add(azimuthDegrees)
            if (fails || angles.size > failAfter) return false
            for (i in 0 until frames) {
                output[2 * i] = input[i] * if (azimuthDegrees > 0f) 1f else 0.5f
                output[2 * i + 1] = input[i] * if (azimuthDegrees > 0f) 0.5f else 1f
            }
            return true
        }

        override fun processAdvanced(
            input: FloatArray,
            output: FloatArray,
            frames: Int,
            azimuthDegrees: Float,
            elevationDegrees: Float,
            reverbWet: Float,
            distanceMeters: Float,
            roomSize: Float,
            itdScale: Float
        ): Boolean {
            lastElevation = elevationDegrees
            lastWet = reverbWet
            lastDistance = distanceMeters
            lastRoomSize = roomSize
            lastItdScale = itdScale
            return process(input, output, frames, azimuthDegrees, elevationDegrees, reverbWet)
        }

        override fun release() {
            released = true
        }
    }

    @Test
    fun enhancer_dropsPartialFramesWhenDisabledAndDoesNotReplayThem() {
        AudioBypassBridge.masterEffectsEnabled = true
        AudioBypassBridge.abBypass = false
        val p = EnhanceAudioProcessor()
        p.enhancer = object : AiEnhancer {
            override val isAiModelLoaded = false
            override val displayName = "test passthrough"
            override fun enhance(samples: FloatArray): FloatArray = samples
        }
        p.configure(stereoFloat)
        p.enabled = true

        // This is smaller than one 10 ms processing chunk and is buffered.
        p.queueInput(floats(*FloatArray(100) { 0.35f }))
        assertFalse(p.getOutput().hasRemaining())

        // The first buffer after disabling clears stale partial data and passes through.
        p.enabled = false
        p.queueInput(floats(*FloatArray(20) { 0.10f }))
        assertArrayEquals(FloatArray(20) { 0.10f }, readFloats(p.getOutput()), 1e-6f)

        // Re-enable with exactly one full chunk. None of the old 0.35 samples may leak.
        p.enabled = true
        p.queueInput(floats(*FloatArray(441 * 2) { 0.20f }))
        val output = readFloats(p.getOutput())
        assertEquals(441 * 2, output.size)
        assertArrayEquals(FloatArray(output.size) { 0.20f }, output, 1e-6f)
        p.reset()
        AudioBypassBridge.masterEffectsEnabled = true
        AudioBypassBridge.abBypass = false
    }

    @Test
    fun spatial_hrtfStatusReportsUnavailableWhenSofaAssetIsMissing() {
        val p = SpatialAudioProcessor()
        p.mode = SpatialAudioProcessor.MODE_HRTF
        p.configure(stereoFloat)
        assertEquals(HrtfStatus.UNAVAILABLE, p.hrtfStatus)
        p.reset()
    }

    @Test
    fun spatial_hrtfStatusReportsActiveAfterRendererInitialization() {
        val p = SpatialAudioProcessor { _, _ -> FakeHrtfRenderer() }
        p.setSofaData(byteArrayOf(1))
        p.mode = SpatialAudioProcessor.MODE_HRTF
        p.configure(stereoFloat)
        assertEquals(HrtfStatus.ACTIVE, p.hrtfStatus)
        p.reset()
    }

    @Test
    fun spatial_hrtfStatusReportsFailureWhenRendererStopsProcessing() {
        val p = SpatialAudioProcessor { _, _ -> FakeHrtfRenderer(fails = true) }
        p.setSofaData(byteArrayOf(1))
        p.mode = SpatialAudioProcessor.MODE_HRTF
        p.configure(stereoFloat)
        assertEquals(HrtfStatus.ACTIVE, p.hrtfStatus)

        p.queueInput(floats(0.2f, -0.2f))
        p.getOutput()

        assertEquals(HrtfStatus.FAILED, p.hrtfStatus)
        p.reset()
    }


    @Test
    fun masteringDynamics_isStereoLinkedAndReducesPeaks() {
        val p = MasteringDynamicsAudioProcessor()
        p.configure(stereoFloat)
        p.enabled = true
        p.thresholdDb = -18f
        p.ratio = 4f
        p.attackMs = 2f
        p.releaseMs = 100f
        p.kneeDb = 0f
        p.mix = 1f
        val values = FloatArray(441 * 2) { 0.8f }
        p.queueInput(floats(*values))
        val output = readFloats(p.getOutput())
        assertTrue(output[output.size - 2] < 0.8f)
        assertEquals(output[output.size - 2], output[output.size - 1], 1e-6f)
        assertTrue(p.gainReductionDb < 0f)
        p.reset()
    }

    @Test
    fun masteringDynamics_disabledIsExactPassthrough() {
        val p = MasteringDynamicsAudioProcessor()
        p.configure(stereoFloat)
        val values = floatArrayOf(0.2f, -0.7f, 0.4f, -0.1f)
        p.queueInput(floats(*values))
        assertArrayEquals(values, readFloats(p.getOutput()), 0f)
        p.reset()
    }

    // --- SpatialAudioProcessor ---

    @Test
    fun spatial_hrtf8d_rendersStereoAsTwoRotatingSources() {
        val engines = mutableListOf<FakeHrtfRenderer>()
        val p = SpatialAudioProcessor { _, _ ->
            FakeHrtfRenderer().also { engines.add(it) }
        }
        p.setSofaData(byteArrayOf(1))
        p.mode = SpatialAudioProcessor.MODE_HRTF_8D
        p.configure(stereoFloat)
        p.queueInput(floats(*FloatArray(600) { if (it % 2 == 0) 0.4f else -0.4f }))
        val out = readFloats(p.getOutput())

        assertEquals(2, engines.size)
        assertEquals(2, engines[0].angles.size)
        assertEquals(2, engines[1].angles.size)
        assertEquals(30f, engines[0].angles[0], 1e-5f)
        assertEquals(-30f, engines[1].angles[0], 1e-5f)
        assertTrue(engines[0].angles[1] < engines[0].angles[0])
        assertEquals(60f, engines[0].angles[1] - engines[1].angles[1], 1e-5f)
        assertEquals(0.082f, out[0], 1e-6f)
        assertEquals(-0.082f, out[1], 1e-6f)
        p.reset()
        assertTrue(engines.all { it.released })
    }

    @Test
    fun spatial_hrtf_monoUsesOneCenteredSource() {
        val engines = mutableListOf<FakeHrtfRenderer>()
        val p = SpatialAudioProcessor { _, _ ->
            FakeHrtfRenderer().also { engines.add(it) }
        }
        p.setSofaData(byteArrayOf(1))
        p.mode = SpatialAudioProcessor.MODE_HRTF
        p.configure(AudioProcessor.AudioFormat(44100, 1, C.ENCODING_PCM_FLOAT))
        p.queueInput(floats(0.4f))
        val out = readFloats(p.getOutput())

        assertEquals(1, engines.size)
        assertEquals(0f, engines.single().angles.single(), 0f)
        assertEquals(0.164f, out[0], 1e-6f)
        assertEquals(0.328f, out[1], 1e-6f)
        p.reset()
    }

    @Test
    fun spatial_hrtf_failedSecondSourceReleasesBothAndFallsBack() {
        val engines = mutableListOf<FakeHrtfRenderer>()
        val p = SpatialAudioProcessor { _, _ ->
            FakeHrtfRenderer(fails = engines.size == 1).also { engines.add(it) }
        }
        p.setSofaData(byteArrayOf(1))
        p.mode = SpatialAudioProcessor.MODE_HRTF
        p.configure(stereoFloat)
        p.queueInput(floats(0.4f, -0.2f))
        val out = readFloats(p.getOutput())

        assertEquals(2, engines.size)
        assertTrue(engines.all { it.released })
        assertArrayEquals(floatArrayOf(0.328f, -0.164f), out, 1e-6f)
    }

    @Test
    fun spatial_hrtf_failedSecondInitializationReleasesFirst() {
        val first = FakeHrtfRenderer()
        var attempts = 0
        val p = SpatialAudioProcessor { _, _ ->
            if (attempts++ == 0) first else null
        }
        p.setSofaData(byteArrayOf(1))
        p.mode = SpatialAudioProcessor.MODE_HRTF
        p.configure(stereoFloat)
        p.queueInput(floats(0.4f, -0.2f))

        assertEquals(2, attempts)
        assertTrue(first.released)
        assertTrue(first.angles.isEmpty())
        assertArrayEquals(floatArrayOf(0.328f, -0.164f), readFloats(p.getOutput()), 1e-6f)
    }

    @Test
    fun spatial_hrtf_failureAfterFirstChunkPreservesRemainingInput() {
        val engines = mutableListOf<FakeHrtfRenderer>()
        val p = SpatialAudioProcessor { _, _ ->
            FakeHrtfRenderer(failAfter = if (engines.size == 1) 1 else Int.MAX_VALUE)
                .also { engines.add(it) }
        }
        p.setSofaData(byteArrayOf(1))
        p.mode = SpatialAudioProcessor.MODE_HRTF
        p.configure(stereoFloat)
        p.queueInput(floats(*FloatArray(600) { if (it % 2 == 0) 0.4f else -0.2f }))
        val out = readFloats(p.getOutput())

        assertTrue(engines.all { it.released })
        assertEquals(0.123f, out[0], 1e-6f)
        assertEquals(0f, out[1], 1e-6f)
        assertEquals(0.328f, out[512], 1e-6f)
        assertEquals(-0.164f, out[513], 1e-6f)
    }

    @Test
    fun spatial_3D_upmixesMonoToStereo() {
        val p = SpatialAudioProcessor()
        p.mode = SpatialAudioProcessor.MODE_3D
        val configured = p.configure(monoPcm16)
        assertEquals(2, configured.channelCount)
        assertTrue(p.isActive)

        p.queueInput(pcm16(1000, -1000, 2000, -2000))
        val out = readShorts(p.getOutput())
        assertEquals(8, out.size) // 4 frames x 2 channels
    }

    @Test
    fun spatial_8D_worksOnFloatStereo() {
        val p = SpatialAudioProcessor()
        p.mode = SpatialAudioProcessor.MODE_8D
        val configured = p.configure(stereoFloat)
        assertEquals(C.ENCODING_PCM_FLOAT, configured.encoding)

        p.queueInput(floats(0.5f, -0.5f, 0.25f, -0.25f))
        val out = p.getOutput()
        assertEquals(4 * 4, out.remaining()) // 2 frames x 2ch x 4 bytes
    }

    @Test
    fun spatial_3D8D_keepsCenterAudible() {
        val p = SpatialAudioProcessor()
        p.mode = SpatialAudioProcessor.MODE_3D_8D
        p.panDepth = 0.6f
        p.configure(stereoFloat)
        val center = FloatArray(64) { 0.5f }
        p.queueInput(floats(*center))
        val out = readFloats(p.getOutput())
        assertEquals(64, out.size)
        var minAbs = 1f
        for (v in out) minAbs = minOf(minAbs, abs(v))
        assertTrue("3D+8D must keep the center audible on headphones (min=$minAbs)", minAbs > 0.2f)
    }

    @Test
    fun spatial_8D_panDepth_keepsFarChannelAudible() {
        val p = SpatialAudioProcessor()
        p.mode = SpatialAudioProcessor.MODE_8D
        p.panDepth = 0.5f
        p.configure(stereoFloat)
        p.queueInput(floats(*FloatArray(64) { 0.5f }))
        val out = readFloats(p.getOutput())
        var minAbs = 1f
        for (v in out) minAbs = minOf(minAbs, abs(v))
        assertTrue("8D pan must not silence a channel (min=$minAbs)", minAbs > 0.1f)
    }

    @Test
    fun spatial_8D_preservesStereoSideInformation() {
        val p = SpatialAudioProcessor().apply { mode = SpatialAudioProcessor.MODE_8D }
        p.configure(stereoFloat)
        val frames = 2048
        val source = FloatArray(frames * 2) { i ->
            val sample = (0.2 * sin(2.0 * PI * 1000.0 * (i / 2) / 44100.0)).toFloat()
            if (i % 2 == 0) sample else -sample
        }
        p.queueInput(floats(*source))
        val out = readFloats(p.getOutput())
        val sourceEnergy = source.drop(512).sumOf { it.toDouble() * it }
        val outputEnergy = out.drop(512).sumOf { it.toDouble() * it }
        assertTrue("stereo side should remain audible", outputEnergy / sourceEnergy > 0.10)
    }

    @Test
    fun spatial_8D_rotatesAcrossFullCycleWithoutSilence() {
        val p = SpatialAudioProcessor().apply {
            mode = SpatialAudioProcessor.MODE_8D
            rotationSeconds = 8f
            panDepth = 0.6f
        }
        p.configure(stereoFloat)
        val rate = 44100
        val window = rate / 5
        var firstLeft = 0.0
        var firstRight = 0.0
        var secondLeft = 0.0
        var secondRight = 0.0
        for (start in 0 until rate * 8 step 1024) {
            val frames = minOf(1024, rate * 8 - start)
            val input = FloatArray(frames * 2) { i ->
                (0.2 * sin(2.0 * PI * 1000.0 * (start + i / 2) / rate)).toFloat()
            }
            p.queueInput(floats(*input))
            val out = readFloats(p.getOutput())
            assertEquals(input.size, out.size)
            for (frame in 0 until frames) {
                val left = out[frame * 2]
                val right = out[frame * 2 + 1]
                assertTrue(left.isFinite() && right.isFinite())
                val position = start + frame
                if (position in (rate * 2 - window)..(rate * 2 + window)) {
                    firstLeft += left * left
                    firstRight += right * right
                }
                if (position in (rate * 6 - window)..(rate * 6 + window)) {
                    secondLeft += left * left
                    secondRight += right * right
                }
            }
        }
        assertTrue("rotation should move towards right", firstRight > firstLeft * 2)
        assertTrue("rotation should move towards left", secondLeft > secondRight * 2)
        assertTrue("both channels remain audible", firstLeft > 1.0 && secondRight > 1.0)
    }

    @Test
    fun spatial_off_passesThroughStereo() {

        val p = SpatialAudioProcessor()
        p.mode = SpatialAudioProcessor.MODE_OFF
        p.configure(stereoPcm16)
        val input = pcm16(5000, -5000, 3000, -3000)
        p.queueInput(input)
        val out = p.getOutput()
        assertEquals(8, out.remaining())
        assertArrayEquals(shortArrayOf(5000, -5000, 3000, -3000), readShorts(out))
    }

    @Test
    fun spatial_modeToggle_appliesWithoutReconfigure() {
        val p = SpatialAudioProcessor()
        p.mode = SpatialAudioProcessor.MODE_OFF
        p.configure(stereoPcm16)
        p.queueInput(pcm16(5000, -5000))
        assertArrayEquals(shortArrayOf(5000, -5000), readShorts(p.getOutput()))

        // Toggling mid-stream takes effect on the next buffer without a flush.
        p.mode = SpatialAudioProcessor.MODE_3D
        p.queueInput(pcm16(5000, -5000))
        val out = readShorts(p.getOutput())
        assertNotEquals(shortArrayOf(5000, -5000).toList(), out.toList())
    }

    // --- LimiterAudioProcessor ---

    @Test
    fun limiter_reducesPeakToThreshold() {
        val p = LimiterAudioProcessor()
        p.enabled = true
        p.threshold = LimiterAudioProcessor.DEFAULT_THRESHOLD
        p.configure(stereoFloat)
        p.queueInput(floats(2f, -2f, 0.5f, 0.5f))
        val out = readFloats(p.getOutput())
        assertEquals(4, out.size)
        var peak = 0f
        for (v in out) peak = max(peak, abs(v))
        assertTrue("peak must be limited to threshold, got $peak", peak <= 0.981f)
    }

    @Test
    fun limiter_releasesAccordingToAudioTimeRegardlessOfBufferSize() {
        val rate = 44100
        val durationFrames = rate * 120 / 1000
        val initialGain = LimiterAudioProcessor.DEFAULT_THRESHOLD / 2f
        val expectedGain = 1f - (1f - initialGain) * kotlin.math.exp(-1f)

        for (bufferFrames in listOf(64, 1024, 4096)) {
            val p = LimiterAudioProcessor()
            p.configure(stereoFloat)
            p.queueInput(floats(2f, -1f))
            val limited = readFloats(p.getOutput())
            assertEquals(LimiterAudioProcessor.DEFAULT_THRESHOLD, limited[0], 1e-6f)
            assertEquals(-limited[0] / 2f, limited[1], 1e-6f)

            var remaining = durationFrames
            var output = FloatArray(0)
            while (remaining > 0) {
                val count = minOf(bufferFrames, remaining)
                val input = FloatArray(count * 2) { if (it % 2 == 0) 0.1f else -0.05f }
                p.queueInput(floats(*input))
                output = readFloats(p.getOutput())
                remaining -= count
            }
            assertEquals(expectedGain, output[output.size - 2] / 0.1f, 0.001f)
            assertEquals(-output[output.size - 2] / 2f, output.last(), 1e-6f)
        }
    }

    @Test
    fun limiter_staysActiveForSafety() {
        val p = LimiterAudioProcessor()
        p.enabled = false
        p.configure(stereoFloat)
        p.queueInput(floats(2f, -2f))
        val peak = readFloats(p.getOutput()).maxOf { abs(it) }
        assertTrue("safety limiter must remain active", peak <= 0.981f)
    }

    @Test
    fun spatial_3D_preservesCenterAtMaximumWidth() {
        val p = SpatialAudioProcessor()
        p.mode = SpatialAudioProcessor.MODE_3D
        p.widthStrength = 1f
        p.configure(stereoFloat)
        p.queueInput(floats(*FloatArray(8) { 0.5f }))
        val out = readFloats(p.getOutput())
        for (v in out) {
            assertEquals(0.5f, v, 1e-6f)
        }
    }

    @Test
    fun spatial_3D_zeroWidthPreservesStereo() {
        val p = SpatialAudioProcessor().apply {
            mode = SpatialAudioProcessor.MODE_3D
            widthStrength = 0f
        }
        p.configure(stereoFloat)
        val samples = floatArrayOf(0.6f, -0.2f, -0.4f, 0.7f)
        p.queueInput(floats(*samples))
        assertArrayEquals(samples, readFloats(p.getOutput()), 1e-6f)
    }

    @Test
    fun spatial_3D_widensWithoutChangingMonoSum() {
        val p = SpatialAudioProcessor().apply {
            mode = SpatialAudioProcessor.MODE_3D
            widthStrength = 1f
        }
        p.configure(stereoFloat)
        p.queueInput(floats(0.6f, -0.2f))
        val out = readFloats(p.getOutput())
        assertEquals(0.672f, out[0], 1e-6f)
        assertEquals(-0.272f, out[1], 1e-6f)
        assertEquals(0.4f, out[0] + out[1], 1e-6f)
    }

    @Test
    fun spatial_3D_overshootReachesLimiterIntact() {
        val spatial = SpatialAudioProcessor().apply {
            mode = SpatialAudioProcessor.MODE_3D
            widthStrength = 1f
        }
        val pipeline = DspFramePipeline(listOf(spatial, LimiterAudioProcessor()))
        pipeline.configure(stereoFloat)
        val out = readFloats(pipeline.process(floats(0.95f, -0.35f), C.ENCODING_PCM_FLOAT))
        assertEquals(LimiterAudioProcessor.DEFAULT_THRESHOLD, out[0], 1e-5f)
        assertEquals(-0.467f / 1.067f, out[1] / out[0], 1e-5f)
    }

    @Test
    fun spatial_surround_addsShortCrossChannelEarlyReflection() {
        val p = SpatialAudioProcessor().apply { mode = SpatialAudioProcessor.MODE_SURROUND }
        p.configure(stereoFloat)
        val frames = 1200
        val input = FloatArray(frames * 2)
        input[0] = 0.5f // left-only impulse
        p.queueInput(floats(*input))
        val out = readFloats(p.getOutput())
        val reflectedRight = out[926 * 2 + 1]
        assertTrue("surround should create a short cross-channel reflection", reflectedRight > 0.005f)
        assertTrue(out.all { it.isFinite() })
    }

    @Test
    fun spatial_surround_reservesHeadroomForRoomEcho() {
        val p = SpatialAudioProcessor()
        p.mode = SpatialAudioProcessor.MODE_SURROUND
        p.configure(stereoFloat)
        p.queueInput(floats(*FloatArray(4096) { if (it % 2 == 0) 0.95f else -0.95f }))
        val peak = readFloats(p.getOutput()).maxOf { abs(it) }
        assertTrue("surround must keep echo peaks below full scale", peak <= 1.0f)
    }

    // --- BalanceAudioProcessor ---

    @Test
    fun balance_pansLeft() {
        val p = BalanceAudioProcessor()
        p.balance = -1f
        p.configure(stereoPcm16)
        p.queueInput(pcm16(16000, -8000))
        val out = readShorts(p.getOutput())
        assertTrue(abs(out[0] - 16000) <= 1) // left stays full (16-bit rounding)
        assertEquals(0, out[1].toInt()) // right muted
    }

    @Test
    fun balance_center_passesThrough() {
        val p = BalanceAudioProcessor()
        p.balance = 0f
        p.configure(stereoPcm16)
        p.queueInput(pcm16(16000, -8000))
        assertArrayEquals(shortArrayOf(16000, -8000), readShorts(p.getOutput()))
    }

    // --- GainAudioProcessor ---

    @Test
    fun gain_6dB_doublesAmplitude() {
        val p = GainAudioProcessor()
        p.gainDb = 6.02f
        p.configure(stereoPcm16)
        p.queueInput(pcm16(8000, -4000))
        val out = readShorts(p.getOutput())
        assertTrue(abs(out[0] - 16000) <= 2)
        assertTrue(abs(out[1] + 8000) <= 2)
    }

    @Test
    fun gain_pcm16StillSaturatesOvershoot() {
        val p = GainAudioProcessor()
        p.gainDb = 6.02f
        p.configure(stereoPcm16)
        p.queueInput(pcm16(30000, -30000))
        assertArrayEquals(shortArrayOf(Short.MAX_VALUE, Short.MIN_VALUE), readShorts(p.getOutput()))
    }

    @Test
    fun gain_baseAndAutoAreAdditive() {
        val p = GainAudioProcessor()
        p.configure(stereoFloat)
        // +6 dB preset boost canceled by -6 dB auto normalization -> passthrough.
        p.baseGainDb = 6f
        p.autoGainDb = -6f
        p.queueInput(floats(0.5f, -0.25f))
        val flat = readFloats(p.getOutput())
        assertEquals(0.5f, flat[0], 1e-6f)
        assertEquals(-0.25f, flat[1], 1e-6f)
        // Disabling auto normalization keeps the preset boost (never zeroed).
        p.autoGainDb = 0f
        p.queueInput(floats(0.5f, -0.25f))
        val boosted = readFloats(p.getOutput())
        val expected = 0.5f * 10f.pow(6f / 20f)
        assertEquals(expected, boosted[0], 1e-5f)
        assertEquals(-expected / 2f, boosted[1], 1e-5f)
    }

    @Test
    fun gain_compensationWorksWithoutOtherGainAndCanBeDisabled() {
        val p = GainAudioProcessor()
        p.configure(stereoFloat)
        p.effectCompensationDb = 1.5f
        p.queueInput(floats(0.5f, -0.25f))
        val boosted = readFloats(p.getOutput())
        val expected = 0.5f * 10f.pow(1.5f / 20f)
        assertEquals(expected, boosted[0], 1e-6f)
        assertEquals(-expected / 2f, boosted[1], 1e-6f)

        p.effectCompensationDb = 0f
        p.queueInput(floats(0.5f, -0.25f))
        assertArrayEquals(floatArrayOf(0.5f, -0.25f), readFloats(p.getOutput()), 0f)
    }

    @Test
    fun headroomToggleRestoresSavedLevelAndCompensation() {
        val savedDb = AudioHeadroomBridge.headroomDb
        val savedEnabled = AudioHeadroomBridge.enabled
        val savedMatch = AudioGainBridge.loudnessMatchEnabled
        try {
            AudioGainBridge.loudnessMatchEnabled = true
            AudioHeadroomBridge.enabled = true
            AudioHeadroomBridge.headroomDb = -2f
            assertEquals(-2f, AudioHeadroomBridge.processor.gainDb, 0f)
            assertEquals(2f, AudioGainBridge.effectCompensationDb, 0f)

            AudioHeadroomBridge.enabled = false
            assertEquals(-2f, AudioHeadroomBridge.headroomDb, 0f)
            assertEquals(0f, AudioHeadroomBridge.processor.gainDb, 0f)
            assertEquals(0f, AudioGainBridge.effectCompensationDb, 0f)

            AudioHeadroomBridge.enabled = true
            assertEquals(-2f, AudioHeadroomBridge.processor.gainDb, 0f)
            assertEquals(2f, AudioGainBridge.effectCompensationDb, 0f)
            AudioHeadroomBridge.headroomDb = -1f
            assertEquals(-1f, AudioHeadroomBridge.processor.gainDb, 0f)
            assertEquals(1f, AudioGainBridge.effectCompensationDb, 0f)
        } finally {
            AudioGainBridge.loudnessMatchEnabled = savedMatch
            AudioHeadroomBridge.headroomDb = savedDb
            AudioHeadroomBridge.enabled = savedEnabled
        }
    }

    // --- ToneAudioProcessor ---

    @Test
    fun tone_zeroDb_isExactPassthrough() {
        val p = ToneAudioProcessor()
        p.bassDb = 0f
        p.trebleDb = 0f
        p.configure(monoPcm16)
        val input = pcm16(*ShortArray(64) { (sin(it * 0.1) * 10000).toInt().toShort() })
        val expected = readShorts(ByteBuffer.wrap(input.array()).order(ByteOrder.nativeOrder()))
        p.queueInput(input)
        assertArrayEquals(expected, readShorts(p.getOutput()))
    }

    @Test
    fun tone_bassBoost_raisesLowFrequency() {
        val input = sineBuffer(220f, 4096, 44100)
        val flat = ToneAudioProcessor().apply {
            bassDb = 0f
            trebleDb = 0f
            configure(monoPcm16)
            queueInput(input.duplicate().order(ByteOrder.nativeOrder()))
        }
        val baseline = rms(readShorts(flat.getOutput()))
        val p = ToneAudioProcessor()
        p.bassDb = 6f
        p.trebleDb = 0f
        p.configure(monoPcm16)
        p.queueInput(sineBuffer(220f, 4096, 44100))
        val boosted = readShorts(p.getOutput())
        assertTrue("bass boost must raise low-frequency RMS", rms(boosted) > baseline * 1.05f)
    }

    @Test
    fun tone_trebleBoost_raisesHighFrequency() {
        val p = ToneAudioProcessor()
        p.bassDb = 0f
        p.trebleDb = 6f
        p.configure(monoPcm16)
        p.queueInput(sineBuffer(8000f, 4096, 44100))
        val boosted = readShorts(p.getOutput())
        assertTrue(rms(boosted) > 0.3f)
    }

    // --- ReverbAudioProcessor ---

    @Test
    fun reverb_zeroWet_isPassthrough() {
        val p = ReverbAudioProcessor()
        p.wetMix = 0f
        p.configure(stereoPcm16)
        p.queueInput(pcm16(1000, -1000))
        assertArrayEquals(shortArrayOf(1000, -1000), readShorts(p.getOutput()))
    }

    @Test
    fun reverb_wet_changesOutputAndKeepsLength() {
        val p = ReverbAudioProcessor()
        p.wetMix = 0.6f
        p.roomSize = 0.7f
        p.configure(stereoPcm16)
        val src = ShortArray(2048) { (sin(2.0 * Math.PI * 440 / 44100 * it) * 12000).toInt().toShort() }
        val stereo = ShortArray(src.size * 2) { src[it / 2] }
        p.queueInput(pcm16(*stereo))
        val out = readShorts(p.getOutput())
        assertEquals(stereo.size, out.size)
        var different = 0
        for (i in out.indices) if (abs(out[i] - stereo[i]) > 40) different++
        assertTrue(different > 0)
    }

    // --- EnhanceAudioProcessor: overshoot must be smoothed, not hard-clipped ---

    @Test
    fun enhance_overshootIsHandedToLimiterNotFlatTopped() {
        // A boosting enhancer (simulating adaptive/neural gain) pushes peaks
        // past 1.0. The old per-sample clamp flattened those samples at +-1.0
        // (harsh "pecah"); the final limiter must instead scale the whole
        // frame down smoothly and keep the waveform intact.
        val boost = EnhanceAudioProcessor().apply {
            enabled = true
            enhancer = object : AiEnhancer {
                override val isAiModelLoaded = false
                override val displayName = "test-boost"
                override fun enhance(samples: FloatArray): FloatArray {
                    for (i in samples.indices) samples[i] *= 2f
                    return samples
                }
            }
        }
        val limiter = LimiterAudioProcessor()
        limiter.enabled = true
        val pipeline = DspFramePipeline(listOf(boost, limiter))
        pipeline.configure(stereoFloat)

        val n = 2048
        val sine = FloatArray(n * 2) { i ->
            (0.6f * sin(2.0 * PI * 440.0 * (i / 2) / 44100.0)).toFloat()
        }
        val out = readFloats(pipeline.process(floats(*sine), C.ENCODING_PCM_FLOAT)) +
            readFloats(pipeline.endOfStream())
        assertTrue("chunked enhancer emits audio", out.isNotEmpty())
        val pk = out.maxOf { abs(it) }
        assertTrue(
            "limiter holds overshoot near threshold (peak=$pk)",
            pk <= LimiterAudioProcessor.DEFAULT_THRESHOLD + 0.01f
        )
        // No flat top: near the ceiling the waveform must still have distinct
        // values, i.e. it was scaled down, not truncated.
        val nearPeak = out.filter { abs(it) > pk * 0.99f }
        assertTrue(
            "soft limiting keeps distinct samples near peak (${nearPeak.size} samples, bits=${nearPeak.map { it.toBits() }.toSet().size})",
            nearPeak.map { it.toBits() }.toSet().size > 2
        )
    }

    // --- EqualizerAudioProcessor ---

    @Test
    fun equalizer_flat_isExactPassthrough() {
        val p = EqualizerAudioProcessor()
        p.bandGainsDb = FloatArray(EqualizerAudioProcessor.BAND_COUNT)
        p.configure(monoPcm16)
        val input = pcm16(*ShortArray(64) { (sin(it * 0.1) * 10000).toInt().toShort() })
        val expected = readShorts(ByteBuffer.wrap(input.array()).order(ByteOrder.nativeOrder()))
        p.queueInput(input)
        assertArrayEquals(expected, readShorts(p.getOutput()))
    }

    @Test
    fun equalizer_1kHzBoost_raisesThatBand() {
        val p = EqualizerAudioProcessor()
        // Boost the 1 kHz band; a 1 kHz sine must get louder.
        val gains = FloatArray(EqualizerAudioProcessor.BAND_COUNT)
        gains[5] = 12f
        p.bandGainsDb = gains
        p.configure(monoPcm16)
        p.queueInput(sineBuffer(1000f, 4096, 44100))
        val out = readShorts(p.getOutput())
        val flat = readShorts(ByteBuffer.wrap(
            pcm16(*ShortArray(4096) { (sin(2.0 * Math.PI * 1000 / 44100 * it) * 12000).toInt().toShort() }).array()
        ).order(ByteOrder.nativeOrder()))
        assertTrue("boosted rms ${rms(out)} vs flat ${rms(flat)}", rms(out) > rms(flat) * 1.5f)
    }

    @Test
    fun liveEqToneAndReverbChangesRampBackToExactPassthrough() {
        AudioBypassBridge.masterEffectsEnabled = true
        AudioBypassBridge.abBypass = false
        val monoFloat = AudioProcessor.AudioFormat(44100, 1, C.ENCODING_PCM_FLOAT)
        val signal = FloatArray(441) { i ->
            (0.10 * sin(2.0 * PI * 220.0 * i / 44100.0)).toFloat()
        }

        val tone = ToneAudioProcessor().apply {
            bassDb = 6f
            configure(monoFloat)
            queueInput(floats(*signal))
            getOutput()
            bassDb = 0f
        }
        repeat(2) {
            tone.queueInput(floats(*signal))
            tone.getOutput()
        }
        tone.queueInput(floats(*signal))
        assertArrayEquals(signal, readFloats(tone.getOutput()), 0f)
        tone.reset()

        val gains = FloatArray(EqualizerAudioProcessor.BAND_COUNT).apply { this[5] = 10f }
        val equalizer = EqualizerAudioProcessor().apply {
            bandGainsDb = gains
            configure(monoFloat)
            queueInput(floats(*signal))
            getOutput()
            bandGainsDb = FloatArray(EqualizerAudioProcessor.BAND_COUNT)
        }
        repeat(2) {
            equalizer.queueInput(floats(*signal))
            equalizer.getOutput()
        }
        equalizer.queueInput(floats(*signal))
        assertArrayEquals(signal, readFloats(equalizer.getOutput()), 0f)
        equalizer.reset()

        val reverb = ReverbAudioProcessor().apply {
            wetMix = 0.6f
            configure(monoFloat)
            queueInput(floats(*signal))
            getOutput()
            wetMix = 0f
        }
        repeat(2) {
            reverb.queueInput(floats(*signal))
            reverb.getOutput()
        }
        reverb.queueInput(floats(*signal))
        assertArrayEquals(signal, readFloats(reverb.getOutput()), 0f)
        reverb.reset()
    }

    // --- PCM16 encode ---

    @Test
    fun pcm16_encode_withinTolerance() {
        val p = GainAudioProcessor()
        p.gainDb = 0.1f // tiny non-identity gain forces the float -> 16-bit path
        p.configure(stereoPcm16)
        p.queueInput(pcm16(8000, -8000, 16000, -16000))
        val out = readShorts(p.getOutput())
        assertEquals(4, out.size)
        // Gain of +0.1 dB ~ +1.16%; plain rounding stays within a couple of LSB.
        assertTrue(abs(out[0] - 8093) <= 2)
        assertTrue(abs(out[1] + 8093) <= 2)
        assertTrue(abs(out[2] - 16186) <= 2)
        assertTrue(abs(out[3] + 16186) <= 2)
    }

    @Test
    fun pcm16_encode_staysClean() {
        // The 16-bit encode path (plain rounding) must track the ideal gain
        // within a couple of LSB and never blow up into noise.
        val n = 16384
        val input = ShortArray(n) { (sin(2.0 * PI * 440.0 / 44100.0 * it) * 12000).toInt().toShort() }
        val p = GainAudioProcessor().apply { gainDb = 0.5f }
        p.configure(monoPcm16)
        p.queueInput(pcm16(*input))
        val out = readShorts(p.getOutput())
        assertEquals(n, out.size)
        val gain = 10f.pow(0.5f / 20f)
        var maxErr = 0
        for (k in out.indices) {
            val ideal = (input[k] * gain).toInt().coerceIn(-32768, 32767)
            maxErr = max(maxErr, abs(out[k] - ideal))
        }
        assertTrue("encode must not blow up the signal (maxErr=$maxErr LSB)", maxErr <= 2)
    }

    @Test
    fun pcm16_passthrough_staysBitExact() {
        val p = GainAudioProcessor()
        p.gainDb = 0f
        p.configure(stereoPcm16)
        val input = pcm16(12345, -23456, 1000, -1000)
        p.queueInput(input)
        assertArrayEquals(shortArrayOf(12345, -23456, 1000, -1000), readShorts(p.getOutput()))
    }

    // --- EnhanceAudioProcessor ---

    @Test
    fun enhance_disabled_passesThrough() {
        val p = EnhanceAudioProcessor()
        p.enabled = false
        p.configure(stereoPcm16)
        p.queueInput(pcm16(5000, -5000))
        assertArrayEquals(shortArrayOf(5000, -5000), readShorts(p.getOutput()))
    }

    @Test
    fun enhance_enabled_identityEnhancerMatchesInput() {
        val p = EnhanceAudioProcessor()
        p.enabled = true
        p.enhancer = IdentityEnhancer
        p.configure(monoPcm16)
        // 1323 frames = 3 chunks of 441 (~10ms @ 44.1 kHz).
        p.queueInput(sineBuffer(440f, 1323, 44100))
        val out = readShorts(p.getOutput())
        assertEquals(1323, out.size)
        p.queueEndOfStream()
        assertEquals(0, p.getOutput().remaining())
        assertTrue(p.isEnded)
    }

    private fun sineBuffer(freq: Float, frames: Int, sampleRate: Int): ByteBuffer {
        val values = ShortArray(frames) {
            (sin(2.0 * Math.PI * freq / sampleRate * it) * 12000).toInt().toShort()
        }
        return pcm16(*values)
    }

    private fun rms(values: ShortArray): Float {
        if (values.isEmpty()) return 0f
        var sum = 0.0
        for (v in values) sum += (v.toDouble() / 32768.0) * (v.toDouble() / 32768.0)
        return kotlin.math.sqrt((sum / values.size).toFloat())
    }

    private object IdentityEnhancer : AiEnhancer {
        override val isAiModelLoaded: Boolean get() = true
        override val displayName: String get() = "Identity (test)"
        override fun enhance(samples: FloatArray): FloatArray = samples
    }

    @Test
    fun hrtfAdvancedControlsReachTheRendererAndHeadYawCompensatesAzimuth() {
        lateinit var renderer: FakeHrtfRenderer
        val p = SpatialAudioProcessor { _, _ ->
            FakeHrtfRenderer().also { renderer = it }
        }
        p.setSofaData(byteArrayOf(1))
        p.mode = SpatialAudioProcessor.MODE_HRTF
        p.hrtfAzimuth = 30f
        p.headYawDegrees = 10f
        p.hrtfElevation = 12f
        p.hrtfDistanceMeters = 2f
        p.hrtfItdScale = 1.1f
        p.hrtfRoomWet = 0.2f
        p.hrtfRoomSize = 0.8f
        p.configure(monoFloat)
        p.queueInput(floats(*FloatArray(512) { 0.15f }))
        val output = readFloats(p.getOutput())
        assertEquals(512 * 2, output.size)
        assertEquals(20f, renderer.angles.last(), 0.001f)
        assertEquals(12f, renderer.lastElevation, 0.001f)
        assertEquals(2f, renderer.lastDistance, 0.001f)
        assertEquals(1.1f, renderer.lastItdScale, 0.001f)
        assertEquals(0.2f, renderer.lastWet, 0.001f)
        assertEquals(0.8f, renderer.lastRoomSize, 0.001f)
        p.reset()
    }

    @Test
    fun crossfeedIntroducesOnlyAQuietDelayedOppositeChannelSignal() {
        val dry = SpatialAudioProcessor()
        dry.configure(stereoFloat)
        val input = FloatArray(480 * 2) { index -> if (index % 2 == 0) 0.4f else 0f }
        dry.queueInput(floats(*input))
        val dryOut = readFloats(dry.getOutput())
        assertTrue(dryOut.filterIndexed { index, _ -> index % 2 == 1 }.all { it == 0f })
        dry.reset()

        val wet = SpatialAudioProcessor()
        wet.crossfeedAmount = 1f
        wet.configure(stereoFloat)
        wet.queueInput(floats(*input))
        val wetOut = readFloats(wet.getOutput())
        val right = wetOut.filterIndexed { index, _ -> index % 2 == 1 }
        assertTrue(right.any { it > 0.001f })
        assertTrue(wetOut.all { it.isFinite() })

        wet.crossfeedAmount = 0f
        wet.queueInput(floats(*FloatArray(240 * 2)))
        assertArrayEquals(FloatArray(240 * 2), readFloats(wet.getOutput()), 1e-7f)
        wet.crossfeedAmount = 1f
        wet.queueInput(floats(*FloatArray(240 * 2)))
        assertArrayEquals(
            FloatArray(240 * 2),
            readFloats(wet.getOutput()),
            1e-7f
        )
        wet.reset()
    }

}
