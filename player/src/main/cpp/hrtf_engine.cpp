// Copyright 2026 soe1hom-arch
// SPDX-License-Identifier: Apache-2.0

#include <jni.h>
#include <android/log.h>
#include <mysofa.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <memory>
#include <new>
#include <vector>

#define LOG_TAG "SonicLabHRTF"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr float kPi = 3.14159265358979323846f;
constexpr float kTwoPi = 6.28318530717958647692f;

constexpr int kDelayBufferSize = 8192;

constexpr float kTargetIrRms = 0.30f;
constexpr float kMaxDelaySeconds = 0.010f;
constexpr float kAngleChangeThreshold = 0.15f;

constexpr float kDefaultDryGain = 0.78f;
constexpr float kDefaultHrtfWetGain = 0.22f;
constexpr float kDefaultReverbWetGain = 0.22f;

constexpr float kOrbitRateHz = 0.09f;

constexpr float kElevationDepthDegrees = 26.0f;
constexpr float kElevationPeriodSeconds = 8.5f;

constexpr float kBaseDistanceMeters = 1.05f;
constexpr float kDistanceDepthMeters = 0.12f;
constexpr float kDistancePeriodSeconds = 13.0f;

constexpr float kAutoPanDepth = 0.0f;

struct CombFilter {
    std::vector<float> buffer;
    int write = 0;
    float feedback = 0.0f;
    float dampState = 0.0f;
    float damping = 0.0f;
};

struct AllpassFilter {
    std::vector<float> buffer;
    int write = 0;
    float feedback = 0.0f;
};

struct RoomReverb {
    CombFilter combL[4];
    CombFilter combR[4];

    AllpassFilter allpassL[2];
    AllpassFilter allpassR[2];
};

struct BinauralEngine {
    MYSOFA_EASY *sofa = nullptr;
    int sampleRate = 48000;
    int filterLength = 0;

    std::vector<float> targetLeft;
    std::vector<float> targetRight;
    std::vector<float> activeLeft;
    std::vector<float> activeRight;

    std::vector<float> history;
    std::vector<float> delayLeft;
    std::vector<float> delayRight;

    int historyWrite = 0;
    int delayWrite = 0;

    float targetDelayLeftSamples = 0.0f;
    float targetDelayRightSamples = 0.0f;
    float delayLeftSamples = 0.0f;
    float delayRightSamples = 0.0f;

    float lastAzimuth = 10000.0f;
    float lastElevation = 10000.0f;
    float lastDistance = -1.0f;

    int filterTransitionRemaining = 0;
    float filterRamp = 0.0f;

    float dryGain = kDefaultDryGain;
    float hrtfWetGain = kDefaultHrtfWetGain;

    float orbitTime = 0.0f;

    RoomReverb reverb;
};

BinauralEngine *asEngine(jlong handle) {
    return reinterpret_cast<BinauralEngine *>(handle);
}

float readFractionalDelay(
    const std::vector<float> &buffer,
    int write,
    float delay
) {
    const float bounded = std::clamp(
        delay,
        0.0f,
        static_cast<float>(kDelayBufferSize - 2)
    );

    float position = static_cast<float>(write) - bounded;

    while (position < 0.0f) {
        position += static_cast<float>(kDelayBufferSize);
    }

    while (position >= static_cast<float>(kDelayBufferSize)) {
        position -= static_cast<float>(kDelayBufferSize);
    }

    const int index0 = static_cast<int>(position);
    const int index1 = (index0 + 1) % kDelayBufferSize;
    const float fraction = position - static_cast<float>(index0);

    return buffer[index0] * (1.0f - fraction) +
           buffer[index1] * fraction;
}

void normalizeIrPair(
    std::vector<float> &left,
    std::vector<float> &right
) {
    float energy = 0.0f;
    const size_t length = left.size();

    for (size_t i = 0; i < length; ++i) {
        energy += left[i] * left[i];
        energy += right[i] * right[i];
    }

    if (length == 0 || energy <= 0.0f) {
        return;
    }

    const float rms = std::sqrt(
        energy / static_cast<float>(length * 2)
    );

    if (!std::isfinite(rms) || rms <= 0.0f) {
        return;
    }

    const float gain = kTargetIrRms / rms;

    for (size_t i = 0; i < length; ++i) {
        left[i] *= gain;
        right[i] *= gain;
    }
}

bool updateFilter(
    BinauralEngine &engine,
    float azimuthDegrees,
    float elevationDegrees,
    float distanceMeters
) {
    if (engine.sofa == nullptr || engine.filterLength <= 0) {
        return false;
    }

    if (!std::isfinite(azimuthDegrees) ||
        !std::isfinite(elevationDegrees) ||
        !std::isfinite(distanceMeters)) {
        return false;
    }

    const float azimuth = std::remainder(azimuthDegrees, 360.0f);
    const float elevation = std::clamp(
        elevationDegrees,
        -80.0f,
        80.0f
    );

    const float distance = std::clamp(
        distanceMeters,
        0.40f,
        3.00f
    );

    if (std::fabs(azimuth - engine.lastAzimuth) < kAngleChangeThreshold &&
        std::fabs(elevation - engine.lastElevation) < kAngleChangeThreshold &&
        std::fabs(distance - engine.lastDistance) < 0.010f) {
        return true;
    }

    float position[3] = {
        azimuth,
        elevation,
        distance
    };

    mysofa_s2c(position);

    float delayLSeconds = 0.0f;
    float delayRSeconds = 0.0f;

    mysofa_getfilter_float(
        engine.sofa,
        position[0],
        position[1],
        position[2],
        engine.targetLeft.data(),
        engine.targetRight.data(),
        &delayLSeconds,
        &delayRSeconds
    );

    if (!std::isfinite(delayLSeconds) ||
        !std::isfinite(delayRSeconds)) {
        return false;
    }

    for (int i = 0; i < engine.filterLength; ++i) {
        if (!std::isfinite(engine.targetLeft[i]) ||
            !std::isfinite(engine.targetRight[i])) {
            return false;
        }
    }

    normalizeIrPair(engine.targetLeft, engine.targetRight);

    const float maxDelaySamples =
        kMaxDelaySeconds * static_cast<float>(engine.sampleRate);

    engine.targetDelayLeftSamples = std::clamp(
        delayLSeconds * static_cast<float>(engine.sampleRate),
        0.0f,
        maxDelaySamples
    );

    engine.targetDelayRightSamples = std::clamp(
        delayRSeconds * static_cast<float>(engine.sampleRate),
        0.0f,
        maxDelaySamples
    );

    engine.lastAzimuth = azimuth;
    engine.lastElevation = elevation;
    engine.lastDistance = distance;

    engine.filterTransitionRemaining = engine.filterLength;

    return true;
}

void initComb(
    CombFilter &comb,
    int sampleRate,
    float delaySeconds,
    float feedback,
    float damping
) {
    const int length = std::max(
        32,
        static_cast<int>(delaySeconds * sampleRate)
    );

    comb.buffer.assign(length, 0.0f);
    comb.write = 0;
    comb.feedback = feedback;
    comb.damping = damping;
    comb.dampState = 0.0f;
}

void initAllpass(
    AllpassFilter &allpass,
    int sampleRate,
    float delaySeconds,
    float feedback
) {
    const int length = std::max(
        16,
        static_cast<int>(delaySeconds * sampleRate)
    );

    allpass.buffer.assign(length, 0.0f);
    allpass.write = 0;
    allpass.feedback = feedback;
}

void initReverb(
    BinauralEngine &engine,
    int sampleRate
) {
    const float combDelays[4] = {
        0.0297f,
        0.0371f,
        0.0411f,
        0.0437f
    };

    const float allpassDelays[2] = {
        0.0051f,
        0.0017f
    };

    for (int i = 0; i < 4; ++i) {
        initComb(
            engine.reverb.combL[i],
            sampleRate,
            combDelays[i],
            0.66f,
            0.38f
        );

        initComb(
            engine.reverb.combR[i],
            sampleRate,
            combDelays[i] * 1.037f,
            0.66f,
            0.38f
        );
    }

    for (int i = 0; i < 2; ++i) {
        initAllpass(
            engine.reverb.allpassL[i],
            sampleRate,
            allpassDelays[i],
            0.58f
        );

        initAllpass(
            engine.reverb.allpassR[i],
            sampleRate,
            allpassDelays[i] * 1.043f,
            0.58f
        );
    }
}

float processComb(
    CombFilter &comb,
    float input
) {
    const int size = static_cast<int>(comb.buffer.size());
    const int readIndex = (comb.write + size - 1) % size;

    const float delayed = comb.buffer[readIndex];

    comb.dampState =
        comb.dampState * (1.0f - comb.damping) +
        delayed * comb.damping;

    const float output = delayed;
    const float feedbackInput =
        input + comb.dampState * comb.feedback;

    comb.buffer[comb.write] = feedbackInput;
    comb.write = (comb.write + 1) % size;

    return output;
}

float processAllpass(
    AllpassFilter &allpass,
    float input
) {
    const int size = static_cast<int>(allpass.buffer.size());
    const int readIndex = (allpass.write + size - 1) % size;

    const float delayed = allpass.buffer[readIndex];
    const float output = -input + delayed;

    allpass.buffer[allpass.write] =
        input + delayed * allpass.feedback;

    allpass.write = (allpass.write + 1) % size;

    return output;
}

void processReverb(
    BinauralEngine &engine,
    float input,
    float reverbWet,
    float &left,
    float &right
) {
    float sumL = 0.0f;
    float sumR = 0.0f;

    for (int i = 0; i < 4; ++i) {
        sumL += processComb(engine.reverb.combL[i], input);
        sumR += processComb(engine.reverb.combR[i], input);
    }

    sumL *= 0.18f;
    sumR *= 0.18f;

    for (int i = 0; i < 2; ++i) {
        sumL = processAllpass(engine.reverb.allpassL[i], sumL);
        sumR = processAllpass(engine.reverb.allpassR[i], sumR);
    }

    const float crossL = sumL * 0.70f + sumR * 0.30f;
    const float crossR = sumR * 0.70f + sumL * 0.30f;

    left += crossL * reverbWet;
    right += crossR * reverbWet;
}

float softLimit(float value) {
    if (!std::isfinite(value)) {
        return 0.0f;
    }

    const float limited = std::tanh(value * 0.80f) /
        std::tanh(0.80f);

    return std::clamp(limited, -0.98f, 0.98f);
}

void processOne(
    BinauralEngine &engine,
    float input,
    float reverbWet,
    float orbitPhase,
    float &left,
    float &right
) {
    engine.history[engine.historyWrite] = input;

    if (engine.filterTransitionRemaining > 0) {
        engine.filterRamp = 1.0f /
            static_cast<float>(engine.filterTransitionRemaining);

        --engine.filterTransitionRemaining;
    } else {
        engine.filterRamp = 0.0f;
    }

    float sumL = 0.0f;
    float sumR = 0.0f;
    int historyIndex = engine.historyWrite;

    for (int tap = 0; tap < engine.filterLength; ++tap) {
        if (engine.filterRamp > 0.0f) {
            engine.activeLeft[tap] += engine.filterRamp *
                (engine.targetLeft[tap] - engine.activeLeft[tap]);

            engine.activeRight[tap] += engine.filterRamp *
                (engine.targetRight[tap] - engine.activeRight[tap]);
        }

        sumL += engine.activeLeft[tap] * engine.history[historyIndex];
        sumR += engine.activeRight[tap] * engine.history[historyIndex];

        if (--historyIndex < 0) {
            historyIndex = engine.filterLength - 1;
        }
    }

    engine.delayLeft[engine.delayWrite] = sumL;
    engine.delayRight[engine.delayWrite] = sumR;

    constexpr float kDelaySmoothing = 0.030f;

    engine.delayLeftSamples += kDelaySmoothing *
        (engine.targetDelayLeftSamples - engine.delayLeftSamples);

    engine.delayRightSamples += kDelaySmoothing *
        (engine.targetDelayRightSamples - engine.delayRightSamples);

    float hrtfLeft = readFractionalDelay(
        engine.delayLeft,
        engine.delayWrite,
        engine.delayLeftSamples
    );

    float hrtfRight = readFractionalDelay(
        engine.delayRight,
        engine.delayWrite,
        engine.delayRightSamples
    );

    left = engine.dryGain * input +
           engine.hrtfWetGain * hrtfLeft;

    right = engine.dryGain * input +
            engine.hrtfWetGain * hrtfRight;

    if (kAutoPanDepth > 0.0f) {
        const float pan = std::sin(orbitPhase) * kAutoPanDepth;

        const float leftPanGain =
            std::cos((pan + 1.0f) * 0.25f * kPi);

        const float rightPanGain =
            std::sin((pan + 1.0f) * 0.25f * kPi);

        left *= leftPanGain;
        right *= rightPanGain;
    }

    processReverb(
        engine,
        input,
        reverbWet,
        left,
        right
    );

    left = softLimit(left);
    right = softLimit(right);

    engine.historyWrite =
        (engine.historyWrite + 1) % engine.filterLength;

    engine.delayWrite =
        (engine.delayWrite + 1) % kDelayBufferSize;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_soniclab_player_HrtfSpatialEngine_00024Companion_nativeCreate(
    JNIEnv *env,
    jobject,
    jint sampleRate,
    jbyteArray sofaData
) {
    if (sofaData == nullptr ||
        sampleRate < 8000 ||
        sampleRate > 192000) {
        LOGE(
            "Invalid HRTF initialization arguments: sampleRate=%d",
            sampleRate
        );
        return 0;
    }

    const jsize dataSize = env->GetArrayLength(sofaData);

    if (dataSize <= 0) {
        LOGE("SOFA asset is empty");
        return 0;
    }

    std::vector<char> data(static_cast<size_t>(dataSize));

    env->GetByteArrayRegion(
        sofaData,
        0,
        dataSize,
        reinterpret_cast<jbyte *>(data.data())
    );

    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        LOGE("Unable to copy SOFA bytes from Java");
        return 0;
    }

    int filterLength = 0;
    int error = MYSOFA_OK;

    MYSOFA_EASY *sofa = mysofa_open_data_no_norm(
        data.data(),
        static_cast<long>(data.size()),
        static_cast<float>(sampleRate),
        &filterLength,
        &error
    );

    if (sofa == nullptr || filterLength <= 0) {
        LOGE(
            "SOFA load failed: error=%d filterLength=%d bytes=%d",
            error,
            filterLength,
            dataSize
        );

        if (sofa != nullptr) {
            mysofa_close(sofa);
        }

        return 0;
    }

    auto engine = std::unique_ptr<BinauralEngine>(
        new (std::nothrow) BinauralEngine()
    );

    if (!engine) {
        mysofa_close(sofa);
        LOGE("Not enough memory for HRTF engine");
        return 0;
    }

    engine->sofa = sofa;
    engine->sampleRate = sampleRate;
    engine->filterLength = filterLength;

    engine->targetLeft.resize(filterLength);
    engine->targetRight.resize(filterLength);
    engine->activeLeft.resize(filterLength);
    engine->activeRight.resize(filterLength);

    engine->history.assign(filterLength, 0.0f);
    engine->delayLeft.assign(kDelayBufferSize, 0.0f);
    engine->delayRight.assign(kDelayBufferSize, 0.0f);

    initReverb(*engine, sampleRate);

    if (!updateFilter(
            *engine,
            0.0f,
            0.0f,
            kBaseDistanceMeters
        )) {
        LOGE("SOFA loaded but initial HRTF filter query failed");
        mysofa_close(sofa);
        return 0;
    }

    engine->activeLeft = engine->targetLeft;
    engine->activeRight = engine->targetRight;

    engine->delayLeftSamples = engine->targetDelayLeftSamples;
    engine->delayRightSamples = engine->targetDelayRightSamples;

    LOGI(
        "SOFA_LOADED: bytes=%d sampleRate=%d filterLength=%d",
        dataSize,
        sampleRate,
        filterLength
    );

    return reinterpret_cast<jlong>(engine.release());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_soniclab_player_HrtfSpatialEngine_00024Companion_nativeProcess(
    JNIEnv *env,
    jobject,
    jlong handle,
    jfloatArray input,
    jfloatArray output,
    jint frames,
    jfloat azimuthDegrees,
    jfloat elevationDegrees,
    jfloat reverbWet
) {
    auto *engine = asEngine(handle);

    if (engine == nullptr ||
        input == nullptr ||
        output == nullptr ||
        frames <= 0) {
        return JNI_FALSE;
    }

    const jsize inputLength = env->GetArrayLength(input);
    const jsize outputLength = env->GetArrayLength(output);

    if (inputLength < frames ||
        outputLength < frames * 2) {
        return JNI_FALSE;
    }

    jfloat *inputData = env->GetFloatArrayElements(input, nullptr);
    jfloat *outputData = env->GetFloatArrayElements(output, nullptr);

    if (inputData == nullptr || outputData == nullptr) {
        if (inputData != nullptr) {
            env->ReleaseFloatArrayElements(
                input,
                inputData,
                JNI_ABORT
            );
        }

        if (outputData != nullptr) {
            env->ReleaseFloatArrayElements(
                output,
                outputData,
                0
            );
        }

        return JNI_FALSE;
    }

    const float orbitCycle =
        engine->orbitTime * kOrbitRateHz;

    // Pergerakan melambat di awal dan akhir siklus,
    // yaitu ketika suara melewati depan/tengah.
    const float easedOrbit =
        0.5f - 0.5f * std::cos(orbitCycle * kTwoPi);

    const float orbitAzimuth =
        azimuthDegrees + easedOrbit * 360.0f;

    const float elevationPhase =
        engine->orbitTime * kTwoPi / kElevationPeriodSeconds;

    const float orbitElevation =
        elevationDegrees +
        kElevationDepthDegrees * std::sin(elevationPhase);

    const float distancePhase =
        engine->orbitTime * kTwoPi / kDistancePeriodSeconds;

    const float orbitDistance =
        kBaseDistanceMeters +
        kDistanceDepthMeters * std::sin(distancePhase);

    const float orbitPhase = easedOrbit * kTwoPi;

    if (!updateFilter(
            *engine,
            orbitAzimuth,
            orbitElevation,
            orbitDistance
        )) {
        env->ReleaseFloatArrayElements(
            input,
            inputData,
            JNI_ABORT
        );

        env->ReleaseFloatArrayElements(
            output,
            outputData,
            JNI_ABORT
        );

        LOGE("HRTF filter lookup failed during processing");
        return JNI_FALSE;
    }

    float reverbAmount = std::clamp(
        reverbWet,
        0.0f,
        0.40f
    );

    if (!std::isfinite(reverbAmount)) {
        reverbAmount = kDefaultReverbWetGain;
    }

    for (int frame = 0; frame < frames; ++frame) {
        float left = 0.0f;
        float right = 0.0f;

        processOne(
            *engine,
            inputData[frame],
            reverbAmount,
            orbitPhase,
            left,
            right
        );

        outputData[frame * 2] = left;
        outputData[frame * 2 + 1] = right;

        const float nextOrbitTime =
            engine->orbitTime +
            static_cast<float>(frame + 1) /
            static_cast<float>(engine->sampleRate);

        const float nextCycle =
            nextOrbitTime * kOrbitRateHz;

        const float nextEasedOrbit =
            0.5f - 0.5f * std::cos(nextCycle * kTwoPi);

        orbitPhase = nextEasedOrbit * kTwoPi;
    }

    engine->orbitTime += static_cast<float>(frames) /
        static_cast<float>(engine->sampleRate);

    env->ReleaseFloatArrayElements(
        input,
        inputData,
        JNI_ABORT
    );

    env->ReleaseFloatArrayElements(
        output,
        outputData,
        0
    );

    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_soniclab_player_HrtfSpatialEngine_00024Companion_nativeDestroy(
    JNIEnv *,
    jobject,
    jlong handle
) {
    auto *engine = asEngine(handle);

    if (engine != nullptr) {
        if (engine->sofa != nullptr) {
            mysofa_close(engine->sofa);
        }

        delete engine;
    }
}