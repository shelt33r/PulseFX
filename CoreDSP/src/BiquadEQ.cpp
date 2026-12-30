#include "PulseDSP/BiquadEQ.hpp"
#include <algorithm>
#include <cmath>

namespace pulsedsp {

namespace {
constexpr double kPi = 3.14159265358979323846;
} // namespace

BiquadEQ::BiquadEQ() noexcept {
    gainsDb_.fill(0.0f);
    updateAllCoeffs();
}

void BiquadEQ::setSampleRate(double sampleRate) noexcept {
    if (std::isfinite(sampleRate) && sampleRate > 8000.0 && std::fabs(sampleRate - sampleRate_) > 1.0) {
        sampleRate_ = sampleRate;
        updateAllCoeffs();
        reset();
    }
}

void BiquadEQ::setBypass(bool bypass) noexcept {
    bypass_ = bypass;
}

void BiquadEQ::setBandGain(size_t bandIndex, float gainDb) noexcept {
    if (bandIndex >= kNumBands) {
        return;
    }
    const float safe = std::isfinite(gainDb) ? gainDb : 0.0f;
    const float clamped = std::clamp(safe, -12.0f, 12.0f);
    if (std::fabs(clamped - gainsDb_[bandIndex]) > 1e-4f) {
        gainsDb_[bandIndex] = clamped;
        updateBandCoeffs(bandIndex);
    }

    bool flat = true;
    for (float g : gainsDb_) {
        if (std::fabs(g) >= 0.05f) {
            flat = false;
            break;
        }
    }
    allFlat_ = flat;
}

void BiquadEQ::setAllBandGains(const std::array<float, kNumBands>& gainsDb) noexcept {
    bool flat = true;
    for (size_t i = 0; i < kNumBands; ++i) {
        const float safe = std::isfinite(gainsDb[i]) ? gainsDb[i] : 0.0f;
        const float clamped = std::clamp(safe, -12.0f, 12.0f);
        if (std::fabs(clamped - gainsDb_[i]) > 1e-4f) {
            gainsDb_[i] = clamped;
            updateBandCoeffs(i);
        }
        if (std::fabs(clamped) >= 0.05f) {
            flat = false;
        }
    }
    allFlat_ = flat;
}

bool BiquadEQ::isFlatOrBypassed() const noexcept {
    return bypass_ || allFlat_;
}

void BiquadEQ::reset() noexcept {
    for (auto& s : state_) {
        s = State{};
    }
}

void BiquadEQ::updateAllCoeffs() noexcept {
    for (size_t i = 0; i < kNumBands; ++i) {
        updateBandCoeffs(i);
    }
}

void BiquadEQ::updateBandCoeffs(size_t bandIndex) noexcept {
    const float gainDb = gainsDb_[bandIndex];
    if (std::fabs(gainDb) < 0.05f) {
        coeffs_[bandIndex] = Coeffs{};
        state_[bandIndex] = State{};
        return;
    }

    const double fs = std::max(sampleRate_, 8000.0);
    const double f0 = std::min(static_cast<double>(kCenterFreqs[bandIndex]), fs * 0.45);
    const double A = std::pow(10.0, static_cast<double>(gainDb) / 40.0);
    const double w0 = 2.0 * kPi * f0 / fs;
    const double cosW0 = std::cos(w0);
    const double sinW0 = std::sin(w0);

    double b0 = 1.0, b1 = 0.0, b2 = 0.0;
    double a0 = 1.0, a1 = 0.0, a2 = 0.0;

    if (bandIndex == 0) {
        // Low-shelf for 32 Hz
        const double S = 0.85;
        const double alpha = sinW0 * 0.5 * std::sqrt((A + 1.0 / A) * (1.0 / S - 1.0) + 2.0);
        const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
        b0 = A * ((A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha);
        b1 = 2.0 * A * ((A - 1.0) - (A + 1.0) * cosW0);
        b2 = A * ((A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha);
        a0 = (A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha;
        a1 = -2.0 * ((A - 1.0) + (A + 1.0) * cosW0);
        a2 = (A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha;
    } else if (bandIndex == kNumBands - 1) {
        // High-shelf for 16 kHz
        const double S = 0.85;
        const double alpha = sinW0 * 0.5 * std::sqrt((A + 1.0 / A) * (1.0 / S - 1.0) + 2.0);
        const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
        b0 = A * ((A + 1.0) + (A - 1.0) * cosW0 + twoSqrtAAlpha);
        b1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * cosW0);
        b2 = A * ((A + 1.0) + (A - 1.0) * cosW0 - twoSqrtAAlpha);
        a0 = (A + 1.0) - (A - 1.0) * cosW0 + twoSqrtAAlpha;
        a1 = 2.0 * ((A - 1.0) - (A + 1.0) * cosW0);
        a2 = (A + 1.0) - (A - 1.0) * cosW0 - twoSqrtAAlpha;
    } else {
        // Peaking EQ (Q = 1.414)
        constexpr double Q = 1.41421356237;
        const double alpha = sinW0 / (2.0 * Q);
        b0 = 1.0 + alpha * A;
        b1 = -2.0 * cosW0;
        b2 = 1.0 - alpha * A;
        a0 = 1.0 + alpha / A;
        a1 = -2.0 * cosW0;
        a2 = 1.0 - alpha / A;
    }

    const double invA0 = 1.0 / a0;
    coeffs_[bandIndex].b0 = static_cast<float>(b0 * invA0);
    coeffs_[bandIndex].b1 = static_cast<float>(b1 * invA0);
    coeffs_[bandIndex].b2 = static_cast<float>(b2 * invA0);
    coeffs_[bandIndex].a1 = static_cast<float>(a1 * invA0);
    coeffs_[bandIndex].a2 = static_cast<float>(a2 * invA0);
}

void BiquadEQ::process(float* interleaved, size_t frames) noexcept {
    if (isFlatOrBypassed() || frames == 0) {
        return;
    }

    for (size_t b = 0; b < kNumBands; ++b) {
        if (std::fabs(gainsDb_[b]) < 0.05f) {
            continue;
        }

        const float b0 = coeffs_[b].b0;
        const float b1 = coeffs_[b].b1;
        const float b2 = coeffs_[b].b2;
        const float a1 = coeffs_[b].a1;
        const float a2 = coeffs_[b].a2;
        State& s = state_[b];
        float z1L = s.z1L;
        float z2L = s.z2L;
        float z1R = s.z1R;
        float z2R = s.z2R;

        for (size_t i = 0; i < frames; ++i) {
            const float xL = interleaved[i * 2];
            const float xR = interleaved[i * 2 + 1];

            const float yL = b0 * xL + z1L;
            z1L = b1 * xL - a1 * yL + z2L;
            z2L = b2 * xL - a2 * yL;

            const float yR = b0 * xR + z1R;
            z1R = b1 * xR - a1 * yR + z2R;
            z2R = b2 * xR - a2 * yR;

            interleaved[i * 2] = yL;
            interleaved[i * 2 + 1] = yR;
        }

        // Avoid denormal state (very slow on many ARM cores) and non-finite poisoning.
        auto flush = [](float& v) {
            if (!std::isfinite(v) || std::fabs(v) < 1e-20f) {
                v = 0.0f;
            }
        };
        flush(z1L); flush(z2L); flush(z1R); flush(z2R);
        s.z1L = z1L;
        s.z2L = z2L;
        s.z1R = z1R;
        s.z2R = z2R;
    }
}

} // namespace pulsedsp
