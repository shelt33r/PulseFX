#include "PulseDSP/DSPPipeline.hpp"
#include <algorithm>
#include <jni.h>

using pulsedsp::CompressorPreset;
using pulsedsp::DSPPipeline;

namespace {
DSPPipeline* fromHandle(jlong handle) {
    return reinterpret_cast<DSPPipeline*>(handle);
}
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeCreate(JNIEnv* /*env*/, jobject /*thiz*/) {
    auto* pipeline = new DSPPipeline();
    pipeline->setSampleRate(48000.0);
    return reinterpret_cast<jlong>(pipeline);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeDestroy(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    delete fromHandle(handle);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetSampleRate(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jdouble sampleRate) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setSampleRate(static_cast<double>(sampleRate));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeResetDsp(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->requestReset();
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeTriggerSafeRamp(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->requestAntiClickFade();
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeProcessInPlace(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jfloatArray data, jint frames) {
    auto* pipeline = fromHandle(handle);
    if (!pipeline || !data || frames <= 0) return;

    const jsize len = env->GetArrayLength(data);
    if (len < 0 || frames > len / 2) return;

    jboolean isCopy = JNI_FALSE;
    void* raw = env->GetPrimitiveArrayCritical(data, &isCopy);
    if (!raw) return;

    pipeline->processBlock(static_cast<float*>(raw), static_cast<size_t>(frames));
    env->ReleasePrimitiveArrayCritical(data, raw, 0);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetGlobalBypass(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean bypass) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setGlobalBypass(bypass == JNI_TRUE);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetPreampDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat gainDb) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setReplayGainDb(static_cast<float>(gainDb));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetCompressorBypass(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean bypass) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setCompressorBypass(bypass == JNI_TRUE);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetCompressorPreset(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jint presetIndex) {
    if (auto* pipeline = fromHandle(handle)) {
        const int clamped = std::clamp(static_cast<int>(presetIndex), 0, 3);
        pipeline->setCompressorPreset(static_cast<CompressorPreset>(clamped));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetCompressorParams(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle,
    jfloat thresholdDb, jfloat ratio, jfloat attackMs, jfloat releaseMs, jfloat mix) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setCompressorParams(thresholdDb, ratio, attackMs, releaseMs, mix);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetCompressorMakeupDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat makeupDb) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setCompressorMakeupDb(static_cast<float>(makeupDb));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetCompressorSidechainHpfHz(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat hz) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setCompressorSidechainHpfHz(static_cast<float>(hz));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetCompressorOutputDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat gainDb) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setCompressorOutputGainDb(static_cast<float>(gainDb));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetPostEqOutputDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat gainDb) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setPostEqOutputGainDb(static_cast<float>(gainDb));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetEqBypass(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean bypass) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setEQBypass(bypass == JNI_TRUE);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetEqBand(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jint bandIndex, jfloat gainDb) {
    auto* pipeline = fromHandle(handle);
    if (pipeline && bandIndex >= 0) {
        pipeline->setEQBandGain(static_cast<size_t>(bandIndex), static_cast<float>(gainDb));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetLimiterEnabled(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jboolean enabled) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setLimiterEnabled(enabled == JNI_TRUE);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeSetStereoWidth(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle, jfloat width) {
    if (auto* pipeline = fromHandle(handle)) {
        pipeline->setStereoWidth(static_cast<float>(width));
    }
}

extern "C" JNIEXPORT jfloat JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeGetCompressorGrDb(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* pipeline = fromHandle(handle);
    return pipeline ? static_cast<jfloat>(pipeline->getCompressorGainReductionDb()) : 0.0f;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_shelt33r_pulsefx_audio_NativeFxEngine_nativeIsZeroCpuBypass(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* pipeline = fromHandle(handle);
    return (pipeline && pipeline->isZeroCpuBypass()) ? JNI_TRUE : JNI_FALSE;
}
