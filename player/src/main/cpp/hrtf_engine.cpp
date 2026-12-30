// Copyright 2026 soe1hom-arch
// SPDX-License-Identifier: Apache-2.0

#include <jni.h>
#include <android/log.h>
#include <mysofa.h>

#include <algorithm>
#include <array>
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

// Normalisasi energi total (L2 norm) agar kenyaringan konsisten untuk berbagai filterLength.
constexpr float kTargetIrGain = 0.85f;

// Dry ringan menjaga kejernihan vokal tanpa mengalahkan efek ruang 8D.
// Total dryGain + hrtfWetGain = 1.0f agar bass dan mid-high tetap seimbang.
constexpr float kDefaultDryGain = 0.25f;
constexpr float kDefaultHrtfWetGain = 0.75f;

// Bantuan panning lembut (0.0 = murni HRTF, 0.35 = penekanan arah tambahan tanpa mematikan telinga lawan).
constexpr float kPanAssistAmount = 0.35f;

// Parameter reverb Schroeder stereo.
constexpr float kReverbSendGain = 0.32f;
constexpr float kReverbWetScale = 0.75f;
constexpr float kAllpassFeedback = 0.50f;

constexpr float kMaxDelaySeconds = 0.010f;
constexpr float kAngleChangeThreshold = 0.15f;
constexpr float kBaseDistanceMeters = 1.00f;

// Bass di bawah 120 Hz tetap mono dan di tengah.
constexpr float kBassSplitFrequency = 120.0f;
constexpr float kDelaySmoothingSeconds = 0.005f;

struct ReverbDelayLine {
    std::vector<float> buffer;
    int write = 0;
    float dampState = 0.0f;

    void init(int sizeSamples) {
        buffer.assign(std::max(16, sizeSamples), 0.0f);
        write = 0;
        dampState = 0.0f;
    }
};

struct SimpleReverb {
    static constexpr int kNumCombs = 4;
    static constexpr int kNumAllpasses = 2;

    std::array<ReverbDelayLine, kNumCombs> combL;
    std::array<ReverbDelayLine, kNumCombs> combR;
    std::array<ReverbDelayLine, kNumAllpasses> allpassL;
    std::array<ReverbDelayLine, kNumAllpasses> allpassR;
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
    float lastItdScale = -1.0f;

    int filterTransitionRemaining = 0;
    float filterRamp = 0.0f;

    float dryGain = kDefaultDryGain;
    float hrtfWetGain = kDefaultHrtfWetGain;
    float smoothedReverbWet = 0.12f;
    float smoothedRoomFeedback = 0.75f;
    float smoothedRoomDamping = 0.325f;

    float bassCoefficient = 0.015f;
    float delaySmoothing = 0.004f;
    float bassState = 0.0f;

    SimpleReverb reverb;

    ~BinauralEngine() {
        if (sofa != nullptr) {
            mysofa_close(sofa);
            sofa = nullptr;
        }
    }
};

BinauralEngine *asEngine(jlong handle) {
    return reinterpret_cast<BinauralEngine *>(handle);
}

inline float flushDenormal(float value) {
    return (std::fabs(value) < 1e-20f) ? 0.0f : value;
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
    double energy = 0.0;
    const size_t length = left.size();

    for (size_t i = 0; i < length; ++i) {
        const double l = static_cast<double>(left[i]);
        const double r = static_cast<double>(right[i]);
        energy += l * l + r * r;
    }

    if (length == 0 || energy <= 0.0) {
        return;
    }

    // Rata-rata energi per kanal (menjaga ILD antara L dan R tetap utuh).
    const double l2Norm = std::sqrt(energy * 0.5);

    if (!std::isfinite(l2Norm) || l2Norm <= 0.0) {
        return;
    }

    const float gain = static_cast<float>(
        static_cast<double>(kTargetIrGain) / l2Norm
    );

    for (size_t i = 0; i < length; ++i) {
        left[i] *= gain;
        right[i] *= gain;
    }
}

bool updateFilter(
    BinauralEngine &engine,
    float azimuthDegrees,
    float elevationDegrees,
    float distanceMeters,
    float itdScale
) {
    if (engine.sofa == nullptr || engine.filterLength <= 0) {
        return false;
    }

    if (!std::isfinite(azimuthDegrees) ||
        !std::isfinite(elevationDegrees) ||
        !std::isfinite(distanceMeters) ||
        !std::isfinite(itdScale)) {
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
    const float safeItdScale = std::clamp(itdScale, 0.80f, 1.20f);

    const float azimuthDiff = std::fabs(
        std::remainder(azimuth - engine.lastAzimuth, 360.0f)
    );

    if (azimuthDiff < kAngleChangeThreshold &&
        std::fabs(elevation - engine.lastElevation) < kAngleChangeThreshold &&
        std::fabs(distance - engine.lastDistance) < 0.010f &&
        std::fabs(safeItdScale - engine.lastItdScale) < 0.001f) {
        return true;
    }

    // Konvensi libmysofa: phi (azimuth deg, + = kiri), theta (elevasi deg), r (meter).
    float position[3] = {
        azimuth,
        elevation,
        distance
    };

    mysofa_s2c(position);

    float delayLSamples = 0.0f;
    float delayRSamples = 0.0f;

    mysofa_getfilter_float(
        engine.sofa,
        position[0],
        position[1],
        position[2],
        engine.targetLeft.data(),
        engine.targetRight.data(),
        &delayLSamples,
        &delayRSamples
    );

    if (!std::isfinite(delayLSamples) ||
        !std::isfinite(delayRSamples)) {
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

    // The bundled SOFA Data.Delay values are in samples; libmysofa
    // resamples those values along with the impulse responses.
    // Approximate head-width personalization by scaling only the interaural
    // time difference (ITD), preserving the pair's mean propagation delay.
    const float meanDelay = 0.5f * (delayLSamples + delayRSamples);
    const float halfDifference = 0.5f * (delayLSamples - delayRSamples) * safeItdScale;
    engine.targetDelayLeftSamples = std::clamp(
        meanDelay + halfDifference, 0.0f, maxDelaySamples
    );
    engine.targetDelayRightSamples = std::clamp(
        meanDelay - halfDifference, 0.0f, maxDelaySamples
    );

    engine.lastAzimuth = azimuth;
    engine.lastElevation = elevation;
    engine.lastDistance = distance;
    engine.lastItdScale = safeItdScale;

    engine.filterTransitionRemaining = engine.filterLength;

    return true;
}

void initReverb(
    BinauralEngine &engine,
    int sampleRate
) {
    constexpr std::array<float, SimpleReverb::kNumCombs> kCombSeconds = {
        0.02531f, 0.02971f, 0.03413f, 0.03877f
    };
    constexpr std::array<float, SimpleReverb::kNumAllpasses> kAllpassSeconds = {
        0.00511f, 0.01129f
    };
    constexpr float kStereoSpreadSeconds = 0.00053f;

    const float fs = static_cast<float>(sampleRate);

    for (int i = 0; i < SimpleReverb::kNumCombs; ++i) {
        engine.reverb.combL[i].init(
            static_cast<int>(kCombSeconds[i] * fs)
        );
        engine.reverb.combR[i].init(
            static_cast<int>((kCombSeconds[i] + kStereoSpreadSeconds) * fs)
        );
    }

    for (int i = 0; i < SimpleReverb::kNumAllpasses; ++i) {
        engine.reverb.allpassL[i].init(
            static_cast<int>(kAllpassSeconds[i] * fs)
        );
        engine.reverb.allpassR[i].init(
            static_cast<int>((kAllpassSeconds[i] + kStereoSpreadSeconds) * fs)
        );
    }
}

float processComb(
    ReverbDelayLine &line,
    float input,
    float feedback,
    float damping
) {
    const int size = static_cast<int>(line.buffer.size());

    // Sampel tertua (tepat tertunda `size` sampel) berada di posisi `write`.
    const float delayed = line.buffer[line.write];

    line.dampState = flushDenormal(
        line.dampState * (1.0f - damping) + delayed * damping
    );

    line.buffer[line.write] = flushDenormal(
        input + line.dampState * feedback
    );

    if (++line.write >= size) {
        line.write = 0;
    }

    return delayed;
}

float processAllpass(
    ReverbDelayLine &line,
    float input,
    float feedback
) {
    const int size = static_cast<int>(line.buffer.size());
    const float delayed = line.buffer[line.write];

    // Persamaan allpass Schroeder dengan magnitudo datar:
    // H(z) = (z^-m - g) / (1 - g * z^-m)
    const float stored = flushDenormal(input + delayed * feedback);
    const float output = delayed - feedback * stored;

    line.buffer[line.write] = stored;

    if (++line.write >= size) {
        line.write = 0;
    }

    return output;
}

void processReverb(
    BinauralEngine &engine,
    float spatialL,
    float spatialR,
    float reverbWet,
    float roomSize,
    float &left,
    float &right
) {
    const float safeRoomSize = std::clamp(roomSize, 0.0f, 1.0f);
    const float roomFeedbackTarget = 0.60f + safeRoomSize * 0.30f;
    const float roomDampingTarget = 0.45f - safeRoomSize * 0.25f;
    // Smooth room and wet controls to avoid parameter zipper noise on the audio thread.
    engine.smoothedRoomFeedback += 0.0015f * (roomFeedbackTarget - engine.smoothedRoomFeedback);
    engine.smoothedRoomDamping += 0.0015f * (roomDampingTarget - engine.smoothedRoomDamping);
    engine.smoothedReverbWet += 0.0020f * (reverbWet - engine.smoothedReverbWet);
    const float smoothWet = engine.smoothedReverbWet;
    const float roomFeedback = engine.smoothedRoomFeedback;
    const float roomDamping = engine.smoothedRoomDamping;
    const float sendScale = (smoothWet > 0.0005f) ? kReverbSendGain : 0.0f;
    const float sendL = spatialL * sendScale;
    const float sendR = spatialR * sendScale;

    float sumL = 0.0f;
    float sumR = 0.0f;

    for (int i = 0; i < SimpleReverb::kNumCombs; ++i) {
        sumL += processComb(
            engine.reverb.combL[i],
            sendL,
            roomFeedback,
            roomDamping
        );
        sumR += processComb(
            engine.reverb.combR[i],
            sendR,
            roomFeedback,
            roomDamping
        );
    }

    constexpr float kCombNorm = 1.0f / static_cast<float>(SimpleReverb::kNumCombs);
    sumL *= kCombNorm;
    sumR *= kCombNorm;

    for (int i = 0; i < SimpleReverb::kNumAllpasses; ++i) {
        sumL = processAllpass(
            engine.reverb.allpassL[i],
            sumL,
            kAllpassFeedback
        );
        sumR = processAllpass(
            engine.reverb.allpassR[i],
            sumR,
            kAllpassFeedback
        );
    }

    if (smoothWet > 0.0005f) {
        const float crossL = sumL * 0.70f + sumR * 0.30f;
        const float crossR = sumR * 0.70f + sumL * 0.30f;

        const float wetScale = smoothWet * kReverbWetScale;
        left += crossL * wetScale;
        right += crossR * wetScale;
    }
}

float softLimit(float value) {
    if (!std::isfinite(value)) {
        return 0.0f;
    }

    const float absValue = std::fabs(value);

    if (absValue <= 0.90f) {
        return value;
    }

    const float excess = absValue - 0.90f;
    const float limitedExcess = excess / (1.0f + excess * 6.0f);
    const float limited = 0.90f + limitedExcess;

    return value < 0.0f ? -limited : limited;
}

void processOne(
    BinauralEngine &engine,
    float rawInput,
    float reverbWet,
    float roomSize,
    float azimuthRadians,
    float &left,
    float &right
) {
    const float input = std::isfinite(rawInput) ? rawInput : 0.0f;

    // Pisahkan bass agar tetap mono dan tidak ikut berputar.
    engine.bassState = flushDenormal(
        engine.bassState + engine.bassCoefficient * (input - engine.bassState)
    );

    const float bass = engine.bassState;
    const float midHigh = input - bass;

    engine.history[engine.historyWrite] = midHigh;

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

        const float sample = engine.history[historyIndex];
        sumL += engine.activeLeft[tap] * sample;
        sumR += engine.activeRight[tap] * sample;

        if (--historyIndex < 0) {
            historyIndex = engine.filterLength - 1;
        }
    }

    engine.delayLeft[engine.delayWrite] = sumL;
    engine.delayRight[engine.delayWrite] = sumR;

    engine.delayLeftSamples += engine.delaySmoothing *
        (engine.targetDelayLeftSamples - engine.delayLeftSamples);
    engine.delayRightSamples += engine.delaySmoothing *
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

    // Equal-power pan assist selaras konvensi libmysofa:
    // +azimuth (+90 deg) = sisi kiri -> kiri lebih keras, kanan tetap terdengar.
    constexpr float kSqrt2 = 1.41421356237309504880f;
    const float pan = std::sin(azimuthRadians);
    const float panAngle = (1.0f - pan * kPanAssistAmount) * 0.25f * kPi;

    const float leftPanGain = std::cos(panAngle) * kSqrt2;
    const float rightPanGain = std::sin(panAngle) * kSqrt2;

    hrtfLeft *= leftPanGain;
    hrtfRight *= rightPanGain;

    // Bass sudah ada di dryGain * input, sehingga cukup ditambahkan hrtfWetGain * bass
    // agar total penguatan bass = (dryGain + hrtfWetGain) * bass = 1.0 * bass.
    left = engine.dryGain * input +
           engine.hrtfWetGain * (hrtfLeft + bass);

    right = engine.dryGain * input +
            engine.hrtfWetGain * (hrtfRight + bass);

    // Reverb stereo dikirim dari sinyal spasial.
    processReverb(
        engine,
        hrtfLeft,
        hrtfRight,
        reverbWet,
        roomSize,
        left,
        right
    );

    left = softLimit(left);
    right = softLimit(right);

    if (++engine.historyWrite >= engine.filterLength) {
        engine.historyWrite = 0;
    }

    if (++engine.delayWrite >= kDelayBufferSize) {
        engine.delayWrite = 0;
    }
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

    const float fs = static_cast<float>(sampleRate);
    engine->bassCoefficient = std::clamp(
        1.0f - std::exp(-kTwoPi * kBassSplitFrequency / fs),
        0.0f,
        1.0f
    );
    engine->delaySmoothing = std::clamp(
        1.0f - std::exp(-1.0f / (kDelaySmoothingSeconds * fs)),
        0.0f,
        1.0f
    );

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
            kBaseDistanceMeters,
            1.0f
        )) {
        LOGE("SOFA loaded but initial HRTF filter query failed");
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
    jfloat reverbWet,
    jfloat distanceMeters,
    jfloat roomSize,
    jfloat itdScale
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
                JNI_ABORT
            );
        }

        return JNI_FALSE;
    }

    const float safeAzimuth = std::isfinite(azimuthDegrees) ? azimuthDegrees : 0.0f;
    const float safeElevation = std::isfinite(elevationDegrees) ? elevationDegrees : 0.0f;
    const float reverbAmount = std::isfinite(reverbWet)
        ? std::clamp(reverbWet, 0.0f, 0.45f)
        : 0.15f;
    const float safeDistance = std::isfinite(distanceMeters)
        ? std::clamp(distanceMeters, 0.40f, 3.00f)
        : kBaseDistanceMeters;
    const float safeRoomSize = std::isfinite(roomSize)
        ? std::clamp(roomSize, 0.0f, 1.0f)
        : 0.5f;
    const float safeItdScale = std::isfinite(itdScale)
        ? std::clamp(itdScale, 0.80f, 1.20f)
        : 1.0f;

    if (!updateFilter(
            *engine,
            safeAzimuth,
            safeElevation,
            safeDistance,
            safeItdScale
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

    const float azimuthRadians = safeAzimuth * (kPi / 180.0f);

    for (int frame = 0; frame < frames; ++frame) {
        float left = 0.0f;
        float right = 0.0f;

        processOne(
            *engine,
            inputData[frame],
            reverbAmount,
            safeRoomSize,
            azimuthRadians,
            left,
            right
        );

        outputData[frame * 2] = left;
        outputData[frame * 2 + 1] = right;
    }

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
    delete engine;
}
