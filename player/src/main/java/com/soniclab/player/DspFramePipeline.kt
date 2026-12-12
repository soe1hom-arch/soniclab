/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decoder → float → DSP chain → float, extracted from [DspAudioSink] so the
 * core can be unit-tested on the JVM.
 *
 * - Accepts 16/24/32-bit and float PCM from the renderer,
 * - normalizes everything to 32-bit float before the chain,
 * - runs the chain processors (all configured in the float domain),
 * - returns float PCM bytes for the output sink (may be empty while a
 *   chunk-based processor such as the enhancer accumulates frames).
 */
class DspFramePipeline(private val processors: List<AudioProcessor>) {

    var sampleRateHz: Int = 0
        private set

    var inputChannels: Int = 0
        private set

    var outputChannels: Int = 0
        private set

    private var configured = false

    /** Configures every processor for float-domain processing. */
    fun configure(input: AudioProcessor.AudioFormat) {
        sampleRateHz = input.sampleRate
        inputChannels = input.channelCount
        var af = AudioProcessor.AudioFormat(input.sampleRate, input.channelCount, C.ENCODING_PCM_FLOAT)
        for (p in processors) af = p.configure(af)
        outputChannels = af.channelCount
        configured = true
    }

    fun isConfigured(): Boolean = configured

    /**
     * Consumes [input] fully and returns the chain output as little-endian
     * float PCM bytes. Empty when nothing could be emitted yet (the enhancer
     * buffers 512-frame chunks).
     */
    fun process(input: ByteBuffer, encoding: Int): ByteBuffer {
        check(configured) { "DspFramePipeline is not configured" }
        val floatInput = decodeToFloat(input, encoding)
        return runChain(floatInput)
    }

    /**
     * Ends the stream: queues end-of-stream on every processor and pumps any
     * remaining tail (e.g. the enhancer's final partial chunk, the limiter's
     * lookahead) through the rest of the chain. Returns float PCM bytes.
     *
     * Processor output buffers are reused by the processors, so every tail
     * piece is copied before the next processor runs.
     */
    fun endOfStream(): ByteBuffer {
        var tail = EMPTY
        for (i in processors.indices) {
            processors[i].queueEndOfStream()
            var buf = processors[i].getOutput()
            if (!buf.hasRemaining()) continue
            for (j in i + 1 until processors.size) {
                processors[j].queueInput(buf)
                buf = processors[j].getOutput()
            }
            if (!buf.hasRemaining()) continue
            val piece = copyOf(buf)
            tail = if (tail.hasRemaining()) concat(tail, piece) else piece
        }
        return tail
    }

    fun flush() {
        for (p in processors) p.flush()
    }

    fun reset() {
        for (p in processors) p.reset()
        configured = false
    }

    private fun runChain(input: ByteBuffer): ByteBuffer {
        var buf = input
        for (p in processors) {
            p.queueInput(buf)
            buf = p.getOutput()
        }
        return buf
    }

    private fun copyOf(src: ByteBuffer): ByteBuffer {
        val out = ByteBuffer.allocate(src.remaining()).order(ByteOrder.LITTLE_ENDIAN)
        out.put(src)
        out.flip()
        return out
    }

    private fun concat(a: ByteBuffer, b: ByteBuffer): ByteBuffer {
        val out = ByteBuffer.allocate(a.remaining() + b.remaining()).order(ByteOrder.LITTLE_ENDIAN)
        out.put(a)
        out.put(b)
        out.flip()
        return out
    }

    private fun decodeToFloat(input: ByteBuffer, encoding: Int): ByteBuffer {
        input.order(ByteOrder.LITTLE_ENDIAN)
        if (encoding == C.ENCODING_PCM_FLOAT) {
            return copyOf(input)
        }
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT -> 4
            else -> throw IllegalStateException("Unsupported PCM encoding $encoding")
        }
        val samples = input.remaining() / bytesPerSample
        val out = ByteBuffer.allocate(samples * 4).order(ByteOrder.LITTLE_ENDIAN)
        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                repeat(samples) { out.putFloat(input.short.toFloat() / 32768f) }
            }
            C.ENCODING_PCM_24BIT -> {
                repeat(samples) {
                    val b0 = input.get().toInt() and 0xFF
                    val b1 = input.get().toInt() and 0xFF
                    val b2 = input.get().toInt() and 0xFF
                    var s = (b2 shl 16) or (b1 shl 8) or b0
                    if (s and 0x800000 != 0) s = s or -0x1000000
                    out.putFloat(s / 8388608f)
                }
            }
            C.ENCODING_PCM_32BIT -> {
                repeat(samples) { out.putFloat(input.int / 2147483648f) }
            }
        }
        out.flip()
        return out
    }

    private companion object {
        val EMPTY: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    }
}