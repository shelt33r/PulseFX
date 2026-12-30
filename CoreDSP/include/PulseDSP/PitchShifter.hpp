#pragma once

#include <array>
#include <cstddef>

namespace signalsmith::stretch {
template <typename Sample, typename RandomEngine>
struct SignalsmithStretch;
} // namespace signalsmith::stretch

namespace pulsedsp {

/// High-fidelity stereo real-time pitch shifter powered by Signalsmith Stretch (MIT).
/// - Spectral / sub-band phase-coherent algorithm (no granular comb-filtering or chorus artifacts).
/// - Pre-allocated internal STFT/FFT buffers via presetCheaper(..., splitComputation=true) for smooth mobile CPU usage.
/// - Zero heap allocations in the real-time process() hot path.
/// - Strict Zero-CPU bypass when |semitones| < 0.01 and crossfade wet gain has settled to 0.
/// - Click-free ~10 ms dry/wet crossfade when toggling pitch on/off.
class PitchShifter {
public:
    static constexpr size_t kMaxBlockFrames = 1024;
    static constexpr float kMinSemitones = -12.0f;
    static constexpr float kMaxSemitones = 12.0f;

    PitchShifter() noexcept;
    ~PitchShifter() noexcept;

    PitchShifter(const PitchShifter&) = delete;
    PitchShifter& operator=(const PitchShifter&) = delete;

    void setSampleRate(double sampleRate) noexcept;
    void setSemitones(float semitones) noexcept;
    float semitones() const noexcept { return semitones_; }

    /// Clears internal STFT buffers and crossfade state.
    void reset() noexcept;

    /// Returns true when pitch shift is effectively zero and wet crossfade has settled.
    bool isBypassed() const noexcept;

    /// Process interleaved stereo Float32 frames in-place.
    void process(float* interleaved, size_t frames) noexcept;

private:
    struct Impl;
    Impl* impl_{nullptr};

    double sampleRate_{48000.0};
    float semitones_{0.0f};
    float smoothedWet_{0.0f};
    float smoothStep_{1.0f / 480.0f}; // ~10 ms enable/disable fade

    std::array<float, kMaxBlockFrames> inL_{};
    std::array<float, kMaxBlockFrames> inR_{};
    std::array<float, kMaxBlockFrames> outL_{};
    std::array<float, kMaxBlockFrames> outR_{};
};

} // namespace pulsedsp
