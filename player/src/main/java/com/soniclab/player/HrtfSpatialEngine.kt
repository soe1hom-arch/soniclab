package com.soniclab.player

internal interface HrtfRenderer {
    fun process(
        input: FloatArray,
        output: FloatArray,
        frames: Int,
        azimuthDegrees: Float,
        elevationDegrees: Float,
        reverbWet: Float
    ): Boolean

    /** Extended renderer controls. Test/fallback renderers may use the legacy implementation. */
    fun processAdvanced(
        input: FloatArray,
        output: FloatArray,
        frames: Int,
        azimuthDegrees: Float,
        elevationDegrees: Float,
        reverbWet: Float,
        distanceMeters: Float,
        roomSize: Float,
        itdScale: Float
    ): Boolean = process(
        input, output, frames, azimuthDegrees, elevationDegrees, reverbWet
    )

    fun release()
}

internal class HrtfSpatialEngine private constructor(
    nativeHandle: Long
) : HrtfRenderer {
    @Volatile
    private var handle: Long = nativeHandle

    @Synchronized
    override fun process(
        input: FloatArray,
        output: FloatArray,
        frames: Int,
        azimuthDegrees: Float,
        elevationDegrees: Float,
        reverbWet: Float
    ): Boolean {
        val currentHandle = handle
        if (currentHandle == 0L ||
            frames <= 0 ||
            input.size < frames ||
            output.size < frames * 2
        ) {
            return false
        }
        return nativeProcess(
            currentHandle, input, output, frames,
            azimuthDegrees, elevationDegrees, reverbWet,
            1.0f, 0.5f, 1.0f
        )
    }

    @Synchronized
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
        val currentHandle = handle
        if (currentHandle == 0L || frames <= 0 || input.size < frames || output.size < frames * 2) {
            return false
        }
        return nativeProcess(
            currentHandle, input, output, frames,
            azimuthDegrees, elevationDegrees, reverbWet,
            distanceMeters, roomSize, itdScale
        )
    }

    @Synchronized
    override fun release() {
        val currentHandle = handle
        if (currentHandle != 0L) {
            handle = 0L
            nativeDestroy(currentHandle)
        }
    }

    companion object {
        @Volatile
        private var libraryLoaded = false

        @Synchronized
        private fun ensureLibraryLoaded(): Boolean {
            if (libraryLoaded) return true
            return try {
                System.loadLibrary("soniclab_hrtf")
                libraryLoaded = true
                android.util.Log.i("SonicLabHRTF", "NATIVE_LIBRARY_LOADED: soniclab_hrtf")
                true
            } catch (error: UnsatisfiedLinkError) {
                android.util.Log.e("SonicLabHRTF", "Native HRTF library unavailable", error)
                false
            } catch (error: SecurityException) {
                android.util.Log.e("SonicLabHRTF", "Native HRTF library access denied", error)
                false
            }
        }

        fun create(sampleRate: Int, sofaData: ByteArray): HrtfSpatialEngine? {
            if (sampleRate !in 8000..192000 ||
                sofaData.isEmpty() ||
                !ensureLibraryLoaded()
            ) {
                return null
            }
            return try {
                val handle = nativeCreate(sampleRate, sofaData)
                if (handle != 0L) HrtfSpatialEngine(handle) else null
            } catch (error: UnsatisfiedLinkError) {
                android.util.Log.e("SonicLabHRTF", "Native HRTF creation failed", error)
                null
            } catch (error: Exception) {
                android.util.Log.e("SonicLabHRTF", "HRTF creation failed", error)
                null
            }
        }

        private external fun nativeCreate(sampleRate: Int, sofaData: ByteArray): Long
        private external fun nativeProcess(
            handle: Long,
            input: FloatArray,
            output: FloatArray,
            frames: Int,
            azimuthDegrees: Float,
            elevationDegrees: Float,
            reverbWet: Float,
            distanceMeters: Float,
            roomSize: Float,
            itdScale: Float
        ): Boolean
        private external fun nativeDestroy(handle: Long)
    }
}
