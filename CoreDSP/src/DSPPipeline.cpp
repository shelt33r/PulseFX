#include "PulseDSP/DSPPipeline.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>

namespace pulsedsp {

namespace {
inline float sanitizeFloat(float v) noexcept {
    if (!std::isfinite(v) || std::fabs(v) < 1e-25f) {
        return 0.0f;
    }
    return v;
}

inline void smoothToward(float& current, float target, float coeff) noexcept {
    current += (target - current) * coeff;
    if (std::fabs(target - current) <= 1e-4f) {
        current = target;
    }
}
} // namespace

DSPPipeline::DSPPipeline() noexcept {
    for (auto& g : eqBandGains_) {
        g.store(0.0f, std::memory_order_relaxed);
    }
    compParamsDirty_.store(true, std::memory_order_relaxed);
    eqDirty_.store(true, std::memory_order_relaxed);
    resetDSPState();
}

void DSPPipeline::setSampleRate(double sampleRate) noexcept {
    if (std::isfinite(sampleRate) && sampleRate > 8000.0) {
        sampleRate_.store(sampleRate, std::memory_order_relaxed);
        compressor_.setSampleRate(sampleRate);
        eq_.setSampleRate(sampleRate);
        limiter_.setSampleRate(sampleRate);
        pitchShifter_.setSampleRate(sampleRate);
        bassMonoDirty_.store(true, std::memory_order_release);
    }
}

void DSPPipeline::resetDSPState() noexcept {
    compressor_.reset();
    eq_.reset();
    limiter_.reset();
    pitchShifter_.reset();
    smoothedReplayGainLin_ = replayGainLin_.load(std::memory_order_relaxed);
    smoothedOutputGainLin_ = compressorOutputGainLin_.load(std::memory_order_relaxed);
    smoothedPostEqGainLin_ = postEqOutputGainLin_.load(std::memory_order_relaxed);
    smoothedStereoWidth_ = stereoWidth_.load(std::memory_order_relaxed);
    smoothedBalL_ = balanceGainL_.load(std::memory_order_relaxed);
    smoothedBalR_ = balanceGainR_.load(std::memory_order_relaxed);
    smoothedBypassWet_ = globalBypass_.load(std::memory_order_relaxed) ? 0.0f : 1.0f;
    bmZ1_ = 0.0f;
    bmZ2_ = 0.0f;
    cfDelayL_.fill(0.0f);
    cfDelayR_.fill(0.0f);
    cfWriteIdx_ = 0;
    cfLpfStateL_ = 0.0f;
    cfLpfStateR_ = 0.0f;
    matchedDryGain_ = 1.0f;
    smoothedMatchedDryGain_ = 1.0f;
    fadeInSamplesRemaining_ = 64;
    compParamsDirty_.store(true, std::memory_order_release);
    eqDirty_.store(true, std::memory_order_release);
    bassMonoDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::requestReset() noexcept {
    pendingReset_.store(true, std::memory_order_release);
}

void DSPPipeline::requestAntiClickFade() noexcept {
    pendingFade_.store(true, std::memory_order_release);
}

void DSPPipeline::setGlobalBypass(bool bypass) noexcept {
    globalBypass_.store(bypass, std::memory_order_relaxed);
}

void DSPPipeline::setReplayGainDb(float gainDb) noexcept {
    const float safe = std::isfinite(gainDb) ? gainDb : 0.0f;
    float clamped = std::clamp(safe, -24.0f, 24.0f);
    if (std::fabs(clamped) < 0.01f) {
        clamped = 0.0f;
    }
    replayGainDb_.store(clamped, std::memory_order_relaxed);
    replayGainLin_.store(clamped == 0.0f ? 1.0f : std::pow(10.0f, clamped * 0.05f), std::memory_order_relaxed);
}

void DSPPipeline::setCompressorBypass(bool bypass) noexcept {
    compressorBypass_.store(bypass, std::memory_order_relaxed);
}

void DSPPipeline::setCompressorPreset(CompressorPreset preset) noexcept {
    compressorPreset_.store(static_cast<int>(preset), std::memory_order_relaxed);
    compUseCustom_.store(false, std::memory_order_relaxed);
    compCustomMakeup_.store(false, std::memory_order_relaxed);
    compParamsDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setCompressorParams(float thresholdDb, float ratio, float attackMs, float releaseMs, float mix) noexcept {
    const float safeThresh = std::isfinite(thresholdDb) ? thresholdDb : -20.0f;
    const float safeRatio = std::isfinite(ratio) ? ratio : 2.0f;
    const float safeAttack = std::isfinite(attackMs) ? attackMs : 50.0f;
    const float safeRelease = std::isfinite(releaseMs) ? releaseMs : 80.0f;
    const float safeMix = std::isfinite(mix) ? mix : 0.5f;

    compThresholdDb_.store(std::clamp(safeThresh, -40.0f, 0.0f), std::memory_order_relaxed);
    compRatio_.store(std::clamp(safeRatio, 1.0f, 20.0f), std::memory_order_relaxed);
    compAttackMs_.store(std::clamp(safeAttack, 1.0f, 100.0f), std::memory_order_relaxed);
    compReleaseMs_.store(std::clamp(safeRelease, 10.0f, 500.0f), std::memory_order_relaxed);
    compMix_.store(std::clamp(safeMix, 0.0f, 1.0f), std::memory_order_relaxed);
    compUseCustom_.store(true, std::memory_order_relaxed);
    compParamsDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setCompressorMakeupDb(float makeupDb) noexcept {
    const float safe = std::isfinite(makeupDb) ? makeupDb : 0.0f;
    compMakeupDb_.store(std::clamp(safe, -12.0f, 24.0f), std::memory_order_relaxed);
    compCustomMakeup_.store(true, std::memory_order_relaxed);
    compParamsDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setCompressorSidechainHpfHz(float hz) noexcept {
    const float safe = std::isfinite(hz) ? hz : 160.0f;
    compSidechainHpfHz_.store(std::clamp(safe, 20.0f, 500.0f), std::memory_order_relaxed);
    compParamsDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setCompressorOutputGainDb(float gainDb) noexcept {
    const float safe = std::isfinite(gainDb) ? gainDb : 0.0f;
    const float clamped = std::clamp(safe, -18.0f, 12.0f);
    compressorOutputGainDb_.store(clamped, std::memory_order_relaxed);
    compressorOutputGainLin_.store(std::pow(10.0f, clamped * 0.05f), std::memory_order_relaxed);
}

void DSPPipeline::setPostEqOutputGainDb(float gainDb) noexcept {
    const float safe = std::isfinite(gainDb) ? gainDb : 0.0f;
    const float clamped = std::clamp(safe, -18.0f, 12.0f);
    postEqOutputGainDb_.store(clamped, std::memory_order_relaxed);
    postEqOutputGainLin_.store(std::pow(10.0f, clamped * 0.05f), std::memory_order_relaxed);
}

void DSPPipeline::setEQBypass(bool bypass) noexcept {
    eqBypass_.store(bypass, std::memory_order_relaxed);
    eqDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setEQBandGain(size_t bandIndex, float gainDb) noexcept {
    if (bandIndex < BiquadEQ::kNumBands) {
        const float safe = std::isfinite(gainDb) ? gainDb : 0.0f;
        eqBandGains_[bandIndex].store(std::clamp(safe, -12.0f, 12.0f), std::memory_order_relaxed);
        eqDirty_.store(true, std::memory_order_release);
    }
}

float DSPPipeline::eqBandGain(size_t bandIndex) const noexcept {
    if (bandIndex < BiquadEQ::kNumBands) {
        return eqBandGains_[bandIndex].load(std::memory_order_relaxed);
    }
    return 0.0f;
}

void DSPPipeline::setLimiterEnabled(bool enabled) noexcept {
    limiterEnabled_.store(enabled, std::memory_order_relaxed);
}

void DSPPipeline::setStereoWidth(float width) noexcept {
    const float safe = std::isfinite(width) ? width : 1.0f;
    float clamped = std::clamp(safe, 0.0f, 2.0f);
    if (std::fabs(clamped - 1.0f) < 0.005f) {
        clamped = 1.0f;
    }
    stereoWidth_.store(clamped, std::memory_order_relaxed);
}

void DSPPipeline::setBassMonoHz(float hz) noexcept {
    const float safe = std::isfinite(hz) ? hz : 0.0f;
    const float clamped = (safe < 20.0f) ? 0.0f : std::clamp(safe, 60.0f, 200.0f);
    bassMonoHz_.store(clamped, std::memory_order_relaxed);
    bassMonoDirty_.store(true, std::memory_order_release);
}

void DSPPipeline::setBalanceDb(float db) noexcept {
    const float safe = std::isfinite(db) ? db : 0.0f;
    float clamped = std::clamp(safe, -6.0f, 6.0f);
    if (std::fabs(clamped) < 0.05f) {
        clamped = 0.0f;
    }
    balanceDb_.store(clamped, std::memory_order_relaxed);
    // Attenuation-only balance: < 0 attenuates Right, > 0 attenuates Left.
    const float gainL = (clamped > 0.0f) ? std::pow(10.0f, -clamped * 0.05f) : 1.0f;
    const float gainR = (clamped < 0.0f) ? std::pow(10.0f, clamped * 0.05f) : 1.0f;
    balanceGainL_.store(gainL, std::memory_order_relaxed);
    balanceGainR_.store(gainR, std::memory_order_relaxed);
}

void DSPPipeline::setCrossfeedLevel(float level) noexcept {
    const float safe = std::isfinite(level) ? level : 0.0f;
    float clamped = std::clamp(safe, 0.0f, 1.0f);
    if (clamped < 0.005f) {
        clamped = 0.0f;
    }
    crossfeedLevel_.store(clamped, std::memory_order_relaxed);
}

void DSPPipeline::setAutoGainMatch(bool enabled) noexcept {
    autoGainMatch_.store(enabled, std::memory_order_relaxed);
    if (!enabled) {
        matchedDryGain_ = 1.0f;
    }
}

void DSPPipeline::setPitchSemitones(float semitones) noexcept {
    const float safe = std::isfinite(semitones) ? semitones : 0.0f;
    float clamped = std::clamp(safe, PitchShifter::kMinSemitones, PitchShifter::kMaxSemitones);
    if (std::fabs(clamped) < 0.01f) {
        clamped = 0.0f;
    }
    pitchSemitones_.store(clamped, std::memory_order_relaxed);
}

bool DSPPipeline::isZeroCpuBypass() const noexcept {
    if (globalBypass_.load(std::memory_order_relaxed)) {
        return true;
    }
    if (!compressorBypass_.load(std::memory_order_relaxed)) {
        return false;
    }
    if (limiterEnabled_.load(std::memory_order_relaxed)) {
        return false;
    }
    if (std::fabs(stereoWidth_.load(std::memory_order_relaxed) - 1.0f) >= 0.005f) {
        return false;
    }
    if (bassMonoHz_.load(std::memory_order_relaxed) >= 20.0f) {
        return false;
    }
    if (std::fabs(balanceDb_.load(std::memory_order_relaxed)) >= 0.05f) {
        return false;
    }
    if (crossfeedLevel_.load(std::memory_order_relaxed) >= 0.005f) {
        return false;
    }
    if (std::fabs(pitchSemitones_.load(std::memory_order_relaxed)) >= 0.01f) {
        return false;
    }
    if (std::fabs(replayGainDb_.load(std::memory_order_relaxed)) >= 0.01f) {
        return false;
    }
    if (std::fabs(postEqOutputGainDb_.load(std::memory_order_relaxed)) >= 0.01f) {
        return false;
    }
    if (!eqBypass_.load(std::memory_order_relaxed)) {
        for (size_t i = 0; i < BiquadEQ::kNumBands; ++i) {
            if (std::fabs(eqBandGains_[i].load(std::memory_order_relaxed)) >= 0.05f) {
                return false;
            }
        }
    }
    return true;
}

bool DSPPipeline::isSettledZeroCpuBypass() const noexcept {
    return isZeroCpuBypass()
        && fadeInSamplesRemaining_ == 0
        && pitchShifter_.isBypassed()
        && std::fabs(smoothedReplayGainLin_ - 1.0f) <= 1e-4f
        && std::fabs(smoothedPostEqGainLin_ - 1.0f) <= 1e-4f
        && std::fabs(smoothedStereoWidth_ - 1.0f) <= 1e-4f
        && std::fabs(smoothedBalL_ - 1.0f) <= 1e-4f
        && std::fabs(smoothedBalR_ - 1.0f) <= 1e-4f;
}

float DSPPipeline::bypassSmoothStep() const noexcept {
    const double sr = std::max(8000.0, sampleRate_.load(std::memory_order_relaxed));
    // ~5 ms linear crossfade ramp for click-free A/B bypass toggle.
    return 1.0f / static_cast<float>(std::max(64.0, sr * 0.005));
}

void DSPPipeline::consumePendingFlagsRT() noexcept {
    if (pendingReset_.exchange(false, std::memory_order_acquire)) {
        resetDSPState();
    } else if (pendingFade_.exchange(false, std::memory_order_acquire)) {
        fadeInSamplesRemaining_ = 64;
    }
}

void DSPPipeline::sanitizeInputRT(float* interleaved, size_t frames) noexcept {
    const size_t total = frames * RingBuffer::kChannels;
    for (size_t i = 0; i < total; ++i) {
        interleaved[i] = sanitizeFloat(interleaved[i]);
    }
}

void DSPPipeline::syncEQParamsRT() noexcept {
    if (eqDirty_.exchange(false, std::memory_order_acquire)) {
        eq_.setBypass(eqBypass_.load(std::memory_order_relaxed));
        std::array<float, BiquadEQ::kNumBands> gains{};
        for (size_t i = 0; i < BiquadEQ::kNumBands; ++i) {
            gains[i] = eqBandGains_[i].load(std::memory_order_relaxed);
        }
        eq_.setAllBandGains(gains);
    }
}

void DSPPipeline::applyPreampAndFadeRT(float* interleaved, size_t frames) noexcept {
    if (fadeInSamplesRemaining_ > 0 && frames > 0) {
        const size_t fadeTotal = 64;
        for (size_t i = 0; i < frames && fadeInSamplesRemaining_ > 0; ++i) {
            const float alpha = static_cast<float>(fadeTotal - fadeInSamplesRemaining_ + 1) / static_cast<float>(fadeTotal);
            interleaved[i * 2] *= alpha;
            interleaved[i * 2 + 1] *= alpha;
            --fadeInSamplesRemaining_;
        }
    }

    const float targetRgLin = replayGainLin_.load(std::memory_order_relaxed);
    if (frames > 0 && (std::fabs(targetRgLin - smoothedReplayGainLin_) > 1e-4f || std::fabs(targetRgLin - 1.0f) > 1e-4f)) {
        constexpr float kSmooth = 0.005f;
        for (size_t i = 0; i < frames; ++i) {
            smoothToward(smoothedReplayGainLin_, targetRgLin, kSmooth);
            interleaved[i * 2] *= smoothedReplayGainLin_;
            interleaved[i * 2 + 1] *= smoothedReplayGainLin_;
        }
    }
}

size_t DSPPipeline::renderPreCompressor(float* interleavedOut, size_t frames) noexcept {
    if (!interleavedOut || frames == 0) {
        return 0;
    }

    const size_t produced = ring_.read(interleavedOut, frames);
    if (produced < frames) {
        std::memset(interleavedOut + produced * RingBuffer::kChannels,
                    0,
                    (frames - produced) * RingBuffer::kChannels * sizeof(float));
    }

    if (produced > 0) {
        sanitizeInputRT(interleavedOut, produced);
        applyPreampAndFadeRT(interleavedOut, produced);
    }

    return produced;
}

void DSPPipeline::processBuiltInCompressor(float* interleaved, size_t frames) noexcept {
    if (compressorBypass_.load(std::memory_order_relaxed) || frames == 0) {
        return;
    }
    if (compParamsDirty_.exchange(false, std::memory_order_acquire)) {
        const auto preset = static_cast<CompressorPreset>(compressorPreset_.load(std::memory_order_relaxed));
        compressor_.setPreset(preset);
        if (compUseCustom_.load(std::memory_order_relaxed)) {
            compressor_.setThresholdDb(compThresholdDb_.load(std::memory_order_relaxed));
            compressor_.setRatio(compRatio_.load(std::memory_order_relaxed));
            compressor_.setAttackMs(compAttackMs_.load(std::memory_order_relaxed));
            compressor_.setReleaseMs(compReleaseMs_.load(std::memory_order_relaxed));
            compressor_.setMix(compMix_.load(std::memory_order_relaxed));
        }
        if (compCustomMakeup_.load(std::memory_order_relaxed)) {
            compressor_.setMakeupDb(compMakeupDb_.load(std::memory_order_relaxed));
        }
        compressor_.setSidechainHpfHz(compSidechainHpfHz_.load(std::memory_order_relaxed));
    }
    compressor_.process(interleaved, frames);
}

void DSPPipeline::processPostCompressor(float* interleaved, size_t frames) noexcept {
    if (frames == 0) {
        return;
    }

    if (!compressorBypass_.load(std::memory_order_relaxed)) {
        const float targetLin = compressorOutputGainLin_.load(std::memory_order_relaxed);
        if (std::fabs(targetLin - smoothedOutputGainLin_) > 1e-4f || std::fabs(targetLin - 1.0f) > 1e-4f) {
            constexpr float kSmooth = 0.005f;
            for (size_t i = 0; i < frames; ++i) {
                smoothToward(smoothedOutputGainLin_, targetLin, kSmooth);
                interleaved[i * 2] *= smoothedOutputGainLin_;
                interleaved[i * 2 + 1] *= smoothedOutputGainLin_;
            }
        }
    }

    syncEQParamsRT();
    eq_.process(interleaved, frames);

    pitchShifter_.setSemitones(pitchSemitones_.load(std::memory_order_relaxed));
    pitchShifter_.process(interleaved, frames);

    const float targetPostEqLin = postEqOutputGainLin_.load(std::memory_order_relaxed);
    if (std::fabs(targetPostEqLin - smoothedPostEqGainLin_) > 1e-4f || std::fabs(targetPostEqLin - 1.0f) > 1e-4f) {
        constexpr float kSmooth = 0.005f;
        for (size_t i = 0; i < frames; ++i) {
            smoothToward(smoothedPostEqGainLin_, targetPostEqLin, kSmooth);
            interleaved[i * 2] *= smoothedPostEqGainLin_;
            interleaved[i * 2 + 1] *= smoothedPostEqGainLin_;
        }
    }

    const float targetWidth = stereoWidth_.load(std::memory_order_relaxed);
    if (std::fabs(targetWidth - smoothedStereoWidth_) > 1e-4f || std::fabs(targetWidth - 1.0f) > 1e-4f) {
        constexpr float kSmooth = 0.005f;
        for (size_t i = 0; i < frames; ++i) {
            smoothToward(smoothedStereoWidth_, targetWidth, kSmooth);
            const float l = interleaved[i * 2];
            const float r = interleaved[i * 2 + 1];
            const float mid = 0.5f * (l + r);
            const float side = 0.5f * (l - r) * smoothedStereoWidth_;
            interleaved[i * 2] = mid + side;
            interleaved[i * 2 + 1] = mid - side;
        }
    }

    limiter_.setEnabled(limiterEnabled_.load(std::memory_order_relaxed));
    limiter_.process(interleaved, frames);

    // Mono Sub-Bass (2nd-order Butterworth HPF on Side channel only)
    const float bmHz = bassMonoHz_.load(std::memory_order_relaxed);
    if (bmHz >= 20.0f) {
        syncBassMonoCoeffsRT();
        const float b0 = bmB0_, b1 = bmB1_, b2 = bmB2_, a1 = bmA1_, a2 = bmA2_;
        float z1 = bmZ1_, z2 = bmZ2_;
        for (size_t i = 0; i < frames; ++i) {
            const float l = interleaved[i * 2];
            const float r = interleaved[i * 2 + 1];
            const float mid = 0.5f * (l + r);
            const float side = 0.5f * (l - r);
            const float sideOut = b0 * side + z1;
            z1 = b1 * side - a1 * sideOut + z2;
            z2 = b2 * side - a2 * sideOut;
            interleaved[i * 2] = mid + sideOut;
            interleaved[i * 2 + 1] = mid - sideOut;
        }
        if (!std::isfinite(z1) || std::fabs(z1) < 1e-20f) z1 = 0.0f;
        if (!std::isfinite(z2) || std::fabs(z2) < 1e-20f) z2 = 0.0f;
        bmZ1_ = z1;
        bmZ2_ = z2;
    }

    // Headphone Crossfeed (~0.25 ms delay + 1st-order ~700 Hz LPF opposite-channel blend)
    const float cf = crossfeedLevel_.load(std::memory_order_relaxed);
    if (cf >= 0.005f) {
        syncCrossfeedCoeffRT();
        const float mixAmt = cf * 0.30f;
        const float invNorm = 1.0f / (1.0f + mixAmt);
        const float lpfC = cfLpfCoeff_;
        const size_t dSamp = cfDelaySamples_;
        size_t wIdx = cfWriteIdx_;
        float lpfL = cfLpfStateL_;
        float lpfR = cfLpfStateR_;
        for (size_t i = 0; i < frames; ++i) {
            const float l = interleaved[i * 2];
            const float r = interleaved[i * 2 + 1];
            cfDelayL_[wIdx] = l;
            cfDelayR_[wIdx] = r;
            const size_t rIdx = (wIdx + kCrossfeedMaxDelay - dSamp) & (kCrossfeedMaxDelay - 1);
            lpfL += (cfDelayL_[rIdx] - lpfL) * lpfC;
            lpfR += (cfDelayR_[rIdx] - lpfR) * lpfC;
            interleaved[i * 2] = (l + mixAmt * lpfR) * invNorm;
            interleaved[i * 2 + 1] = (r + mixAmt * lpfL) * invNorm;
            wIdx = (wIdx + 1) & (kCrossfeedMaxDelay - 1);
        }
        if (!std::isfinite(lpfL) || std::fabs(lpfL) < 1e-20f) lpfL = 0.0f;
        if (!std::isfinite(lpfR) || std::fabs(lpfR) < 1e-20f) lpfR = 0.0f;
        cfWriteIdx_ = wIdx;
        cfLpfStateL_ = lpfL;
        cfLpfStateR_ = lpfR;
    }

    // L/R Balance (attenuation-only, smoothed)
    const float targetBalL = balanceGainL_.load(std::memory_order_relaxed);
    const float targetBalR = balanceGainR_.load(std::memory_order_relaxed);
    if (std::fabs(targetBalL - smoothedBalL_) > 1e-4f ||
        std::fabs(targetBalR - smoothedBalR_) > 1e-4f ||
        std::fabs(targetBalL - 1.0f) > 1e-4f ||
        std::fabs(targetBalR - 1.0f) > 1e-4f) {
        constexpr float kSmooth = 0.005f;
        for (size_t i = 0; i < frames; ++i) {
            smoothToward(smoothedBalL_, targetBalL, kSmooth);
            smoothToward(smoothedBalR_, targetBalR, kSmooth);
            interleaved[i * 2] *= smoothedBalL_;
            interleaved[i * 2 + 1] *= smoothedBalR_;
        }
    }
}

void DSPPipeline::syncBassMonoCoeffsRT() noexcept {
    if (!bassMonoDirty_.exchange(false, std::memory_order_acquire)) {
        return;
    }
    const float hz = bassMonoHz_.load(std::memory_order_relaxed);
    if (hz < 20.0f) {
        bmB0_ = 1.0f; bmB1_ = 0.0f; bmB2_ = 0.0f; bmA1_ = 0.0f; bmA2_ = 0.0f;
        bmZ1_ = 0.0f; bmZ2_ = 0.0f;
        return;
    }
    constexpr double kPi = 3.14159265358979323846;
    const double sr = std::max(8000.0, sampleRate_.load(std::memory_order_relaxed));
    const double f0 = std::min(static_cast<double>(hz), sr * 0.40);
    const double w0 = 2.0 * kPi * f0 / sr;
    const double cosw0 = std::cos(w0);
    const double sinw0 = std::sin(w0);
    const double alpha = sinw0 / (2.0 * 0.7071067811865476);
    const double invA0 = 1.0 / (1.0 + alpha);
    bmB0_ = static_cast<float>(((1.0 + cosw0) * 0.5) * invA0);
    bmB1_ = static_cast<float>((-(1.0 + cosw0)) * invA0);
    bmB2_ = bmB0_;
    bmA1_ = static_cast<float>((-2.0 * cosw0) * invA0);
    bmA2_ = static_cast<float>((1.0 - alpha) * invA0);
}

void DSPPipeline::syncCrossfeedCoeffRT() noexcept {
    const double sr = std::max(8000.0, sampleRate_.load(std::memory_order_relaxed));
    if (std::fabs(sr - cfCachedSampleRate_) > 1.0) {
        cfCachedSampleRate_ = sr;
        const size_t d = static_cast<size_t>(std::round(sr * 0.00025)); // ~0.25 ms ITD
        cfDelaySamples_ = std::clamp<size_t>(d, 1, kCrossfeedMaxDelay - 2);
        constexpr double kPi = 3.14159265358979323846;
        cfLpfCoeff_ = static_cast<float>(1.0 - std::exp(-2.0 * kPi * 700.0 / sr));
    }
}

void DSPPipeline::processBlockChunkRT(float* interleaved, size_t frames) noexcept {
    const float targetWet = globalBypass_.load(std::memory_order_relaxed) ? 0.0f : 1.0f;
    const bool gainMatch = autoGainMatch_.load(std::memory_order_relaxed);

    // Fast path: settled global bypass (true Zero-CPU Bypass unless Auto Gain Match is active)
    if (targetWet == 0.0f && smoothedBypassWet_ <= 1e-5f) {
        smoothedBypassWet_ = 0.0f;
        if (!pitchShifter_.isBypassed()) {
            pitchShifter_.setSemitones(0.0f);
            pitchShifter_.reset();
        }
        if (gainMatch && (std::fabs(matchedDryGain_ - 1.0f) > 0.01f || std::fabs(smoothedMatchedDryGain_ - 1.0f) > 0.01f)) {
            constexpr float kSmooth = 0.005f;
            for (size_t i = 0; i < frames; ++i) {
                smoothToward(smoothedMatchedDryGain_, matchedDryGain_, kSmooth);
                interleaved[i * 2] = std::clamp(interleaved[i * 2] * smoothedMatchedDryGain_, -0.98f, 0.98f);
                interleaved[i * 2 + 1] = std::clamp(interleaved[i * 2 + 1] * smoothedMatchedDryGain_, -0.98f, 0.98f);
            }
        }
        return;
    }

    const bool crossfading = (std::fabs(smoothedBypassWet_ - targetWet) > 1e-5f);
    if (crossfading) {
        std::memcpy(dryScratch_.data(), interleaved, frames * RingBuffer::kChannels * sizeof(float));
    }

    float drySumSq = 0.0f;
    const bool measureMatch = gainMatch && targetWet > 0.5f;
    if (measureMatch) {
        const size_t total = frames * RingBuffer::kChannels;
        for (size_t i = 0; i < total; ++i) {
            const float x = interleaved[i];
            drySumSq += x * x;
        }
    }

    if (!isSettledZeroCpuBypass()) {
        applyPreampAndFadeRT(interleaved, frames);
        processBuiltInCompressor(interleaved, frames);
        processPostCompressor(interleaved, frames);
    } else {
        syncEQParamsRT();
    }

    if (measureMatch && drySumSq > 1e-5f) {
        float wetSumSq = 0.0f;
        const size_t total = frames * RingBuffer::kChannels;
        for (size_t i = 0; i < total; ++i) {
            const float x = interleaved[i];
            wetSumSq += x * x;
        }
        if (wetSumSq > 1e-5f) {
            const float ratio = std::clamp(std::sqrt(wetSumSq / drySumSq), 0.25f, 4.0f);
            matchedDryGain_ += (ratio - matchedDryGain_) * 0.15f;
            smoothedMatchedDryGain_ = matchedDryGain_;
        }
    }

    if (crossfading) {
        const float step = bypassSmoothStep();
        const float dryGain = gainMatch ? matchedDryGain_ : 1.0f;
        for (size_t i = 0; i < frames; ++i) {
            if (smoothedBypassWet_ < targetWet) {
                smoothedBypassWet_ = std::min(targetWet, smoothedBypassWet_ + step);
            } else {
                smoothedBypassWet_ = std::max(targetWet, smoothedBypassWet_ - step);
            }
            const float w = smoothedBypassWet_;
            const float dryMix = 1.0f - w;
            const float dL = dryGain == 1.0f ? dryScratch_[i * 2] : std::clamp(dryScratch_[i * 2] * dryGain, -0.98f, 0.98f);
            const float dR = dryGain == 1.0f ? dryScratch_[i * 2 + 1] : std::clamp(dryScratch_[i * 2 + 1] * dryGain, -0.98f, 0.98f);
            interleaved[i * 2] = dL * dryMix + interleaved[i * 2] * w;
            interleaved[i * 2 + 1] = dR * dryMix + interleaved[i * 2 + 1] * w;
        }
    }
}

void DSPPipeline::processBlock(float* interleaved, size_t frames) noexcept {
    if (!interleaved || frames == 0) {
        return;
    }
    consumePendingFlagsRT();
    sanitizeInputRT(interleaved, frames);

    size_t offset = 0;
    while (offset < frames) {
        const size_t chunk = std::min(frames - offset, kMaxScratchFrames);
        processBlockChunkRT(interleaved + offset * RingBuffer::kChannels, chunk);
        offset += chunk;
    }
}

size_t DSPPipeline::processFull(float* interleavedOut, size_t frames) noexcept {
    if (!interleavedOut || frames == 0) {
        return 0;
    }
    consumePendingFlagsRT();

    const size_t produced = ring_.read(interleavedOut, frames);
    if (produced < frames) {
        std::memset(interleavedOut + produced * RingBuffer::kChannels,
                    0,
                    (frames - produced) * RingBuffer::kChannels * sizeof(float));
    }
    if (produced == 0) {
        return 0;
    }

    sanitizeInputRT(interleavedOut, produced);

    size_t offset = 0;
    while (offset < produced) {
        const size_t chunk = std::min(produced - offset, kMaxScratchFrames);
        processBlockChunkRT(interleavedOut + offset * RingBuffer::kChannels, chunk);
        offset += chunk;
    }
    return produced;
}

} // namespace pulsedsp
