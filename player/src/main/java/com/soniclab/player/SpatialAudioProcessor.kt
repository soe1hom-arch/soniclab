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

enum class HrtfStatus {
    OFF,
    PENDING,
    ACTIVE,
    UNAVAILABLE,
    FAILED
}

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
                setHrtfStatus(if (hrtf) HrtfStatus.PENDING else HrtfStatus.OFF)
            } else {
                // Manual/custom modes do not run the HRTF renderer.
                setHrtfStatus(HrtfStatus.OFF)
            }
        }

    @Volatile
    var hrtfStatus: HrtfStatus = HrtfStatus.OFF
        private set

    /** Optional observer used to refresh the UI when native HRTF changes state. */
    @Volatile
    var onHrtfStatusChanged: ((HrtfStatus) -> Unit)? = null

    private fun setHrtfStatus(status: HrtfStatus) {
        if (hrtfStatus == status) return
        hrtfStatus = status
        onHrtfStatusChanged?.invoke(status)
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
    var hrtfElevation: Float = 0f

    @Volatile
    var hrtfDistanceMeters: Float = 1.0f

    /** Approximate head-width fit: scales interaural time difference, not the SOFA filters. */
    @Volatile
    var hrtfItdScale: Float = 1.0f

    /** Head yaw reported by a compatible headphone TYPE_HEAD_TRACKER sensor. */
    @Volatile
    var headYawDegrees: Float = 0f

    @Volatile
    var hrtfRoomWet: Float = 0.12f

    @Volatile
    var hrtfRoomSize: Float = 0.5f

    /** 0..1; subtle low-frequency delayed opposite-channel feed. */
    @Volatile
    var crossfeedAmount: Float = 0f
        set(value) {
            val previous = field
            field = value.coerceIn(0f, 1f)
            if (previous > 0.001f && field <= 0.001f) {
                crossfeedResetPending = true
            }
        }

    @Volatile
    private var crossfeedResetPending = false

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
    private var sideLowState = 0f
    private var sideLowInitialized = false
    private var lpL = 0f
    private var lpR = 0f
    private var crossfeedLowL = 0f
    private var crossfeedLowR = 0f
    private var crossfeedDelayL = FloatArray(0)
    private var crossfeedDelayR = FloatArray(0)
    private var crossfeedWrite = 0
    private var crossfeedReadOffset = 0
    private var crossfeedLowpassCoefficient = 0f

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
            setHrtfStatus(if (hrtf) HrtfStatus.PENDING else HrtfStatus.OFF)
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
            crossfeedAmount > 0.001f ||
            crossfeedResetPending ||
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

        if (crossfeedAmount > 0.001f && outputChannels == 2) {
            processCrossfeed(out, frames)
        } else if (crossfeedResetPending) {
            resetCrossfeedState()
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
            setHrtfStatus(if (hrtf) HrtfStatus.PENDING else HrtfStatus.OFF)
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
            setHrtfStatus(if (hrtf) HrtfStatus.PENDING else HrtfStatus.OFF)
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
        setHrtfStatus(HrtfStatus.PENDING)
        if (inputChannels !in 1..2) {
            Log.e("SonicLabHRTF", "HRTF_UNSUPPORTED_CHANNELS: $inputChannels")
            setHrtfStatus(HrtfStatus.UNAVAILABLE)
            return
        }
        val data = sofaData
        if (data == null || data.isEmpty()) {
            Log.e("SonicLabHRTF", "SOFA_NOT_AVAILABLE: packaged asset bytes were not supplied")
            setHrtfStatus(HrtfStatus.UNAVAILABLE)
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
            setHrtfStatus(HrtfStatus.FAILED)
            return
        }
        hrtfEngines = HrtfEngines(left, right)
        setHrtfStatus(HrtfStatus.ACTIVE)
        Log.i("SonicLabHRTF", "HRTF_READY=true sampleRate=$sampleRateHz sofaBytes=${data.size}")
    }

    private fun process3D(
        input: FloatArray,
        out: FloatArray,
        frames: Int
    ) {
        val strength = widthStrength.coerceIn(0f, 1f)
        // Keep low-frequency image stable while widening upper side information.
        val lowWidth = 1f + strength * 0.18f
        val highWidth = 1f + strength * SIMPLE_3D_WIDTH_MAX
        val lowCoef = (1.0 - exp(-2.0 * PI * WIDTH_LOW_CROSSOVER_HZ / sampleRateHz.coerceAtLeast(1))).toFloat()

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
            if (!sideLowInitialized) {
                sideLowState = side
                sideLowInitialized = true
            } else {
                sideLowState += lowCoef * (side - sideLowState)
            }
            val widenedSide = sideLowState * lowWidth + (side - sideLowState) * highWidth
            out[outputIndex++] = mid + widenedSide
            out[outputIndex++] = mid - widenedSide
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
            val worldAzimuth = if (spatial8d) {
                -((phase / (2.0 * PI)) * 360.0).toFloat()
            } else {
                hrtfAzimuth
            }
            // A world-fixed source moves in the opposite direction to head yaw.
            val azimuth = normalizeAzimuth(worldAzimuth - headYawDegrees)

            val okLeft = safeHrtfProcess(
                renderer = engines.left,
                input = leftChunk,
                output = leftStereoChunk,
                frames = n,
                azimuthDegrees = azimuth + if (engines.right != null) STEREO_SOURCE_ANGLE else 0f
            )
            val okRight = okLeft && (engines.right?.let { rightRenderer ->
                safeHrtfProcess(
                    renderer = rightRenderer,
                    input = rightChunk,
                    output = rightStereoChunk,
                    frames = n,
                    azimuthDegrees = azimuth - STEREO_SOURCE_ANGLE
                )
            } ?: true)

            if (!okLeft || !okRight) {
                synchronized(hrtfLock) {
                    if (hrtfEngines === engines) {
                        Log.e("SonicLabHRTF", "HRTF_PROCESSING_FAILED; falling back")
                        releaseHrtfLocked()
                        hrtfInitAttempted = true
                        setHrtfStatus(HrtfStatus.FAILED)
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

    private fun normalizeAzimuth(value: Float): Float {
        var result = value % 360f
        if (result > 180f) result -= 360f
        if (result < -180f) result += 360f
        return result
    }

    /**
     * Conservative headphone crossfeed: a low-passed, sub-millisecond copy
     * of each channel is mixed into the opposite ear. It is deliberately
     * subtle and level-normalized so it does not inflate loudness.
     */
    private fun resetCrossfeedState() {
        crossfeedDelayL.fill(0f)
        crossfeedDelayR.fill(0f)
        crossfeedWrite = 0
        crossfeedLowL = 0f
        crossfeedLowR = 0f
        crossfeedResetPending = false
    }

    private fun processCrossfeed(out: FloatArray, frames: Int) {
        val leftBuffer = crossfeedDelayL
        val rightBuffer = crossfeedDelayR
        if (leftBuffer.isEmpty() || rightBuffer.isEmpty()) return

        val amount = crossfeedAmount.coerceIn(0f, 1f)
        val crossGain = 0.24f * amount
        val dryGain = 1f / (1f + crossGain)
        var write = crossfeedWrite
        val delay = crossfeedReadOffset
        val coefficient = crossfeedLowpassCoefficient

        repeat(frames) { frame ->
            val index = frame * 2
            val left = out[index]
            val right = out[index + 1]
            crossfeedLowL += coefficient * (left - crossfeedLowL)
            crossfeedLowR += coefficient * (right - crossfeedLowR)

            leftBuffer[write] = crossfeedLowL
            rightBuffer[write] = crossfeedLowR
            val read = (write - delay + leftBuffer.size) % leftBuffer.size
            val delayedLeft = leftBuffer[read]
            val delayedRight = rightBuffer[read]

            out[index] = left * dryGain + delayedRight * crossGain * dryGain
            out[index + 1] = right * dryGain + delayedLeft * crossGain * dryGain
            write++
            if (write >= leftBuffer.size) write = 0
        }
        crossfeedWrite = write
    }

    private fun safeHrtfProcess(
        renderer: HrtfRenderer,
        input: FloatArray,
        output: FloatArray,
        frames: Int,
        azimuthDegrees: Float
    ): Boolean = try {
        renderer.processAdvanced(
            input = input,
            output = output,
            frames = frames,
            azimuthDegrees = azimuthDegrees,
            elevationDegrees = hrtfElevation.coerceIn(-45f, 45f),
            reverbWet = hrtfRoomWet.coerceIn(0f, 0.45f),
            distanceMeters = hrtfDistanceMeters.coerceIn(0.4f, 3f),
            roomSize = hrtfRoomSize.coerceIn(0f, 1f),
            itdScale = hrtfItdScale.coerceIn(0.8f, 1.2f)
        )
    } catch (error: Exception) {
        Log.e("SonicLabHRTF", "HRTF renderer threw while processing", error)
        false
    } catch (error: LinkageError) {
        Log.e("SonicLabHRTF", "HRTF native renderer became unavailable", error)
        false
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
        val strength = widthStrength.coerceIn(0f, 1f)
        val width = 1f + strength * WIDTH_MAX
        val midGain = 1f + (width - 1f) * PRESENCE_GUARD
        val wet = SURROUND_REFLECTION_MIX * (0.55f + strength * 0.45f)

        var inputIndex = 0
        var outputIndex = 0
        repeat(frames) {
            val left: Float
            val right: Float
            if (inputChannels == 1) {
                val mono = input[inputIndex++]
                left = mono
                right = mono
            } else {
                left = input[inputIndex++]
                right = input[inputIndex++]
            }

            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f
            val dryLeft = if (widen) mid * midGain + side * width else left
            val dryRight = if (widen) mid * midGain - side * width else right

            // Short, cross-channel early reflections create spaciousness without
            // the obvious 380 ms feedback echo used by the previous version.
            val delayedLeft = readDelay(delayBufferL)
            val delayedRight = readDelay(delayBufferR)
            val reflectedLeft = delayedLeft * SURROUND_REFLECTION_GAIN + delayedRight * SURROUND_CROSS_GAIN
            val reflectedRight = delayedRight * SURROUND_REFLECTION_GAIN + delayedLeft * SURROUND_CROSS_GAIN
            val outLeft = dryLeft + reflectedLeft * wet
            val outRight = dryRight + reflectedRight * wet

            delayBufferL[delayWritePos] = dryLeft
            delayBufferR[delayWritePos] = dryRight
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
        sideLowState = 0f
        sideLowInitialized = false
        lpL = 0f
        lpR = 0f

        val safeRate = sampleRateHz.coerceAtLeast(8000)
        val crossfeedDelaySamples = (safeRate * CROSSFEED_DELAY_SECONDS)
            .toInt().coerceIn(1, safeRate / 500)
        val crossfeedSize = crossfeedDelaySamples + 1
        crossfeedDelayL = FloatArray(crossfeedSize)
        crossfeedDelayR = FloatArray(crossfeedSize)
        crossfeedReadOffset = crossfeedDelaySamples
        crossfeedWrite = 0
        crossfeedLowpassCoefficient = (1.0 - exp(
            -2.0 * PI * CROSSFEED_CUTOFF_HZ / safeRate
        )).toFloat().coerceIn(0f, 1f)
        crossfeedLowL = 0f
        crossfeedLowR = 0f
        crossfeedResetPending = false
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
        private const val ECHO_DELAY_SECONDS = 0.021f
        private const val WIDTH_LOW_CROSSOVER_HZ = 180.0
        private const val SURROUND_REFLECTION_MIX = 0.28f
        private const val SURROUND_REFLECTION_GAIN = 0.62f
        private const val SURROUND_CROSS_GAIN = 0.24f
        private const val CROSSFEED_DELAY_SECONDS = 0.00055f
        private const val CROSSFEED_CUTOFF_HZ = 700.0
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
