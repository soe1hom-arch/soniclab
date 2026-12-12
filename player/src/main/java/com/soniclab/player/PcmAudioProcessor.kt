/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Shared base for the real-time playback chain processors.
 *
 * - Accepts PCM16 and PCM float, so every effect keeps working on hi-res /
 *   FLAC tracks (decoders emit float when float output is enabled).
 * - Always reports [isActive] true: Media3 only re-evaluates that flag on a
 *   flush (seek / track change / stop), which is why effect toggles used to
 *   "sometimes not work" mid-track. With an always-active processor the
 *   subclass just passes audio through while its effect is off, and toggling
 *   takes effect on the very next buffer.
 * - In the float domain intermediate stages do NOT clip at 0 dBFS: overs are
 *   passed on so the final limiter can handle them smoothly. Only the final
 *   [LimiterAudioProcessor] stage hard-limits the float output to +/-1.
 *
 * Subclasses process interleaved float frames and return an array of
 * `frames * outputChannels` values (upmixing is supported by overriding
 * [outputFormat]). Runs on the audio thread; all state lives here and only
 * UI-facing settings are @Volatile fields.
 */
abstract class PcmAudioProcessor : AudioProcessor {

    protected var sampleRateHz = 44100
    protected var inputChannels = 0
    protected var outputChannels = 0
    protected var encoding = C.ENCODING_PCM_16BIT

    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var ended = false
    private var bypassState = false

    /** Format this processor emits for [input]; override to change channels. */
    protected open fun outputFormat(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat = input

    /** True when this buffer actually needs processing; false = exact passthrough. */
    protected abstract fun isEffectActive(): Boolean

    /** Process interleaved float samples; must return `frames * outputChannels` values. */
    protected abstract fun processSamples(input: FloatArray, frames: Int): FloatArray

    protected open fun onFormatChanged() {}
    protected open fun onFlush() {}
    protected open fun onEndOfStream() {}
    protected open fun onReset() {}

    override fun configure(inputFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputFormat)
        }
        encoding = inputFormat.encoding
        inputChannels = inputFormat.channelCount
        sampleRateHz = inputFormat.sampleRate
        val output = outputFormat(inputFormat)
        outputChannels = output.channelCount
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        ended = false
        onFormatChanged()
        return output
    }

    override fun isActive(): Boolean = true

    override fun queueInput(inputBuffer: ByteBuffer) {
        // A/B comparison bypasses creative effects while preserving the final
        // limiter. Keep channel conversion intact for mono spatial output.
        val bypass = AudioBypassBridge.enabled && this !is LimiterAudioProcessor
        if (bypass != bypassState) {
            // Drop any buffered enhancer/reverb tail when switching A/B so
            // stale processed audio cannot leak into the comparison.
            onFlush()
            bypassState = bypass
        }
        if (bypass) {
            val frames = inputBuffer.remaining() / bytesPerSample / inputChannels
            val input = decode(inputBuffer, frames * inputChannels)
            val output = if (inputChannels == outputChannels) {
                input
            } else {
                FloatArray(frames * outputChannels).also { out ->
                    for (frame in 0 until frames) {
                        for (channel in 0 until outputChannels) {
                            out[frame * outputChannels + channel] = input[frame * inputChannels]
                        }
                    }
                }
            }
            outputBuffer = encode(output)
            return
        }
        if (!isEffectActive()) {
            outputBuffer = inputBuffer
            return
        }
        val frames = inputBuffer.remaining() / bytesPerSample / inputChannels
        val input = decode(inputBuffer, frames * inputChannels)
        outputBuffer = encode(processSamples(input, frames))
    }

    override fun queueEndOfStream() {
        onEndOfStream()
        ended = true
    }

    override fun getOutput(): ByteBuffer {
        val out = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return out
    }

    override fun isEnded(): Boolean = ended

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        ended = false
        onFlush()
    }

    override fun reset() {
        flush()
        onReset()
        inputChannels = 0
        outputChannels = 0
        encoding = C.ENCODING_PCM_16BIT
    }

    override fun getDurationAfterProcessorApplied(durationUs: Long): Long = durationUs

    private val bytesPerSample: Int
        get() = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2

    private fun decode(buffer: ByteBuffer, count: Int): FloatArray {
        val out = FloatArray(count)
        if (encoding == C.ENCODING_PCM_FLOAT) {
            for (i in 0 until count) out[i] = buffer.float
        } else {
            for (i in 0 until count) out[i] = buffer.short.toFloat() / 32768f
        }
        return out
    }

    /** Enqueues processor output (e.g. leftover frames drained at EOS). */
    protected fun appendOutput(values: FloatArray) {
        val newData = encode(values)
        val existing = if (outputBuffer === AudioProcessor.EMPTY_BUFFER) 0 else outputBuffer.remaining()
        if (existing == 0) {
            outputBuffer = newData
            return
        }
        val merged = ByteBuffer.allocate(existing + newData.remaining())
            .order(ByteOrder.nativeOrder())
        merged.put(outputBuffer)
        merged.put(newData)
        merged.flip()
        outputBuffer = merged
    }

    private fun encode(values: FloatArray): ByteBuffer {
        val bytes = ByteBuffer.allocate(values.size * bytesPerSample)
            .order(ByteOrder.nativeOrder())
        if (encoding == C.ENCODING_PCM_FLOAT) {
            // Only the final limiter hard-limits at 0 dBFS. Intermediate stages
            // keep overs so the limiter can reduce them smoothly instead of
            // receiving already-clipped audio.
            val limit = if (this is LimiterAudioProcessor) 1f else STAGE_FLOAT_LIMIT
            for (v in values) {
                val s = if (v.isNaN()) 0f else v.coerceIn(-limit, limit)
                bytes.putFloat(s)
            }
        } else {
            encode16(values, bytes)
        }
        bytes.flip()
        return bytes
    }

    /**
     * PCM16 conversion with plain rounding (the DSP chain runs in 32-bit float
     * end-to-end, so this path is only a format-conversion fallback; it never
     * runs during normal playback).
     */
    private fun encode16(values: FloatArray, bytes: ByteBuffer) {
        if (values.isEmpty()) return
        for (v in values) {
            val s = if (v.isNaN()) 0f else v
            bytes.putShort((s.coerceIn(-1f, 1f) * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
        }
    }

    private companion object {
        /** About +24 dB: only a guard against Inf/runaway values, not a musical clip. */
        const val STAGE_FLOAT_LIMIT = 16f
    }
}