#pragma once

#include "PulseDSP/BiquadEQ.hpp"
#include "PulseDSP/Compressor.hpp"
#include "PulseDSP/PeakLimiter.hpp"
#include "PulseDSP/PitchShifter.hpp"
#include "PulseDSP/RingBuffer.hpp"
#include <array>
#include <atomic>
#include <cstddef>

namespace pulsedsp {

/// Unified lock-free real-time DSP pipeline for system-wide Float32 stereo PCM:
/// RingBuffer (or in-place) -> Preamp -> [Compressor Slot]
///   -> Compressor Output Gain -> BiquadEQ -> Post-EQ Output Gain
///   -> Mid/Side Stereo Width -> PeakLimiter (-0.5 dB).
///
/// Features:
/// - Zero heap allocations, zero locks in real-time audio path.
/// - NaN/Inf/denormal sanitization.
/// - Click-free A/B global bypass crossfade (~5 ms) using a fixed stack/member buffer.
/// - Zero-CPU Bypass when bypassed or when all stages are flat/unity and settled.
class DSPPipeline {
public:
    static constexpr size_t kMaxScratchFrames = 1024;

    DSPPipeline() noexcept;

    RingBuffer& ringBuffer() noexcept { return ring_; }
    const RingBuffer& ringBuffer() const noexcept { return ring_; }

    void setSampleRate(double sampleRate) noexcept;
    double sampleRate() const noexcept { return sampleRate_.load(std::memory_order_relaxed); }

    /// Reset compressor, EQ, limiter, and fade state (call only when audio thread is quiescent).
    void resetDSPState() noexcept;

    /// Thread-safe: schedule a DSP state reset on the next real-time audio callback.
    void requestReset() noexcept;

    /// Thread-safe: schedule a 64-sample click-free fade-in on the next audio callback.
    void requestAntiClickFade() noexcept;

    // --- Thread-safe parameter setters (called from UI/control thread) ---

    void setGlobalBypass(bool bypass) noexcept;
    bool globalBypass() const noexcept { return globalBypass_.load(std::memory_order_relaxed); }

    /// Pre-compressor preamp adjustment in dB (e.g. AutoEq preamp or input trim).
    void setReplayGainDb(float gainDb) noexcept;
    float replayGainDb() const noexcept { return replayGainDb_.load(std::memory_order_relaxed); }

    void setCompressorBypass(bool bypass) noexcept;
    bool compressorBypass() const noexcept { return compressorBypass_.load(std::memory_order_relaxed); }

    void setCompressorPreset(CompressorPreset preset) noexcept;
    CompressorPreset compressorPreset() const noexcept {
        return static_cast<CompressorPreset>(compressorPreset_.load(std::memory_order_relaxed));
    }

    void setCompressorParams(float thresholdDb, float ratio, float attackMs, float releaseMs, float mix) noexcept;
    void setCompressorMakeupDb(float makeupDb) noexcept;
    void setCompressorSidechainHpfHz(float hz) noexcept;
    /// Peak gain reduction of built-in compressor from the last audio block in dB (<= 0.0f).
    float getCompressorGainReductionDb() const noexcept {
        return (globalBypass_.load(std::memory_order_relaxed) || compressorBypass_.load(std::memory_order_relaxed))
            ? 0.0f
            : compressor_.getGainReductionDb();
    }

    void setCompressorOutputGainDb(float gainDb) noexcept;
    float compressorOutputGainDb() const noexcept { return compressorOutputGainDb_.load(std::memory_order_relaxed); }

    void setPostEqOutputGainDb(float gainDb) noexcept;
    float postEqOutputGainDb() const noexcept { return postEqOutputGainDb_.load(std::memory_order_relaxed); }

    void setEQBypass(bool bypass) noexcept;
    bool eqBypass() const noexcept { return eqBypass_.load(std::memory_order_relaxed); }

    void setEQBandGain(size_t bandIndex, float gainDb) noexcept;
    float eqBandGain(size_t bandIndex) const noexcept;

    void setLimiterEnabled(bool enabled) noexcept;
    bool limiterEnabled() const noexcept { return limiterEnabled_.load(std::memory_order_relaxed); }

    /// Mid/Side stereo width coefficient: 0.0 = mono, 1.0 = unchanged (zero-CPU bypass), >1.0 = wider (clamped 0.0..2.0).
    void setStereoWidth(float width) noexcept;
    float stereoWidth() const noexcept { return stereoWidth_.load(std::memory_order_relaxed); }

    /// Mono Sub-Bass cutoff in Hz: 0 = off (zero-CPU bypass), 60..200 Hz = Side-channel Butterworth HPF.
    void setBassMonoHz(float hz) noexcept;
    float bassMonoHz() const noexcept { return bassMonoHz_.load(std::memory_order_relaxed); }

    /// Attenuation-only L/R balance in dB: < 0 attenuates Right, > 0 attenuates Left (clamped -6..+6 dB).
    void setBalanceDb(float db) noexcept;
    float balanceDb() const noexcept { return balanceDb_.load(std::memory_order_relaxed); }

    /// Headphone crossfeed amount: 0.0 = off (zero-CPU bypass), 1.0 = full gentle ~0.25 ms / ~700 Hz blend.
    void setCrossfeedLevel(float level) noexcept;
    float crossfeedLevel() const noexcept { return crossfeedLevel_.load(std::memory_order_relaxed); }

    /// A/B Auto Gain Match: when enabled, matches bypassed dry level to processed wet RMS level.
    void setAutoGainMatch(bool enabled) noexcept;
    bool autoGainMatch() const noexcept { return autoGainMatch_.load(std::memory_order_relaxed); }

    /// Real-time granular pitch shift in semitones (-12..+12; 0.0 = Zero-CPU bypass).
    void setPitchSemitones(float semitones) noexcept;
    float pitchSemitones() const noexcept { return pitchSemitones_.load(std::memory_order_relaxed); }

    /// Returns true when global bypass is enabled OR all DSP stages are effectively bypassed / unity.
    bool isZeroCpuBypass() const noexcept;

    // --- Real-time audio thread staged processing ---

    /// Stage 1: Pull directly from RingBuffer into interleavedOut with click-free fade-in and preamp.
    /// Zero-fills any unread tail on underrun.
    size_t renderPreCompressor(float* interleavedOut, size_t frames) noexcept;

    /// Stage 2: Run built-in C++ compressor if not bypassed.
    void processBuiltInCompressor(float* interleaved, size_t frames) noexcept;

    /// Stage 3: Apply compressor Output Level (-18..+12 dB), BiquadEQ, Post-EQ gain, Stereo Width, and PeakLimiter (-0.5 dB).
    void processPostCompressor(float* interleaved, size_t frames) noexcept;

    /// In-place processing of interleaved Float32 stereo frames (zero-alloc, click-free A/B bypass, Zero-CPU bypass).
    void processBlock(float* interleaved, size_t frames) noexcept;

    /// Pull from RingBuffer and run the complete pipeline (returns frames read from ring buffer).
    size_t processFull(float* interleavedOut, size_t frames) noexcept;

private:
    void consumePendingFlagsRT() noexcept;
    void syncEQParamsRT() noexcept;
    void syncBassMonoCoeffsRT() noexcept;
    void syncCrossfeedCoeffRT() noexcept;
    void applyPreampAndFadeRT(float* interleaved, size_t frames) noexcept;
    void sanitizeInputRT(float* interleaved, size_t frames) noexcept;
    void processBlockChunkRT(float* interleaved, size_t frames) noexcept;
    bool isSettledZeroCpuBypass() const noexcept;
    float bypassSmoothStep() const noexcept;

    RingBuffer ring_;
    Compressor compressor_;
    BiquadEQ eq_;
    PeakLimiter limiter_;
    PitchShifter pitchShifter_;

    std::atomic<double> sampleRate_{48000.0};
    std::atomic<bool> globalBypass_{false};
    std::atomic<bool> pendingReset_{false};
    std::atomic<bool> pendingFade_{false};

    std::atomic<float> replayGainDb_{0.0f};
    std::atomic<float> replayGainLin_{1.0f};

    std::atomic<bool> compressorBypass_{true};
    std::atomic<int> compressorPreset_{static_cast<int>(CompressorPreset::RoughRiderPunch)};
    std::atomic<bool> compUseCustom_{false};
    std::atomic<bool> compCustomMakeup_{false};
    std::atomic<bool> compParamsDirty_{false};
    std::atomic<float> compThresholdDb_{-20.0f};
    std::atomic<float> compRatio_{2.0f};
    std::atomic<float> compAttackMs_{50.0f};
    std::atomic<float> compReleaseMs_{80.0f};
    std::atomic<float> compMakeupDb_{4.0f};
    std::atomic<float> compSidechainHpfHz_{160.0f};
    std::atomic<float> compMix_{0.50f};
    std::atomic<float> compressorOutputGainDb_{0.0f};
    std::atomic<float> compressorOutputGainLin_{1.0f};
    std::atomic<float> postEqOutputGainDb_{0.0f};
    std::atomic<float> postEqOutputGainLin_{1.0f};

    std::atomic<bool> eqBypass_{false};
    std::array<std::atomic<float>, BiquadEQ::kNumBands> eqBandGains_{};
    std::atomic<bool> eqDirty_{false};

    std::atomic<bool> limiterEnabled_{false};
    std::atomic<float> stereoWidth_{1.0f};
    std::atomic<float> bassMonoHz_{0.0f};
    std::atomic<bool> bassMonoDirty_{true};
    std::atomic<float> balanceDb_{0.0f};
    std::atomic<float> balanceGainL_{1.0f};
    std::atomic<float> balanceGainR_{1.0f};
    std::atomic<float> crossfeedLevel_{0.0f};
    std::atomic<bool> autoGainMatch_{false};
    std::atomic<float> pitchSemitones_{0.0f};

    // Real-time smoothed parameters, anti-click fade-in & bypass crossfade state.
    float smoothedReplayGainLin_{1.0f};
    float smoothedOutputGainLin_{1.0f};
    float smoothedPostEqGainLin_{1.0f};
    float smoothedStereoWidth_{1.0f};
    float smoothedBalL_{1.0f};
    float smoothedBalR_{1.0f};
    float smoothedBypassWet_{1.0f};
    size_t fadeInSamplesRemaining_{0};

    // Mono Sub-Bass 2nd-order Butterworth HPF state (Side channel only)
    float bmB0_{1.0f}, bmB1_{0.0f}, bmB2_{0.0f}, bmA1_{0.0f}, bmA2_{0.0f};
    float bmZ1_{0.0f}, bmZ2_{0.0f};

    // Headphone crossfeed (~0.25 ms delay + 1st-order ~700 Hz LPF)
    static constexpr size_t kCrossfeedMaxDelay = 64;
    std::array<float, kCrossfeedMaxDelay> cfDelayL_{};
    std::array<float, kCrossfeedMaxDelay> cfDelayR_{};
    size_t cfWriteIdx_{0};
    size_t cfDelaySamples_{12};
    float cfLpfCoeff_{0.09f};
    float cfLpfStateL_{0.0f};
    float cfLpfStateR_{0.0f};
    double cfCachedSampleRate_{0.0};

    // A/B Auto Gain Match EMA state
    float matchedDryGain_{1.0f};
    float smoothedMatchedDryGain_{1.0f};

    // Pre-allocated dry scratch buffer for click-free A/B bypass crossfading (zero heap allocs).
    std::array<float, kMaxScratchFrames * 2> dryScratch_{};
};

} // namespace pulsedsp
