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
    }
}

void DSPPipeline::resetDSPState() noexcept {
    compressor_.reset();
    eq_.reset();
    limiter_.reset();
    smoothedReplayGainLin_ = replayGainLin_.load(std::memory_order_relaxed);
    smoothedOutputGainLin_ = compressorOutputGainLin_.load(std::memory_order_relaxed);
    smoothedPostEqGainLin_ = postEqOutputGainLin_.load(std::memory_order_relaxed);
    smoothedStereoWidth_ = stereoWidth_.load(std::memory_order_relaxed);
    smoothedBypassWet_ = globalBypass_.load(std::memory_order_relaxed) ? 0.0f : 1.0f;
    fadeInSamplesRemaining_ = 64;
    compParamsDirty_.store(true, std::memory_order_release);
    eqDirty_.store(true, std::memory_order_release);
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
        && std::fabs(smoothedReplayGainLin_ - 1.0f) <= 1e-4f
        && std::fabs(smoothedPostEqGainLin_ - 1.0f) <= 1e-4f
        && std::fabs(smoothedStereoWidth_ - 1.0f) <= 1e-4f;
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
}

void DSPPipeline::processBlockChunkRT(float* interleaved, size_t frames) noexcept {
    const float targetWet = globalBypass_.load(std::memory_order_relaxed) ? 0.0f : 1.0f;

    // Fast path: settled global bypass (true Zero-CPU Bypass)
    if (targetWet == 0.0f && smoothedBypassWet_ <= 1e-5f) {
        smoothedBypassWet_ = 0.0f;
        return;
    }

    const bool crossfading = (std::fabs(smoothedBypassWet_ - targetWet) > 1e-5f);
    if (crossfading) {
        std::memcpy(dryScratch_.data(), interleaved, frames * RingBuffer::kChannels * sizeof(float));
    }

    if (!isSettledZeroCpuBypass()) {
        applyPreampAndFadeRT(interleaved, frames);
        processBuiltInCompressor(interleaved, frames);
        processPostCompressor(interleaved, frames);
    } else {
        syncEQParamsRT();
    }

    if (crossfading) {
        const float step = bypassSmoothStep();
        for (size_t i = 0; i < frames; ++i) {
            if (smoothedBypassWet_ < targetWet) {
                smoothedBypassWet_ = std::min(targetWet, smoothedBypassWet_ + step);
            } else {
                smoothedBypassWet_ = std::max(targetWet, smoothedBypassWet_ - step);
            }
            const float w = smoothedBypassWet_;
            const float dryMix = 1.0f - w;
            interleaved[i * 2] = dryScratch_[i * 2] * dryMix + interleaved[i * 2] * w;
            interleaved[i * 2 + 1] = dryScratch_[i * 2 + 1] * dryMix + interleaved[i * 2 + 1] * w;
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
