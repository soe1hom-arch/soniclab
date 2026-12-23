/*
 * Copyright 2026 soe1hom-arch
 * SPDX-License-Identifier: Apache-2.0
 */

package com.soniclab.player

import android.util.Log
import androidx.media3.common.audio.AudioProcessor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

class SpatialAudioProcessor internal constructor(
    private val hrtfFactory: (Int, ByteArray) -> HrtfRenderer?
) : PcmAudioProcessor() {

    constructor() : this(HrtfSpatialEngine::create)

    var mode: Int = MODE_OFF
        set(value) {
            field = value
            if (value != MODE_CUSTOM) {
                spatial3d = value == MODE_3D ||
                    value == MODE_3D_8D ||
                    value == MODE_SURROUND
                spatial8d = value == MODE_8D ||
                    value == MODE_3D_8D ||
                    value == MODE_HRTF_8D
                surround = value == MODE_SURROUND
                hrtf = value == MODE_HRTF ||
                    value == MODE_HRTF_8D
            }
        }

    @Volatile
    var spatial3d: Boolean = false

    // Rotasi 8D (dengan atau tanpa HRTF).
    @Volatile
    var spatial8d: Boolean = false

    @Volatile
    var surround: Boolean = false

    // Render binaural HRTF (statis di hrtfAzimuth, atau berputar jika spatial8d aktif).
    @Volatile
    var hrtf: Boolean = false

    // 0 = tepat di depan (+ = kiri, - = kanan sesuai konvensi SOFA).
    @Volatile
    var hrtfAzimuth: Float = 0f

    @Volatile
    var widthStrength: Float = DEFAULT_WIDTH_STRENGTH

    @Volatile
    var rotationSeconds: Float = DEFAULT_ROTATION_SECONDS

    @Volatile
    var panDepth: Float = DEFAULT_PAN_DEPTH

    private var phase = 0.0
    private var delayBufferL = FloatArray(0)
    private var delayBufferR = FloatArray(0)
    private var delayWritePos = 0
    private var delayReadOffset = 0

    private var reverb: RoomReverb? = null
    private var bassState = 0f
    private var lpL = 0f
    private var lpR = 0f

    private val hrtfLock = Any()

    private data class HrtfEngines(val left: HrtfRenderer, val right: HrtfRenderer?)

    private var hrtfEngines: HrtfEngines? = null

    @Volatile
    private var hrtfInitAttempted = false

    @Volatile
    private var sofaData: ByteArray? = null

    private val leftChunk = FloatArray(CHUNK_FRAMES)
    private val rightChunk = FloatArray(CHUNK_FRAMES)
    private val leftStereoChunk = FloatArray(CHUNK_FRAMES * 2)
    private val rightStereoChunk = FloatArray(CHUNK_FRAMES * 2)

    /** Supplies the packaged SOFA asset from the application AssetManager. */
    fun setSofaData(data: ByteArray?) {
        synchronized(hrtfLock) {
            sofaData = data
            releaseHrtfLocked()
            hrtfInitAttempted = false
        }
        Log.i(
            "SonicLabHRTF",
            "SOFA asset ${if (data == null || data.isEmpty()) "unavailable" else "provided (${data.size} bytes)"}"
        )
    }

    override fun outputFormat(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return if (input.channelCount == 1) {
            AudioProcessor.AudioFormat(
                input.sampleRate,
                2,
                input.encoding
            )
        } else {
            input
        }
    }

    override fun isEffectActive(): Boolean {
        return hrtf ||
            spatial3d ||
            spatial8d ||
            surround ||
            inputChannels == 1
    }

    override fun processSamples(input: FloatArray, frames: Int): FloatArray {
        val out = if (inputChannels == 1 && outputChannels == 2) {
            FloatArray(frames * 2)
        } else {
            input
        }

        when {
            hrtf -> processHrtf(input, out, frames)
            spatial3d && spatial8d -> process3D8D(input, out, frames)
            spatial8d -> processPan8D(input, out, frames)
            spatial3d && surround -> processSurround(input, out, frames, widen = true)
            surround -> processSurround(input, out, frames, widen = false)
            spatial3d -> process3D(input, out, frames)
            else -> {
                if (out !== input) {
                    duplicateMono(input, out, frames)
                }
            }
        }

        val plain3d = spatial3d && !spatial8d && !surround && !hrtf
        if (!plain3d && (hrtf || spatial3d || spatial8d || surround)) {
            val count = minOf(out.size, frames * outputChannels)
            for (i in 0 until count) {
                out[i] = softClip(out[i] * SPATIAL_OUTPUT_GAIN)
            }
        }

        return out
    }

    private fun softClip(value: Float): Float {
        val absolute = abs(value)

        if (absolute <= SOFT_CLIP_THRESHOLD) {
            return value
        }

        val overflow =
            (absolute - SOFT_CLIP_THRESHOLD) / (1f - SOFT_CLIP_THRESHOLD)

        val shaped = SOFT_CLIP_THRESHOLD +
                (1f - SOFT_CLIP_THRESHOLD) * (overflow / (1f + overflow))

        return if (value >= 0f) shaped else -shaped
    }

    override fun onFormatChanged() {
        resetDsp()
        synchronized(hrtfLock) {
            releaseHrtfLocked()
            hrtfInitAttempted = false
            if (hrtf) initHrtfLocked()
        }
    }

    override fun onFlush() {
        resetDsp()
    }

    override fun onReset() {
        synchronized(hrtfLock) {
            releaseHrtfLocked()
            hrtfInitAttempted = false
        }
    }

    private fun releaseHrtfLocked() {
        hrtfEngines?.let {
            it.left.release()
            it.right?.release()
        }
        hrtfEngines = null
    }

    private fun initHrtfLocked() {
        if (hrtfEngines != null || hrtfInitAttempted) return
        hrtfInitAttempted = true
        if (inputChannels !in 1..2) {
            Log.e("SonicLabHRTF", "HRTF_UNSUPPORTED_CHANNELS: $inputChannels")
            return
        }
        val data = sofaData
        if (data == null || data.isEmpty()) {
            Log.e("SonicLabHRTF", "SOFA_NOT_AVAILABLE: packaged asset bytes were not supplied")
            return
        }

        var left: HrtfRenderer? = null
        var right: HrtfRenderer? = null
        try {
            left = hrtfFactory(sampleRateHz, data)
            if (left != null && inputChannels == 2) {
                right = hrtfFactory(sampleRateHz, data)
            }
        } catch (error: Exception) {
            Log.e("SonicLabHRTF", "HRTF initialization failed", error)
        }

        if (left == null || (inputChannels == 2 && right == null)) {
            left?.release()
            right?.release()
            Log.e("SonicLabHRTF", "HRTF initialization incomplete")
            return
        }
        hrtfEngines = HrtfEngines(left, right)
        Log.i("SonicLabHRTF", "HRTF_READY=true sampleRate=$sampleRateHz sofaBytes=${data.size}")
    }

    private fun process3D(
        input: FloatArray,
        out: FloatArray,
        frames: Int
    ) {
        val width = 1f + widthStrength.coerceIn(0f, 1f) * SIMPLE_3D_WIDTH_MAX

        if (inputChannels == 1) {
            duplicateMono(input, out, frames)
            return
        }

        var inputIndex = 0
        var outputIndex = 0

        repeat(frames) {
            val left = input[inputIndex++]
            val right = input[inputIndex++]

            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f
            out[outputIndex++] = mid + side * width
            out[outputIndex++] = mid - side * width
        }
    }

    // ---- Mode HRTF (binaural), statis atau berputar ----

    private fun processHrtf(
        input: FloatArray,
        out: FloatArray,
        frames: Int
    ) {
        val engines = synchronized(hrtfLock) {
            if (hrtfEngines == null && !hrtfInitAttempted) initHrtfLocked()
            hrtfEngines
        }

        if (engines == null) {
            passThrough(input, out, 0, frames)
            return
        }

        val step = phaseStep()
        var start = 0

        while (start < frames) {
            val n = minOf(CHUNK_FRAMES, frames - start)

            for (i in 0 until n) {
                val f = start + i
                leftChunk[i] = if (inputChannels == 1) input[f] else input[f * 2]
                if (engines.right != null) rightChunk[i] = input[f * 2 + 1]
            }

            // Negasikan agar arah putaran searah jarum jam (Depan -> Kanan -> Belakang -> Kiri),
            // sesuai konvensi libmysofa (+ = kiri, - = kanan).
            val azimuth = if (spatial8d) {
                -((phase / (2.0 * PI)) * 360.0).toFloat()
            } else {
                hrtfAzimuth
            }

            val okLeft = engines.left.process(
                input = leftChunk,
                output = leftStereoChunk,
                frames = n,
                azimuthDegrees = azimuth + if (engines.right != null) STEREO_SOURCE_ANGLE else 0f,
                elevationDegrees = 0f,
                reverbWet = 0.15f
            )
            val okRight = okLeft && (engines.right?.process(
                input = rightChunk,
                output = rightStereoChunk,
                frames = n,
                azimuthDegrees = azimuth - STEREO_SOURCE_ANGLE,
                elevationDegrees = 0f,
                reverbWet = 0.15f
            ) ?: true)

            if (!okLeft || !okRight) {
                synchronized(hrtfLock) {
                    if (hrtfEngines === engines) {
                        Log.e("SonicLabHRTF", "HRTF_PROCESSING_FAILED; falling back")
                        releaseHrtfLocked()
                        hrtfInitAttempted = true
                    }
                }
                passThrough(input, out, start, frames)
                return
            }

            if (engines.right == null) {
                System.arraycopy(leftStereoChunk, 0, out, start * 2, n * 2)
            } else {
                for (i in 0 until n * 2) {
                    out[start * 2 + i] = (leftStereoChunk[i] + rightStereoChunk[i]) * 0.5f
                }
            }

            if (spatial8d) phase = (phase + step * n) % (2.0 * PI)
            start += n
        }
    }

    private fun passThrough(
        input: FloatArray,
        out: FloatArray,
        fromFrame: Int,
        frames: Int
    ) {
        if (inputChannels == 1) {
            for (f in fromFrame until frames) {
                val v = input[f]
                out[f * 2] = v
                out[f * 2 + 1] = v
            }
        } else if (out !== input) {
            System.arraycopy(
                input,
                fromFrame * 2,
                out,
                fromFrame * 2,
                (frames - fromFrame) * 2
            )
        }
    }

    // ---- Mode 8D gaya YouTube (tanpa HRTF) ----

    private fun lowpassCoef(dull: Float, sr: Float, farCutoffHz: Float): Float {
        val d = dull.coerceIn(0f, 1f)
        val fc = FRONT_CUTOFF_HZ + (farCutoffHz - FRONT_CUTOFF_HZ) * d
        return 1f - exp(-(2.0 * PI * fc / sr).toFloat())
    }

    private fun processPan8D(
        input: FloatArray,
        out: FloatArray,
        frames: Int,
        refined: Boolean = true
    ) {
        val rv = reverb
        val step = phaseStep()
        val depth = panDepth.coerceIn(0.1f, 1f)
        val sr = sampleRateHz.coerceAtLeast(1).toFloat()
        val bassCoef = (2.0 * PI * BASS_SPLIT_HZ / sr).toFloat().coerceIn(0f, 1f)
        val sideKeep = if (refined) 0.65f else 0.35f
        val farCutoffHz = if (refined) 6000f else 3500f
        val reverbWet = if (refined) 0.12f else 0.20f

        var inIdx = 0
        var outIdx = 0

        repeat(frames) {
            val inL: Float
            val inR: Float

            if (inputChannels == 1) {
                inL = input[inIdx++]
                inR = inL
            } else {
                inL = input[inIdx++]
                inR = input[inIdx++]
            }

            // Persempit stereo agar lagu bergerak sebagai satu sumber.
            val mid = (inL + inR) * 0.5f
            val side = (inL - inR) * 0.5f
            val nl = mid + side * sideKeep
            val nr = mid - side * sideKeep

            // Bass tetap di tengah.
            bassState += bassCoef * (mid - bassState)
            val hl = nl - bassState
            val hr = nr - bassState

            val s = sin(phase).toFloat()
            val c = cos(phase).toFloat()

            val theta = (s * depth + 1f) * (PI * 0.25).toFloat()
            val gl = cos(theta) * PAN_MAKEUP
            val gr = sin(theta) * PAN_MAKEUP

            // Depan: phase 0, kanan: 90, belakang: 180, kiri: 270 derajat.
            val behind = max(0f, -c) * BEHIND_DULL
            val dullL = max(max(0f, s) * depth, behind)
            val dullR = max(max(0f, -s) * depth, behind)

            lpL += lowpassCoef(dullL, sr, farCutoffHz) * (hl * gl - lpL)
            lpR += lowpassCoef(dullR, sr, farCutoffHz) * (hr * gr - lpR)

            var outLeft = lpL + bassState * BASS_GAIN
            var outRight = lpR + bassState * BASS_GAIN

            if (rv != null) {
                rv.process((outLeft + outRight) * 0.5f)
                outLeft += rv.left * reverbWet
                outRight += rv.right * reverbWet
            }

            out[outIdx++] = outLeft
            out[outIdx++] = outRight

            phase = (phase + step) % (2.0 * PI)
        }
    }

    private fun process3D8D(
        input: FloatArray,
        out: FloatArray,
        frames: Int
    ) {
        processPan8D(input, out, frames, refined = false)

        val width = 1f + widthStrength.coerceIn(0f, 1f) * WIDTH_MAX
        val midGain = 1f + (width - 1f) * PRESENCE_GUARD
        var index = 0
        repeat(frames) {
            val left = out[index]
            val right = out[index + 1]
            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f
            out[index] = mid * midGain + side * width
            out[index + 1] = mid * midGain - side * width
            index += 2
        }
    }

    private fun processSurround(
        input: FloatArray,
        out: FloatArray,
        frames: Int,
        widen: Boolean
    ) {
        val width = 1f + widthStrength.coerceIn(0f, 1f) * WIDTH_MAX
        val midGain = 1f + (width - 1f) * PRESENCE_GUARD

        if (inputChannels == 1) {
            var inputIndex = 0
            var outputIndex = 0

            repeat(frames) {
                val value = input[inputIndex++]

                val echoLeft = readDelay(delayBufferL)
                val echoRight = readDelay(delayBufferR)

                val outLeft = value + echoLeft * ECHO_FEEDBACK
                val outRight = value + echoRight * ECHO_FEEDBACK

                delayBufferL[delayWritePos] = outLeft
                delayBufferR[delayWritePos] = outRight

                advanceDelayPosition()

                out[outputIndex++] = outLeft
                out[outputIndex++] = outRight
            }

            return
        }

        var inputIndex = 0
        var outputIndex = 0

        repeat(frames) {
            val left = input[inputIndex++]
            val right = input[inputIndex++]

            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f

            val widenedLeft =
                if (widen) mid * midGain + side * width else left
            val widenedRight =
                if (widen) mid * midGain - side * width else right

            val echoLeft = readDelay(delayBufferL)
            val echoRight = readDelay(delayBufferR)

            val outLeft = widenedLeft + echoLeft * ECHO_FEEDBACK
            val outRight = widenedRight + echoRight * ECHO_FEEDBACK

            delayBufferL[delayWritePos] = outLeft
            delayBufferR[delayWritePos] = outRight

            advanceDelayPosition()

            out[outputIndex++] = outLeft
            out[outputIndex++] = outRight
        }
    }

    private fun phaseStep(): Double {
        val sampleRate = sampleRateHz.coerceAtLeast(1)
        val rotation = rotationSeconds.coerceIn(4f, 60f)

        return (2.0 * PI) / (rotation * sampleRate)
    }

    private fun readDelay(buffer: FloatArray): Float {
        if (buffer.isEmpty()) {
            return 0f
        }

        val readPosition =
            (delayWritePos - delayReadOffset + buffer.size) % buffer.size

        return buffer[readPosition]
    }

    private fun advanceDelayPosition() {
        if (delayBufferL.isEmpty() || delayBufferR.isEmpty()) {
            return
        }

        delayWritePos = (delayWritePos + 1) % delayBufferL.size
    }

    private fun duplicateMono(
        input: FloatArray,
        out: FloatArray,
        frames: Int
    ) {
        var outputIndex = 0

        for (frame in 0 until frames) {
            val value = input[frame]

            out[outputIndex++] = value
            out[outputIndex++] = value
        }
    }

    private fun resetDsp() {
        phase = 0.0
        delayWritePos = 0

        val delaySamples =
            (sampleRateHz * ECHO_DELAY_SECONDS).toInt().coerceAtLeast(1)

        if (delayBufferL.size != delaySamples) {
            delayBufferL = FloatArray(delaySamples)
            delayBufferR = FloatArray(delaySamples)
        } else {
            delayBufferL.fill(0f)
            delayBufferR.fill(0f)
        }

        delayReadOffset = delaySamples

        reverb = RoomReverb(sampleRateHz.coerceAtLeast(8000))
        bassState = 0f
        lpL = 0f
        lpR = 0f
    }

    companion object {
        const val MODE_OFF = 0
        const val MODE_3D = 1
        const val MODE_8D = 2
        const val MODE_3D_8D = 3
        const val MODE_SURROUND = 4
        const val MODE_CUSTOM = 5
        const val MODE_HRTF = 6
        const val MODE_HRTF_8D = 7

        const val DEFAULT_WIDTH_STRENGTH = 0.35f
        const val DEFAULT_ROTATION_SECONDS = 8f
        const val DEFAULT_PAN_DEPTH = 0.60f

        private const val CHUNK_FRAMES = 256
        private const val STEREO_SOURCE_ANGLE = 30f

        private const val WIDTH_MAX = 1.8f
        private const val SIMPLE_3D_WIDTH_MAX = 0.5f
        private const val PRESENCE_GUARD = 0.35f
        private const val ECHO_DELAY_SECONDS = 0.38f
        private const val ECHO_FEEDBACK = 0.1f
        private const val SPATIAL_OUTPUT_GAIN = 0.82f
        private const val SOFT_CLIP_THRESHOLD = 0.98f

        // Penyetelan 8D gaya YouTube.
        private const val PAN_MAKEUP = 1.2f
        private const val BASS_SPLIT_HZ = 120f
        private const val BASS_GAIN = 0.9f
        private const val FRONT_CUTOFF_HZ = 16000f
        private const val BEHIND_DULL = 0.6f
    }
}
