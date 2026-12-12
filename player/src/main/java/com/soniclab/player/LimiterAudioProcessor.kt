/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max

/**
 * Final safety stage of the playback chain: a look-ahead peak limiter that
 * works per frame. The audio is delayed by [LOOKAHEAD_MS] while a smoothed
 * gain envelope pulls the level down before the peak arrives, so there is no
 * hard clipping and no block-wise gain steps.
 *
 * Earlier chain stages no longer clip at 0 dBFS, so this limiter receives the
 * real overs (up to about +24 dB) and is the only stage that reduces them.
 *
 * Attack is fast but smoothed (no clicks); release is slow to avoid pumping.
 */
class LimiterAudioProcessor : PcmAudioProcessor() {

    @Volatile
    @Deprecated("The final safety limiter is always active")
    var enabled: Boolean = true

    /** Most recent output peak in dBFS, exposed for the UI meter. */
    @Volatile
    var outputPeakDb: Float = -60f
        private set

    /** Most recent gain reduction in dB, where 0 means no reduction. */
    @Volatile
    var gainReductionDb: Float = 0f
        private set

    /** Peak level above which gain reduction kicks in (0..1). */
    @Volatile
    var threshold: Float = DEFAULT_THRESHOLD

    private var envGain = 1f
    private var holdGain = 1f
    private var holdCount = 0

    private var delayBuf = FloatArray(0)
    private var delayFrames = 0
    private var delayChannels = 0
    private var delayPos = 0

    override fun isEffectActive(): Boolean = true

    private fun ensureDelay(channels: Int, sampleRate: Float) {
        val frames = (sampleRate * LOOKAHEAD_MS / 1000f).toInt().coerceAtLeast(1)
        if (channels != delayChannels || frames != delayFrames) {
            delayChannels = channels
            delayFrames = frames
            delayBuf = FloatArray(frames * channels)
            delayPos = 0
            resetEnvelope()
        }
    }

    private fun resetEnvelope() {
        envGain = 1f
        holdGain = 1f
        holdCount = 0
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        if (frames <= 0 || input.isEmpty()) return input

        val channels = (input.size / frames).coerceAtLeast(1)
        val sampleRate = sampleRateHz.toFloat()
        ensureDelay(channels, sampleRate)

        val thr = threshold.coerceIn(0.1f, 1f)
        val attackCoef = exp(-1f / (ATTACK_MS / 1000f * sampleRate))
        val releaseCoef = exp(-1f / (RELEASE_MS / 1000f * sampleRate))

        val totalFrames = input.size / channels
        var minGain = 1f
        var outPeak = 0f

        for (f in 0 until totalFrames) {
            val base = f * channels

            var p = 0f
            for (c in 0 until channels) p = max(p, abs(input[base + c]))
            val required = if (p > thr) thr / p else 1f

            // Hold the lowest required gain for the lookahead window.
            if (required < holdGain) {
                holdGain = required
                holdCount = delayFrames
            } else if (holdCount > 0) {
                holdCount--
            } else {
                holdGain = required
            }

            envGain = if (holdGain < envGain) {
                holdGain + (envGain - holdGain) * attackCoef
            } else {
                holdGain + (envGain - holdGain) * releaseCoef
            }
            if (envGain < minGain) minGain = envGain

            val dBase = delayPos * channels
            for (c in 0 until channels) {
                val delayed = delayBuf[dBase + c]
                delayBuf[dBase + c] = input[base + c]
                val out = (delayed * envGain).coerceIn(-1f, 1f)
                input[base + c] = out
                outPeak = max(outPeak, abs(out))
            }
            delayPos = (delayPos + 1) % delayFrames
        }

        outputPeakDb = if (outPeak > 0f) (20f * log10(outPeak)).coerceAtLeast(-60f) else -60f
        gainReductionDb = if (minGain in 0.0001f..1f) {
            (20f * log10(minGain)).coerceAtMost(0f)
        } else 0f
        return input
    }

    private fun resetState() {
        resetEnvelope()
        delayBuf.fill(0f)
        delayPos = 0
        outputPeakDb = -60f
        gainReductionDb = 0f
    }

    override fun onFormatChanged() {
        delayChannels = 0
        delayFrames = 0
        delayBuf = FloatArray(0)
        delayPos = 0
        resetEnvelope()
        outputPeakDb = -60f
        gainReductionDb = 0f
    }

    override fun onFlush() {
        resetState()
    }

    /** Pushes silence through so the audio still held in the delay line is emitted. */
    override fun onEndOfStream() {
        if (delayFrames <= 0 || delayChannels <= 0) return
        val tail = FloatArray(delayFrames * delayChannels)
        appendOutput(processSamples(tail, delayFrames))
    }

    companion object {
        // -0.18 dB ceiling protects against overs.
        const val DEFAULT_THRESHOLD = 0.98f
        private const val ATTACK_MS = 1.0f
        private const val RELEASE_MS = 150f
        private const val LOOKAHEAD_MS = 5f
    }
}