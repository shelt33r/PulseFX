#include "PulseDSP/PitchShifter.hpp"

#include "signalsmith-stretch/signalsmith-stretch.h"

#include <algorithm>
#include <cmath>
#include <new>

namespace pulsedsp {

namespace {
constexpr float kBypassEpsilon = 0.01f;
constexpr float kWetEpsilon = 1e-4f;
constexpr int kChannels = 2;
} // namespace

struct PitchShifter::Impl {
    signalsmith::stretch::SignalsmithStretch<float> stretch;
    double configuredSampleRate{0.0};
};

PitchShifter::PitchShifter() noexcept
    : impl_(new (std::nothrow) Impl()) {
    setSampleRate(48000.0);
    reset();
}

PitchShifter::~PitchShifter() noexcept {
    delete impl_;
    impl_ = nullptr;
}

void PitchShifter::setSampleRate(double sampleRate) noexcept {
    if (!std::isfinite(sampleRate) || sampleRate < 8000.0) {
        sampleRate = 48000.0;
    }
    sampleRate_ = std::min(sampleRate, 192000.0);
    smoothStep_ = 1.0f / static_cast<float>(std::max(64.0, sampleRate_ * 0.010));

    if (impl_ == nullptr) {
        return;
    }
    if (std::fabs(impl_->configuredSampleRate - sampleRate_) > 1.0) {
        impl_->configuredSampleRate = sampleRate_;
        // Mobile-optimized spectral preset with splitComputation=true to spread FFT CPU load evenly.
        impl_->stretch.presetCheaper(kChannels, static_cast<float>(sampleRate_), true);
        impl_->stretch.setTransposeSemitones(semitones_);
    }
}

void PitchShifter::setSemitones(float semitones) noexcept {
    const float safe = std::isfinite(semitones) ? semitones : 0.0f;
    float clamped = std::clamp(safe, kMinSemitones, kMaxSemitones);
    if (std::fabs(clamped) < kBypassEpsilon) {
        clamped = 0.0f;
    }
    if (clamped == semitones_) {
        return;
    }
    semitones_ = clamped;
    if (impl_ != nullptr) {
        impl_->stretch.setTransposeSemitones(clamped);
    }
}

void PitchShifter::reset() noexcept {
    if (impl_ != nullptr) {
        impl_->stretch.reset();
    }
    smoothedWet_ = (semitones_ == 0.0f) ? 0.0f : 1.0f;
}

bool PitchShifter::isBypassed() const noexcept {
    return semitones_ == 0.0f && smoothedWet_ <= kWetEpsilon;
}

void PitchShifter::process(float* interleaved, size_t frames) noexcept {
    if (interleaved == nullptr || frames == 0 || impl_ == nullptr) {
        return;
    }

    const float targetWet = (semitones_ == 0.0f) ? 0.0f : 1.0f;
    if (targetWet == 0.0f && smoothedWet_ <= kWetEpsilon) {
        smoothedWet_ = 0.0f;
        return;
    }

    const float step = smoothStep_;
    size_t offset = 0;
    while (offset < frames) {
        const size_t chunk = std::min(frames - offset, kMaxBlockFrames);
        float* ptr = interleaved + offset * kChannels;

        for (size_t i = 0; i < chunk; ++i) {
            inL_[i] = ptr[i * 2];
            inR_[i] = ptr[i * 2 + 1];
        }

        float* inPtrs[kChannels] = {inL_.data(), inR_.data()};
        float* outPtrs[kChannels] = {outL_.data(), outR_.data()};
        impl_->stretch.process(inPtrs, static_cast<int>(chunk), outPtrs, static_cast<int>(chunk));

        for (size_t i = 0; i < chunk; ++i) {
            if (smoothedWet_ < targetWet) {
                smoothedWet_ = std::min(targetWet, smoothedWet_ + step);
            } else if (smoothedWet_ > targetWet) {
                smoothedWet_ = std::max(targetWet, smoothedWet_ - step);
            }
            const float dryGain = 1.0f - smoothedWet_;
            ptr[i * 2] = inL_[i] * dryGain + outL_[i] * smoothedWet_;
            ptr[i * 2 + 1] = inR_[i] * dryGain + outR_[i] * smoothedWet_;
        }

        offset += chunk;
    }

    if (targetWet == 0.0f && smoothedWet_ <= kWetEpsilon) {
        smoothedWet_ = 0.0f;
        impl_->stretch.reset();
    }
}

} // namespace pulsedsp
