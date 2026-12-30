/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.ai

/**
 * One-tap audio enhancement pipeline. Consumes PCM and returns enhanced PCM.
 * Implementations are strictly on-device.
 */
interface AiEnhancer {
    val isAiModelLoaded: Boolean
    val displayName: String

    /** Processes one mono buffer of float PCM (-1..1). Must not block the UI thread. */
    fun enhance(samples: FloatArray): FloatArray

    /**
     * Processes interleaved PCM. Implementations should use linked channel gain
     * control so stereo balance and image do not drift as L/R content changes.
     * The default keeps compatibility with mono-only models by processing
     * channels independently; production stereo enhancers should override it.
     */
    fun enhanceInterleaved(samples: FloatArray, channelCount: Int): FloatArray {
        if (channelCount <= 1) return enhance(samples)
        val channels = channelCount.coerceAtMost(8)
        val frames = samples.size / channels
        if (frames == 0) return samples
        val planar = Array(channels) { FloatArray(frames) }
        for (frame in 0 until frames) {
            for (channel in 0 until channels) {
                planar[channel][frame] = samples[frame * channels + channel]
            }
        }
        val processed = Array(channels) { channel -> enhance(planar[channel]) }
        for (frame in 0 until frames) {
            for (channel in 0 until channels) {
                samples[frame * channels + channel] = processed[channel].getOrElse(frame) {
                    planar[channel][frame]
                }
            }
        }
        return samples
    }
    /**
     * Sample-rate-aware interleaved processing. Implementations that do not
     * need the rate retain the original contract through this default method.
     */
    fun enhanceInterleaved(
        samples: FloatArray,
        channelCount: Int,
        sampleRateHz: Int
    ): FloatArray = enhanceInterleaved(samples, channelCount)
}
