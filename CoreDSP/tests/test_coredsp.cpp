#include "PulseDSP/AudioFlingerEffectABI.h"
#include "PulseDSP/BiquadEQ.hpp"
#include "PulseDSP/Compressor.hpp"
#include "PulseDSP/DSPPipeline.hpp"
#include "PulseDSP/LoudnessMeter.hpp"
#include "PulseDSP/PeakLimiter.hpp"
#include "PulseDSP/PulseDSP_CAPI.h"
#include "PulseDSP/RingBuffer.hpp"

#include <algorithm>
#include <cassert>
#include <cerrno>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <limits>
#include <memory>
#include <vector>

namespace {
constexpr double kPi = 3.14159265358979323846;

double computeRmsDb(const std::vector<float>& interleaved, size_t startFrame, size_t endFrame) {
    double sumSq = 0.0;
    const size_t count = endFrame - startFrame;
    for (size_t i = startFrame; i < endFrame; ++i) {
        const double l = interleaved[i * 2];
        const double r = interleaved[i * 2 + 1];
        sumSq += 0.5 * (l * l + r * r);
    }
    const double rms = std::sqrt(sumSq / static_cast<double>(count));
    return 20.0 * std::log10(std::max(rms, 1e-12));
}

void fillSine(std::vector<float>& buf, double freqHz, double amp, double sampleRate) {
    const size_t frames = buf.size() / 2;
    for (size_t i = 0; i < frames; ++i) {
        const float v = static_cast<float>(amp * std::sin(2.0 * kPi * freqHz * static_cast<double>(i) / sampleRate));
        buf[i * 2] = v;
        buf[i * 2 + 1] = v;
    }
}

void testRingBuffer() {
    auto rbPtr = std::make_unique<pulsedsp::RingBuffer>();
    pulsedsp::RingBuffer& rb = *rbPtr;
    assert(rb.availableRead() == 0);
    assert(rb.availableWrite() == pulsedsp::RingBuffer::kCapacityFrames);

    std::vector<float> in(1000 * 2);
    std::vector<float> out(600 * 2);
    uint64_t writeCounter = 0;
    uint64_t readCounter = 0;

    for (int iter = 0; iter < 400; ++iter) {
        for (size_t i = 0; i < 1000; ++i) {
            in[i * 2] = static_cast<float>(writeCounter + i);
            in[i * 2 + 1] = -static_cast<float>(writeCounter + i);
        }
        const size_t w = rb.write(in.data(), 1000);
        assert(w == 1000);
        writeCounter += 1000;

        const size_t r = rb.read(out.data(), 600);
        assert(r == 600);
        for (size_t i = 0; i < 600; ++i) {
            assert(std::fabs(out[i * 2] - static_cast<float>(readCounter + i)) < 1e-5f);
            assert(std::fabs(out[i * 2 + 1] + static_cast<float>(readCounter + i)) < 1e-5f);
        }
        readCounter += 600;
    }
    rb.clear();
    assert(rb.availableRead() == 0);
}

void testBiquadEQFrequencyResponse() {
    constexpr double kSr = 48000.0;
    constexpr size_t kFrames = 16384;
    constexpr size_t kSettle = 8192;

    pulsedsp::BiquadEQ eq;
    eq.setSampleRate(kSr);
    assert(eq.isFlatOrBypassed());

    // Flat & bypass identity
    std::vector<float> flatBuf(1024 * 2, 0.25f);
    std::vector<float> flatOrig = flatBuf;
    eq.process(flatBuf.data(), 1024);
    assert(flatBuf == flatOrig);

    // Measure every ISO band at +6 dB boost and -6 dB cut
    for (size_t band = 0; band < pulsedsp::BiquadEQ::kNumBands; ++band) {
        const double fc = static_cast<double>(pulsedsp::BiquadEQ::kCenterFreqs[band]);
        std::vector<float> src(kFrames * 2);
        fillSine(src, fc, 0.25, kSr);
        const double inDb = computeRmsDb(src, kSettle, kFrames);

        // +6 dB boost
        eq.reset();
        std::array<float, pulsedsp::BiquadEQ::kNumBands> gains{};
        gains[band] = 6.0f;
        eq.setAllBandGains(gains);
        assert(!eq.isFlatOrBypassed());

        std::vector<float> boostBuf = src;
        eq.process(boostBuf.data(), kFrames);
        const double boostDelta = computeRmsDb(boostBuf, kSettle, kFrames) - inDb;

        // -6 dB cut
        eq.reset();
        gains[band] = -6.0f;
        eq.setAllBandGains(gains);
        std::vector<float> cutBuf = src;
        eq.process(cutBuf.data(), kFrames);
        const double cutDelta = computeRmsDb(cutBuf, kSettle, kFrames) - inDb;

        // Shelves (32 Hz, 16 kHz) sit at the transition corner (~+3 dB / -3 dB at fc);
        // peaking bands (64..8k Hz) hit ~+6 dB / -6 dB at fc.
        if (band == 0 || band == pulsedsp::BiquadEQ::kNumBands - 1) {
            assert(boostDelta > 2.0 && boostDelta < 6.5);
            assert(cutDelta < -2.0 && cutDelta > -6.5);
        } else {
            assert(std::fabs(boostDelta - 6.0) < 0.75);
            assert(std::fabs(cutDelta - (-6.0)) < 0.75);
        }
        std::printf("  EQ band %2zu (%.0f Hz): boost %+.2f dB, cut %+.2f dB\n", band, fc, boostDelta, cutDelta);
    }

    // Bypass returns bit-exact signal
    eq.setBypass(true);
    assert(eq.isFlatOrBypassed());
    flatBuf = flatOrig;
    eq.process(flatBuf.data(), 1024);
    assert(flatBuf == flatOrig);
}

void testCompressorBallisticsAndGrMeter() {
    constexpr double kSr = 48000.0;
    pulsedsp::Compressor comp;
    comp.setSampleRate(kSr);
    comp.setThresholdDb(-20.0f);
    comp.setRatio(8.0f);
    comp.setMakeupDb(0.0f);
    comp.setSidechainHpfHz(20.0f);
    comp.setMix(1.0f);

    // 1) Mix == 0 -> bit-exact dry output & GR == 0 dB
    std::vector<float> src(4096 * 2);
    fillSine(src, 1000.0, 0.8, kSr);
    std::vector<float> mix0 = src;
    comp.setMix(0.0f);
    comp.process(mix0.data(), 4096);
    assert(mix0 == src);
    assert(comp.getGainReductionDb() == 0.0f);

    // 2) Fast vs slow attack: fast attack attenuates early transient more than slow attack
    comp.setMix(1.0f);
    comp.reset();
    comp.setAttackMs(1.0f);
    comp.setReleaseMs(100.0f);
    std::vector<float> fastOut = src;
    comp.process(fastOut.data(), 4096);
    const double fastTransientRms = computeRmsDb(fastOut, 0, 512);
    const float fastGr = comp.getGainReductionDb();
    assert(fastGr < -6.0f);

    comp.reset();
    comp.setAttackMs(80.0f);
    comp.setReleaseMs(100.0f);
    std::vector<float> slowOut = src;
    comp.process(slowOut.data(), 4096);
    const double slowTransientRms = computeRmsDb(slowOut, 0, 512);
    assert(fastTransientRms < slowTransientRms - 1.5);

    // 3) Release recovery: after loud burst, silence lets GR recover toward 0 dB
    std::vector<float> silence(24000 * 2, 0.0f); // 500 ms @ 48 kHz
    comp.setReleaseMs(20.0f);
    comp.process(silence.data(), 24000);
    const float recoveredGr = comp.getGainReductionDb();
    assert(recoveredGr > -0.5f);

    // 4) Sidechain HPF attenuates 50 Hz detector energy
    std::vector<float> bass(4096 * 2);
    fillSine(bass, 50.0, 0.8, kSr);
    comp.setThresholdDb(-28.0f);
    comp.setRatio(8.0f);
    comp.setAttackMs(2.0f);
    comp.setReleaseMs(40.0f);
    comp.reset();
    comp.setSidechainHpfHz(20.0f);
    std::vector<float> bassLow = bass;
    comp.process(bassLow.data(), 4096);
    const float grLowHpf = comp.getGainReductionDb();

    comp.reset();
    comp.setSidechainHpfHz(400.0f);
    std::vector<float> bassHigh = bass;
    comp.process(bassHigh.data(), 4096);
    const float grHighHpf = comp.getGainReductionDb();
    assert(grHighHpf > grLowHpf + 3.0f);
}

void testStereoWidth() {
    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    pulsedsp::DSPPipeline& pipe = *pipePtr;
    pipe.setSampleRate(48000.0);
    pipe.setCompressorBypass(true);
    pipe.setEQBypass(true);
    pipe.setLimiterEnabled(false);

    constexpr size_t kFrames = 4096;
    std::vector<float> src(kFrames * 2);
    for (size_t i = 0; i < kFrames; ++i) {
        src[i * 2] = 0.6f;     // L
        src[i * 2 + 1] = 0.2f; // R -> Mid = 0.4, Side = 0.2
    }

    // 1.00x bypass
    std::vector<float> out = src;
    pipe.setStereoWidth(1.0f);
    pipe.processBlock(out.data(), kFrames);
    for (size_t i = 128; i < kFrames; ++i) {
        assert(std::fabs(out[i * 2] - 0.6f) < 1e-5f);
        assert(std::fabs(out[i * 2 + 1] - 0.2f) < 1e-5f);
    }

    // 0.00x mono
    pipe.setStereoWidth(0.0f);
    pipe.resetDSPState();
    out = src;
    pipe.processBlock(out.data(), kFrames);
    for (size_t i = 128; i < kFrames; ++i) {
        assert(std::fabs(out[i * 2] - 0.4f) < 1e-4f);
        assert(std::fabs(out[i * 2 + 1] - 0.4f) < 1e-4f);
    }

    // 2.00x wide (Side = 0.4 -> L = 0.8, R = 0.0)
    pipe.setStereoWidth(2.0f);
    pipe.resetDSPState();
    out = src;
    pipe.processBlock(out.data(), kFrames);
    for (size_t i = 128; i < kFrames; ++i) {
        assert(std::fabs(out[i * 2] - 0.8f) < 1e-4f);
        assert(std::fabs(out[i * 2 + 1] - 0.0f) < 1e-4f);
    }
}

void testPeakLimiter() {
    pulsedsp::PeakLimiter limiter;
    limiter.setSampleRate(48000.0);
    limiter.setEnabled(true);

    // +18 dB sine burst (amplitude ~8.0)
    std::vector<float> buf(4096 * 2);
    fillSine(buf, 1000.0, 8.0, 48000.0);
    limiter.process(buf.data(), 4096);

    for (float v : buf) {
        assert(std::isfinite(v));
        assert(std::fabs(v) <= pulsedsp::PeakLimiter::kCeilingLinear + 1e-6f);
    }
}

void testNaNInfAndDenormalSafety() {
    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    pulsedsp::DSPPipeline& pipe = *pipePtr;
    pipe.setSampleRate(48000.0);
    pipe.setCompressorBypass(false);
    pipe.setEQBypass(false);
    pipe.setEQBandGain(0, std::numeric_limits<float>::quiet_NaN());
    pipe.setEQBandGain(1, std::numeric_limits<float>::infinity());
    pipe.setEQBandGain(2, -std::numeric_limits<float>::infinity());
    pipe.setCompressorParams(
        std::numeric_limits<float>::quiet_NaN(),
        std::numeric_limits<float>::infinity(),
        -5.0f,
        9999.0f,
        std::numeric_limits<float>::quiet_NaN()
    );
    pipe.setStereoWidth(std::numeric_limits<float>::quiet_NaN());
    pipe.setReplayGainDb(std::numeric_limits<float>::infinity());
    pipe.setPostEqOutputGainDb(-std::numeric_limits<float>::infinity());
    pipe.setLimiterEnabled(true);

    // Now set active extreme valid EQ/Comp settings and inject NaN/Inf/subnormal samples
    pipe.setEQBandGain(3, 12.0f);
    pipe.setEQBandGain(6, -12.0f);
    pipe.setCompressorParams(-30.0f, 12.0f, 1.0f, 20.0f, 1.0f);

    std::vector<float> bad(1024 * 2, 1e-35f);
    bad[10] = std::numeric_limits<float>::quiet_NaN();
    bad[11] = std::numeric_limits<float>::infinity();
    bad[12] = -std::numeric_limits<float>::infinity();
    pipe.processBlock(bad.data(), 1024);

    for (float v : bad) {
        assert(std::isfinite(v));
        assert(std::fabs(v) <= pulsedsp::PeakLimiter::kCeilingLinear + 1e-5f);
    }

    // Pipeline must recover cleanly on subsequent valid sine audio
    std::vector<float> good(1024 * 2);
    fillSine(good, 440.0, 0.3, 48000.0);
    pipe.processBlock(good.data(), 1024);
    for (float v : good) {
        assert(std::isfinite(v));
    }
    assert(computeRmsDb(good, 256, 1024) > -40.0);
}

void testDeClickingBypassAndZeroCpu() {
    auto pipePtr = std::make_unique<pulsedsp::DSPPipeline>();
    pulsedsp::DSPPipeline& pipe = *pipePtr;
    pipe.setSampleRate(48000.0);
    assert(pipe.isZeroCpuBypass());

    // Activate heavy EQ + gain
    pipe.setEQBypass(false);
    pipe.setEQBandGain(5, 12.0f);
    pipe.setPostEqOutputGainDb(6.0f);
    pipe.setLimiterEnabled(true);
    assert(!pipe.isZeroCpuBypass());

    constexpr size_t kChunk = 256;
    std::vector<float> sine(kChunk * 2);
    fillSine(sine, 1000.0, 0.25, 48000.0);

    // Warm up wet path
    std::vector<float> block = sine;
    pipe.processBlock(block.data(), kChunk);
    const float lastWetSample = block.back();

    // Toggle global bypass ON mid-signal -> must crossfade smoothly (no instantaneous full step)
    pipe.setGlobalBypass(true);
    assert(pipe.isZeroCpuBypass());

    std::vector<float> fadeBlock = sine;
    pipe.processBlock(fadeBlock.data(), kChunk);
    for (float v : fadeBlock) {
        assert(std::isfinite(v));
    }
    const float firstFadeDelta = std::fabs(fadeBlock[0] - lastWetSample);
    assert(firstFadeDelta < 0.8f);

    // Wait for crossfade (~5 ms = 240 samples @ 48 kHz) to finish -> exact dry bypass
    std::vector<float> settledBlock = sine;
    pipe.processBlock(settledBlock.data(), kChunk);
    assert(settledBlock == sine);

    // C API smoke checks
    PulseDSPHandle h = pulse_dsp_create(48000.0);
    assert(pulse_dsp_is_zero_cpu_bypass(h) == 1);
    pulse_dsp_set_eq_band(h, 4, 6.0f);
    assert(pulse_dsp_is_zero_cpu_bypass(h) == 0);
    pulse_dsp_set_global_bypass(h, 1);
    assert(pulse_dsp_is_zero_cpu_bypass(h) == 1);
    pulse_dsp_request_fade(h);
    pulse_dsp_destroy(h);
}

void testLoudnessMeter() {
    constexpr double kSr = 48000.0;
    constexpr size_t kTwoSec = static_cast<size_t>(kSr * 2.0);
    std::vector<float> buf(kTwoSec * 2, 0.0f);

    pulsedsp::LoudnessMeter meter(kSr);
    meter.process(buf.data(), kTwoSec);
    assert(meter.integratedLufs() <= -70.0f);
    assert(meter.samplePeak() == 0.0f);

    const double amp23 = std::pow(10.0, -23.0 / 20.0);
    fillSine(buf, 1000.0, amp23, kSr);
    meter.reset();
    meter.process(buf.data(), kTwoSec);
    const float lufs23 = meter.integratedLufs();
    assert(std::fabs(lufs23 - (-23.0f)) <= 0.1f);
    assert(std::fabs(meter.samplePeak() - static_cast<float>(amp23)) <= 0.002f);

    const double amp33 = std::pow(10.0, -33.0 / 20.0);
    fillSine(buf, 1000.0, amp33, kSr);
    meter.reset();
    meter.process(buf.data(), kTwoSec);
    assert(std::fabs(meter.integratedLufs() - (-33.0f)) <= 0.1f);

    PulseLoudnessMeterHandle ch = pulse_loudness_create(kSr);
    pulse_loudness_process(ch, buf.data(), kTwoSec);
    assert(std::fabs(pulse_loudness_get_integrated_lufs(ch) - (-33.0f)) <= 0.1f);
    pulse_loudness_destroy(ch);
}

void testAudioFlingerEffect() {
    assert(AELI.tag == AUDIO_EFFECT_LIBRARY_TAG);
    assert(AELI.version == EFFECT_LIBRARY_API_VERSION);

    effect_descriptor_t desc{};
    assert(AELI.get_descriptor(&PULSEFX_EFFECT_UUID, &desc) == 0);
    assert(std::memcmp(&desc.type, &PULSEFX_EFFECT_TYPE_UUID, sizeof(effect_uuid_t)) == 0);
    assert(std::memcmp(&desc.uuid, &PULSEFX_EFFECT_UUID, sizeof(effect_uuid_t)) == 0);
    assert((desc.flags & EFFECT_FLAG_INSERT_LAST) == EFFECT_FLAG_INSERT_LAST);

    effect_handle_t handle = nullptr;
    assert(AELI.create_effect(&PULSEFX_EFFECT_UUID, 0, 0, &handle) == 0);
    assert(handle != nullptr && *handle != nullptr);

    auto sendCmd = [handle](uint32_t code, uint32_t cmdSize, void* cmdData, uint32_t* replySize, void* replyData) {
        return (*handle)->command(handle, code, cmdSize, cmdData, replySize, replyData);
    };

    int32_t reply = -1;
    uint32_t replySize = sizeof(reply);
    assert(sendCmd(EFFECT_CMD_INIT, 0, nullptr, &replySize, &reply) == 0);
    assert(reply == 0);

    auto setParamI32 = [&](int32_t paramId, int32_t value) {
        uint8_t buf[sizeof(effect_param_header_t) + sizeof(int32_t) + sizeof(int32_t)]{};
        effect_param_header_t hdr{0, sizeof(int32_t), sizeof(int32_t)};
        std::memcpy(buf, &hdr, sizeof(hdr));
        std::memcpy(buf + sizeof(hdr), &paramId, sizeof(paramId));
        std::memcpy(buf + sizeof(hdr) + sizeof(int32_t), &value, sizeof(value));
        int32_t st = -1;
        uint32_t rs = sizeof(st);
        assert(sendCmd(EFFECT_CMD_SET_PARAM, sizeof(buf), buf, &rs, &st) == 0);
        assert(st == 0);
    };

    auto setParamF32 = [&](int32_t paramId, float value) {
        uint8_t buf[sizeof(effect_param_header_t) + sizeof(int32_t) + sizeof(float)]{};
        effect_param_header_t hdr{0, sizeof(int32_t), sizeof(float)};
        std::memcpy(buf, &hdr, sizeof(hdr));
        std::memcpy(buf + sizeof(hdr), &paramId, sizeof(paramId));
        std::memcpy(buf + sizeof(hdr) + sizeof(int32_t), &value, sizeof(value));
        int32_t st = -1;
        uint32_t rs = sizeof(st);
        assert(sendCmd(EFFECT_CMD_SET_PARAM, sizeof(buf), buf, &rs, &st) == 0);
        assert(st == 0);
    };

    auto getParamF32 = [&](int32_t paramId) -> float {
        uint8_t req[sizeof(effect_param_header_t) + sizeof(int32_t)]{};
        effect_param_header_t hdr{0, sizeof(int32_t), 0};
        std::memcpy(req, &hdr, sizeof(hdr));
        std::memcpy(req + sizeof(hdr), &paramId, sizeof(paramId));
        uint8_t resp[sizeof(effect_param_header_t) + sizeof(int32_t) + sizeof(float)]{};
        uint32_t rs = sizeof(resp);
        assert(sendCmd(EFFECT_CMD_GET_PARAM, sizeof(req), req, &rs, resp) == 0);
        float out = 0.0f;
        std::memcpy(&out, resp + sizeof(effect_param_header_t) + sizeof(int32_t), sizeof(out));
        return out;
    };

    auto getParamI32 = [&](int32_t paramId) -> int32_t {
        uint8_t req[sizeof(effect_param_header_t) + sizeof(int32_t)]{};
        effect_param_header_t hdr{0, sizeof(int32_t), 0};
        std::memcpy(req, &hdr, sizeof(hdr));
        std::memcpy(req + sizeof(hdr), &paramId, sizeof(paramId));
        uint8_t resp[sizeof(effect_param_header_t) + sizeof(int32_t) + sizeof(int32_t)]{};
        uint32_t rs = sizeof(resp);
        assert(sendCmd(EFFECT_CMD_GET_PARAM, sizeof(req), req, &rs, resp) == 0);
        int32_t out = 0;
        std::memcpy(&out, resp + sizeof(effect_param_header_t) + sizeof(int32_t), sizeof(out));
        return out;
    };

    assert(getParamI32(PULSEFX_PARAM_GET_API_VERSION) == PULSEFX_EFFECT_API_VERSION);
    assert(getParamI32(PULSEFX_PARAM_GET_ZERO_CPU_BYPASS) == 1);
    assert(std::fabs(getParamF32(PULSEFX_PARAM_GET_SAMPLE_RATE) - 48000.0f) < 1.0f);

    // Float32 in-place & accumulate
    effect_config_t cfg{};
    cfg.inputCfg.samplingRate = 48000u;
    cfg.inputCfg.channels = AUDIO_CHANNEL_OUT_STEREO;
    cfg.inputCfg.format = AUDIO_FORMAT_PCM_FLOAT;
    cfg.inputCfg.accessMode = EFFECT_BUFFER_ACCESS_READ;
    cfg.outputCfg.samplingRate = 48000u;
    cfg.outputCfg.channels = AUDIO_CHANNEL_OUT_STEREO;
    cfg.outputCfg.format = AUDIO_FORMAT_PCM_FLOAT;
    cfg.outputCfg.accessMode = EFFECT_BUFFER_ACCESS_WRITE;
    replySize = sizeof(reply);
    assert(sendCmd(EFFECT_CMD_SET_CONFIG, sizeof(cfg), &cfg, &replySize, &reply) == 0);
    assert(reply == 0);

    // Disabled -> -ENODATA
    std::vector<float> fbuf(512 * 2);
    fillSine(fbuf, 1000.0, 0.5, 48000.0);
    audio_buffer_t inBuf{512, {fbuf.data()}};
    audio_buffer_t outBuf{512, {fbuf.data()}};
    assert((*handle)->process(handle, &inBuf, &outBuf) == -ENODATA);

    replySize = sizeof(reply);
    assert(sendCmd(EFFECT_CMD_ENABLE, 0, nullptr, &replySize, &reply) == 0);
    assert(getParamI32(PULSEFX_PARAM_GET_ENABLED) == 1);

    setParamI32(PULSEFX_PARAM_COMP_BYPASS, 0);
    setParamF32(PULSEFX_PARAM_STEREO_WIDTH, 1.3f);
    setParamI32(PULSEFX_PARAM_LIMITER_ENABLED, 1);
    setParamI32(PULSEFX_PARAM_EQ_BYPASS, 0);
    assert(getParamI32(PULSEFX_PARAM_GET_ZERO_CPU_BYPASS) == 0);

    assert((*handle)->process(handle, &inBuf, &outBuf) == 0);
    assert(getParamF32(PULSEFX_PARAM_GET_COMP_GR_DB) <= 0.0f);

    // Int16 out-of-place
    cfg.inputCfg.format = AUDIO_FORMAT_PCM_16_BIT;
    cfg.outputCfg.format = AUDIO_FORMAT_PCM_16_BIT;
    cfg.outputCfg.accessMode = EFFECT_BUFFER_ACCESS_WRITE;
    replySize = sizeof(reply);
    assert(sendCmd(EFFECT_CMD_SET_CONFIG, sizeof(cfg), &cfg, &replySize, &reply) == 0);
    std::vector<int16_t> s16in(512 * 2, 8000);
    std::vector<int16_t> s16out(512 * 2, 0);
    audio_buffer_t inS16{512, {s16in.data()}};
    audio_buffer_t outS16{512, {s16out.data()}};
    assert((*handle)->process(handle, &inS16, &outS16) == 0);

    replySize = sizeof(reply);
    assert(sendCmd(EFFECT_CMD_DISABLE, 0, nullptr, &replySize, &reply) == 0);
    assert(getParamI32(PULSEFX_PARAM_GET_ENABLED) == 0);
    assert(AELI.release_effect(handle) == 0);
}

} // namespace

int main() {
    testRingBuffer();
    testBiquadEQFrequencyResponse();
    testCompressorBallisticsAndGrMeter();
    testStereoWidth();
    testPeakLimiter();
    testNaNInfAndDenormalSafety();
    testDeClickingBypassAndZeroCpu();
    testLoudnessMeter();
    testAudioFlingerEffect();
    std::printf("All PulseFX CoreDSP unit tests passed.\n");
    return 0;
}
