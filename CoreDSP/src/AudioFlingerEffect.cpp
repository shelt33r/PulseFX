#include "PulseDSP/AudioFlingerEffectABI.h"
#include "PulseDSP/BiquadEQ.hpp"
#include "PulseDSP/Compressor.hpp"
#include "PulseDSP/DSPPipeline.hpp"

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <new>

namespace {

constexpr size_t kChunkFrames = 256;
constexpr size_t kChannels = 2;
constexpr float kInt16ToFloat = 1.0f / 32768.0f;
constexpr float kFloatToInt16 = 32767.0f;

inline bool uuidEquals(const effect_uuid_t* a, const effect_uuid_t* b) noexcept {
    if (a == nullptr || b == nullptr) return false;
    return std::memcmp(a, b, sizeof(effect_uuid_t)) == 0;
}

inline int16_t floatToS16(float x) noexcept {
    if (!std::isfinite(x)) return 0;
    const float clamped = std::clamp(x, -1.0f, 1.0f);
    return static_cast<int16_t>(std::lrintf(clamped * kFloatToInt16));
}

inline uint32_t align4(uint32_t n) noexcept {
    return (n + 3u) & ~3u;
}

const effect_descriptor_t kPulseFxDescriptor = {
    PULSEFX_EFFECT_TYPE_UUID,
    PULSEFX_EFFECT_UUID,
    EFFECT_CONTROL_API_VERSION,
    EFFECT_FLAG_TYPE_INSERT | EFFECT_FLAG_INSERT_LAST,
    0,
    0,
    "PulseFX CoreDSP",
    "shelt33r"
};

struct PulseFxEffectContext {
    // MUST remain the first member so (effect_handle_t)&ctx->itfe works cleanly.
    const effect_interface_s* itfe;
    pulsedsp::DSPPipeline pipeline;
    effect_config_t config;
    std::atomic<bool> enabled{false};
    std::atomic<uint32_t> device{0};

    PulseFxEffectContext() noexcept;
};

int32_t pulsefx_process(effect_handle_t self,
                        audio_buffer_t* inBuffer,
                        audio_buffer_t* outBuffer) noexcept {
    if (self == nullptr || inBuffer == nullptr || outBuffer == nullptr ||
        inBuffer->raw == nullptr || outBuffer->raw == nullptr ||
        inBuffer->frameCount == 0) {
        return -EINVAL;
    }

    auto* ctx = reinterpret_cast<PulseFxEffectContext*>(const_cast<effect_interface_s**>(self));
    const size_t totalFrames = std::min(inBuffer->frameCount, outBuffer->frameCount);
    const uint8_t format = ctx->config.inputCfg.format;
    const bool accumulate = (ctx->config.outputCfg.accessMode == EFFECT_BUFFER_ACCESS_ACCUMULATE);
    const bool inPlace = (inBuffer->raw == outBuffer->raw);

    if (format != AUDIO_FORMAT_PCM_FLOAT && format != AUDIO_FORMAT_PCM_16_BIT) {
        return -EINVAL;
    }

    const bool isEnabled = ctx->enabled.load(std::memory_order_relaxed);
    if (!isEnabled) {
        if (format == AUDIO_FORMAT_PCM_FLOAT) {
            const float* src = inBuffer->f32;
            float* dst = outBuffer->f32;
            const size_t samples = totalFrames * kChannels;
            if (accumulate) {
                for (size_t i = 0; i < samples; ++i) {
                    dst[i] += src[i];
                }
            } else if (!inPlace) {
                std::memcpy(dst, src, samples * sizeof(float));
            }
        } else {
            const int16_t* src = inBuffer->s16;
            int16_t* dst = outBuffer->s16;
            const size_t samples = totalFrames * kChannels;
            if (accumulate) {
                for (size_t i = 0; i < samples; ++i) {
                    const int32_t sum = static_cast<int32_t>(dst[i]) + static_cast<int32_t>(src[i]);
                    dst[i] = static_cast<int16_t>(std::clamp(sum, -32768, 32767));
                }
            } else if (!inPlace) {
                std::memcpy(dst, src, samples * sizeof(int16_t));
            }
        }
        return -ENODATA;
    }

    float scratch[kChunkFrames * kChannels];
    size_t offsetFrames = 0;

    while (offsetFrames < totalFrames) {
        const size_t frames = std::min(kChunkFrames, totalFrames - offsetFrames);
        const size_t samples = frames * kChannels;
        const size_t sampleOffset = offsetFrames * kChannels;

        if (format == AUDIO_FORMAT_PCM_FLOAT) {
            const float* src = inBuffer->f32 + sampleOffset;
            float* dst = outBuffer->f32 + sampleOffset;

            if (!accumulate && inPlace) {
                ctx->pipeline.processBlock(dst, frames);
            } else {
                std::memcpy(scratch, src, samples * sizeof(float));
                ctx->pipeline.processBlock(scratch, frames);
                if (accumulate) {
                    for (size_t i = 0; i < samples; ++i) {
                        dst[i] += scratch[i];
                    }
                } else {
                    std::memcpy(dst, scratch, samples * sizeof(float));
                }
            }
        } else {
            const int16_t* src = inBuffer->s16 + sampleOffset;
            int16_t* dst = outBuffer->s16 + sampleOffset;

            for (size_t i = 0; i < samples; ++i) {
                scratch[i] = static_cast<float>(src[i]) * kInt16ToFloat;
            }
            ctx->pipeline.processBlock(scratch, frames);
            if (accumulate) {
                for (size_t i = 0; i < samples; ++i) {
                    const float mixed = static_cast<float>(dst[i]) * kInt16ToFloat + scratch[i];
                    dst[i] = floatToS16(mixed);
                }
            } else {
                for (size_t i = 0; i < samples; ++i) {
                    dst[i] = floatToS16(scratch[i]);
                }
            }
        }

        offsetFrames += frames;
    }

    return 0;
}

int32_t handleSetParam(PulseFxEffectContext* ctx,
                       uint32_t cmdSize,
                       const void* pCmdData,
                       uint32_t* replySize,
                       void* pReplyData) noexcept {
    if (pCmdData == nullptr || cmdSize < sizeof(effect_param_header_t)) {
        return -EINVAL;
    }
    if (replySize == nullptr || pReplyData == nullptr || *replySize < sizeof(int32_t)) {
        return -EINVAL;
    }

    effect_param_header_t hdr{};
    std::memcpy(&hdr, pCmdData, sizeof(hdr));

    const uint32_t pOffset = static_cast<uint32_t>(sizeof(effect_param_header_t));
    const uint32_t vOffset = pOffset + align4(hdr.psize);

    if (hdr.psize < sizeof(int32_t) || vOffset > cmdSize || hdr.vsize > cmdSize - vOffset) {
        int32_t err = -EINVAL;
        std::memcpy(pReplyData, &err, sizeof(err));
        *replySize = sizeof(err);
        return 0;
    }

    const auto* base = static_cast<const uint8_t*>(pCmdData);
    int32_t paramId = 0;
    std::memcpy(&paramId, base + pOffset, sizeof(paramId));
    const uint8_t* valPtr = base + vOffset;

    int32_t status = 0;

    switch (paramId) {
        case PULSEFX_PARAM_GLOBAL_BYPASS:
            if (hdr.vsize >= sizeof(int32_t)) {
                int32_t v = 0;
                std::memcpy(&v, valPtr, sizeof(v));
                ctx->pipeline.setGlobalBypass(v != 0);
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_PREAMP_DB:
            if (hdr.vsize >= sizeof(float)) {
                float v = 0.0f;
                std::memcpy(&v, valPtr, sizeof(v));
                if (std::isfinite(v)) {
                    ctx->pipeline.setReplayGainDb(std::clamp(v, -12.0f, 12.0f));
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_COMP_BYPASS:
            if (hdr.vsize >= sizeof(int32_t)) {
                int32_t v = 0;
                std::memcpy(&v, valPtr, sizeof(v));
                ctx->pipeline.setCompressorBypass(v != 0);
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_COMP_PRESET:
            if (hdr.vsize >= sizeof(int32_t)) {
                int32_t v = 0;
                std::memcpy(&v, valPtr, sizeof(v));
                v = std::clamp(v, 0, 3);
                ctx->pipeline.setCompressorPreset(static_cast<pulsedsp::CompressorPreset>(v));
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_COMP_PARAMS:
            if (hdr.vsize >= sizeof(float) * 5) {
                float params[5]{};
                std::memcpy(params, valPtr, sizeof(params));
                if (std::isfinite(params[0]) && std::isfinite(params[1]) &&
                    std::isfinite(params[2]) && std::isfinite(params[3]) &&
                    std::isfinite(params[4])) {
                    ctx->pipeline.setCompressorParams(
                        std::clamp(params[0], -40.0f, 0.0f),
                        std::clamp(params[1], 1.0f, 20.0f),
                        std::clamp(params[2], 1.0f, 100.0f),
                        std::clamp(params[3], 10.0f, 500.0f),
                        std::clamp(params[4], 0.0f, 1.0f)
                    );
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_COMP_MAKEUP_DB:
            if (hdr.vsize >= sizeof(float)) {
                float v = 0.0f;
                std::memcpy(&v, valPtr, sizeof(v));
                if (std::isfinite(v)) {
                    ctx->pipeline.setCompressorMakeupDb(std::clamp(v, -12.0f, 24.0f));
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_COMP_SIDECHAIN_HPF_HZ:
            if (hdr.vsize >= sizeof(float)) {
                float v = 160.0f;
                std::memcpy(&v, valPtr, sizeof(v));
                if (std::isfinite(v)) {
                    ctx->pipeline.setCompressorSidechainHpfHz(std::clamp(v, 20.0f, 500.0f));
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_COMP_OUTPUT_DB:
            if (hdr.vsize >= sizeof(float)) {
                float v = 0.0f;
                std::memcpy(&v, valPtr, sizeof(v));
                if (std::isfinite(v)) {
                    ctx->pipeline.setCompressorOutputGainDb(std::clamp(v, -18.0f, 12.0f));
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_EQ_BYPASS:
            if (hdr.vsize >= sizeof(int32_t)) {
                int32_t v = 0;
                std::memcpy(&v, valPtr, sizeof(v));
                ctx->pipeline.setEQBypass(v != 0);
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_EQ_BAND_SINGLE:
            if (hdr.vsize >= sizeof(int32_t) + sizeof(float)) {
                int32_t bandIndex = 0;
                float gainDb = 0.0f;
                std::memcpy(&bandIndex, valPtr, sizeof(bandIndex));
                std::memcpy(&gainDb, valPtr + sizeof(int32_t), sizeof(gainDb));
                if (bandIndex >= 0 && static_cast<size_t>(bandIndex) < pulsedsp::BiquadEQ::kNumBands &&
                    std::isfinite(gainDb)) {
                    ctx->pipeline.setEQBandGain(static_cast<size_t>(bandIndex), std::clamp(gainDb, -12.0f, 12.0f));
                } else {
                    status = -EINVAL;
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_EQ_ALL_BANDS:
            if (hdr.vsize >= sizeof(float) * pulsedsp::BiquadEQ::kNumBands) {
                float gains[pulsedsp::BiquadEQ::kNumBands]{};
                std::memcpy(gains, valPtr, sizeof(gains));
                for (size_t i = 0; i < pulsedsp::BiquadEQ::kNumBands; ++i) {
                    if (std::isfinite(gains[i])) {
                        ctx->pipeline.setEQBandGain(i, std::clamp(gains[i], -12.0f, 12.0f));
                    }
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_POST_EQ_OUTPUT_DB:
            if (hdr.vsize >= sizeof(float)) {
                float v = 0.0f;
                std::memcpy(&v, valPtr, sizeof(v));
                if (std::isfinite(v)) {
                    ctx->pipeline.setPostEqOutputGainDb(std::clamp(v, -18.0f, 12.0f));
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_STEREO_WIDTH:
            if (hdr.vsize >= sizeof(float)) {
                float v = 1.0f;
                std::memcpy(&v, valPtr, sizeof(v));
                if (std::isfinite(v)) {
                    ctx->pipeline.setStereoWidth(std::clamp(v, 0.0f, 2.0f));
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_LIMITER_ENABLED:
            if (hdr.vsize >= sizeof(int32_t)) {
                int32_t v = 0;
                std::memcpy(&v, valPtr, sizeof(v));
                ctx->pipeline.setLimiterEnabled(v != 0);
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_REQUEST_FADE:
            ctx->pipeline.requestAntiClickFade();
            break;

        case PULSEFX_PARAM_BASS_MONO_HZ:
            if (hdr.vsize >= sizeof(float)) {
                float v = 0.0f;
                std::memcpy(&v, valPtr, sizeof(v));
                if (std::isfinite(v)) {
                    ctx->pipeline.setBassMonoHz(v < 20.0f ? 0.0f : std::clamp(v, 60.0f, 200.0f));
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_BALANCE_DB:
            if (hdr.vsize >= sizeof(float)) {
                float v = 0.0f;
                std::memcpy(&v, valPtr, sizeof(v));
                if (std::isfinite(v)) {
                    ctx->pipeline.setBalanceDb(std::clamp(v, -6.0f, 6.0f));
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_CROSSFEED:
            if (hdr.vsize >= sizeof(float)) {
                float v = 0.0f;
                std::memcpy(&v, valPtr, sizeof(v));
                if (std::isfinite(v)) {
                    ctx->pipeline.setCrossfeedLevel(std::clamp(v, 0.0f, 1.0f));
                }
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_AUTO_GAIN_MATCH:
            if (hdr.vsize >= sizeof(int32_t)) {
                int32_t v = 0;
                std::memcpy(&v, valPtr, sizeof(v));
                ctx->pipeline.setAutoGainMatch(v != 0);
            } else {
                status = -EINVAL;
            }
            break;

        case PULSEFX_PARAM_PITCH_SEMITONES:
            if (hdr.vsize >= sizeof(float)) {
                float v = 0.0f;
                std::memcpy(&v, valPtr, sizeof(v));
                if (std::isfinite(v)) {
                    ctx->pipeline.setPitchSemitones(std::clamp(v, -12.0f, 12.0f));
                }
            } else {
                status = -EINVAL;
            }
            break;

        default:
            status = -EINVAL;
            break;
    }

    std::memcpy(pReplyData, &status, sizeof(status));
    *replySize = sizeof(status);
    return 0;
}

int32_t handleGetParam(PulseFxEffectContext* ctx,
                       uint32_t cmdSize,
                       const void* pCmdData,
                       uint32_t* replySize,
                       void* pReplyData) noexcept {
    if (pCmdData == nullptr || cmdSize < sizeof(effect_param_header_t) + sizeof(int32_t)) {
        return -EINVAL;
    }
    if (replySize == nullptr || pReplyData == nullptr || *replySize < sizeof(effect_param_header_t)) {
        return -EINVAL;
    }

    effect_param_header_t req{};
    std::memcpy(&req, pCmdData, sizeof(req));
    if (req.psize < sizeof(int32_t)) {
        return -EINVAL;
    }

    const uint32_t pOffset = static_cast<uint32_t>(sizeof(effect_param_header_t));
    if (pOffset + req.psize > cmdSize) {
        return -EINVAL;
    }

    int32_t paramId = 0;
    std::memcpy(&paramId, static_cast<const uint8_t*>(pCmdData) + pOffset, sizeof(paramId));

    const uint32_t vOffset = pOffset + align4(req.psize);
    const uint32_t maxReply = *replySize;

    effect_param_header_t resp{};
    resp.status = 0;
    resp.psize = req.psize;
    resp.vsize = sizeof(int32_t);

    if (vOffset + sizeof(int32_t) > maxReply) {
        resp.status = -EINVAL;
        resp.vsize = 0;
        std::memcpy(pReplyData, &resp, sizeof(resp));
        *replySize = sizeof(resp);
        return 0;
    }

    auto* outBytes = static_cast<uint8_t*>(pReplyData);
    std::memcpy(outBytes + pOffset, &paramId, sizeof(paramId));

    switch (paramId) {
        case PULSEFX_PARAM_GET_COMP_GR_DB: {
            const float grDb = ctx->pipeline.getCompressorGainReductionDb();
            std::memcpy(outBytes + vOffset, &grDb, sizeof(grDb));
            resp.vsize = sizeof(grDb);
            break;
        }
        case PULSEFX_PARAM_GET_SAMPLE_RATE: {
            const float sr = static_cast<float>(ctx->pipeline.sampleRate());
            std::memcpy(outBytes + vOffset, &sr, sizeof(sr));
            resp.vsize = sizeof(sr);
            break;
        }
        case PULSEFX_PARAM_GET_ZERO_CPU_BYPASS: {
            const int32_t bypass = ctx->pipeline.isZeroCpuBypass() ? 1 : 0;
            std::memcpy(outBytes + vOffset, &bypass, sizeof(bypass));
            resp.vsize = sizeof(bypass);
            break;
        }
        case PULSEFX_PARAM_GET_API_VERSION: {
            const int32_t ver = PULSEFX_EFFECT_API_VERSION;
            std::memcpy(outBytes + vOffset, &ver, sizeof(ver));
            resp.vsize = sizeof(ver);
            break;
        }
        case PULSEFX_PARAM_GET_ENABLED: {
            const int32_t en = ctx->enabled.load(std::memory_order_relaxed) ? 1 : 0;
            std::memcpy(outBytes + vOffset, &en, sizeof(en));
            resp.vsize = sizeof(en);
            break;
        }
        default:
            resp.status = -EINVAL;
            resp.vsize = 0;
            break;
    }

    std::memcpy(outBytes, &resp, sizeof(resp));
    *replySize = vOffset + resp.vsize;
    return 0;
}

int32_t pulsefx_command(effect_handle_t self,
                        uint32_t cmdCode,
                        uint32_t cmdSize,
                        void* pCmdData,
                        uint32_t* replySize,
                        void* pReplyData) noexcept {
    if (self == nullptr) return -EINVAL;
    auto* ctx = reinterpret_cast<PulseFxEffectContext*>(const_cast<effect_interface_s**>(self));

    switch (cmdCode) {
        case EFFECT_CMD_INIT: {
            if (replySize == nullptr || pReplyData == nullptr || *replySize < sizeof(int32_t)) {
                return -EINVAL;
            }
            std::memset(&ctx->config, 0, sizeof(ctx->config));
            ctx->config.inputCfg.samplingRate = 48000u;
            ctx->config.inputCfg.channels = AUDIO_CHANNEL_OUT_STEREO;
            ctx->config.inputCfg.format = AUDIO_FORMAT_PCM_FLOAT;
            ctx->config.inputCfg.accessMode = EFFECT_BUFFER_ACCESS_READ;
            ctx->config.outputCfg.samplingRate = 48000u;
            ctx->config.outputCfg.channels = AUDIO_CHANNEL_OUT_STEREO;
            ctx->config.outputCfg.format = AUDIO_FORMAT_PCM_FLOAT;
            ctx->config.outputCfg.accessMode = EFFECT_BUFFER_ACCESS_WRITE;
            ctx->pipeline.setSampleRate(48000.0);
            ctx->pipeline.requestReset();
            int32_t status = 0;
            std::memcpy(pReplyData, &status, sizeof(status));
            *replySize = sizeof(status);
            return 0;
        }

        case EFFECT_CMD_SET_CONFIG: {
            if (pCmdData == nullptr || cmdSize < sizeof(effect_config_t) ||
                replySize == nullptr || pReplyData == nullptr || *replySize < sizeof(int32_t)) {
                return -EINVAL;
            }
            const auto* cfg = static_cast<const effect_config_t*>(pCmdData);
            int32_t status = 0;
            if (cfg->inputCfg.samplingRate != cfg->outputCfg.samplingRate ||
                cfg->inputCfg.channels != AUDIO_CHANNEL_OUT_STEREO ||
                cfg->outputCfg.channels != AUDIO_CHANNEL_OUT_STEREO ||
                cfg->inputCfg.format != cfg->outputCfg.format ||
                (cfg->inputCfg.format != AUDIO_FORMAT_PCM_FLOAT &&
                 cfg->inputCfg.format != AUDIO_FORMAT_PCM_16_BIT)) {
                status = -EINVAL;
            } else {
                ctx->config = *cfg;
                if (cfg->inputCfg.samplingRate >= 8000u && cfg->inputCfg.samplingRate <= 384000u) {
                    ctx->pipeline.setSampleRate(static_cast<double>(cfg->inputCfg.samplingRate));
                }
                ctx->pipeline.requestReset();
            }
            std::memcpy(pReplyData, &status, sizeof(status));
            *replySize = sizeof(status);
            return 0;
        }

        case EFFECT_CMD_GET_CONFIG: {
            if (replySize == nullptr || pReplyData == nullptr || *replySize < sizeof(effect_config_t)) {
                return -EINVAL;
            }
            std::memcpy(pReplyData, &ctx->config, sizeof(effect_config_t));
            *replySize = sizeof(effect_config_t);
            return 0;
        }

        case EFFECT_CMD_RESET:
            ctx->pipeline.requestReset();
            return 0;

        case EFFECT_CMD_ENABLE: {
            if (replySize == nullptr || pReplyData == nullptr || *replySize < sizeof(int32_t)) {
                return -EINVAL;
            }
            ctx->enabled.store(true, std::memory_order_relaxed);
            ctx->pipeline.requestAntiClickFade();
            int32_t status = 0;
            std::memcpy(pReplyData, &status, sizeof(status));
            *replySize = sizeof(status);
            return 0;
        }

        case EFFECT_CMD_DISABLE: {
            if (replySize == nullptr || pReplyData == nullptr || *replySize < sizeof(int32_t)) {
                return -EINVAL;
            }
            ctx->enabled.store(false, std::memory_order_relaxed);
            int32_t status = 0;
            std::memcpy(pReplyData, &status, sizeof(status));
            *replySize = sizeof(status);
            return 0;
        }

        case EFFECT_CMD_SET_PARAM:
        case EFFECT_CMD_SET_PARAM_DEFERRED:
            return handleSetParam(ctx, cmdSize, pCmdData, replySize, pReplyData);

        case EFFECT_CMD_SET_PARAM_COMMIT: {
            if (replySize != nullptr && pReplyData != nullptr && *replySize >= sizeof(int32_t)) {
                int32_t status = 0;
                std::memcpy(pReplyData, &status, sizeof(status));
                *replySize = sizeof(status);
            }
            return 0;
        }

        case EFFECT_CMD_GET_PARAM:
            return handleGetParam(ctx, cmdSize, pCmdData, replySize, pReplyData);

        case EFFECT_CMD_SET_DEVICE: {
            if (pCmdData != nullptr && cmdSize >= sizeof(uint32_t)) {
                uint32_t dev = 0;
                std::memcpy(&dev, pCmdData, sizeof(dev));
                ctx->device.store(dev, std::memory_order_relaxed);
                ctx->pipeline.requestAntiClickFade();
            }
            return 0;
        }

        case EFFECT_CMD_SET_VOLUME:
        case EFFECT_CMD_SET_AUDIO_MODE:
            return 0;

        case EFFECT_CMD_OFFLOAD: {
            if (replySize != nullptr && pReplyData != nullptr && *replySize >= sizeof(int32_t)) {
                int32_t status = -EINVAL;
                std::memcpy(pReplyData, &status, sizeof(status));
                *replySize = sizeof(status);
            }
            return -EINVAL;
        }

        default:
            return -EINVAL;
    }
}

int32_t pulsefx_get_descriptor(effect_handle_t self, effect_descriptor_t* pDescriptor) noexcept {
    if (self == nullptr || pDescriptor == nullptr) return -EINVAL;
    *pDescriptor = kPulseFxDescriptor;
    return 0;
}

const effect_interface_s kPulseFxInterface = {
    pulsefx_process,
    pulsefx_command,
    pulsefx_get_descriptor,
    nullptr
};

PulseFxEffectContext::PulseFxEffectContext() noexcept
    : itfe(&kPulseFxInterface), config{} {
    config.inputCfg.samplingRate = 48000u;
    config.inputCfg.channels = AUDIO_CHANNEL_OUT_STEREO;
    config.inputCfg.format = AUDIO_FORMAT_PCM_FLOAT;
    config.inputCfg.accessMode = EFFECT_BUFFER_ACCESS_READ;
    config.outputCfg.samplingRate = 48000u;
    config.outputCfg.channels = AUDIO_CHANNEL_OUT_STEREO;
    config.outputCfg.format = AUDIO_FORMAT_PCM_FLOAT;
    config.outputCfg.accessMode = EFFECT_BUFFER_ACCESS_WRITE;
}

int32_t pulsefx_lib_create(const effect_uuid_t* uuid,
                           int32_t /*sessionId*/,
                           int32_t /*ioId*/,
                           effect_handle_t* pHandle) noexcept {
    if (uuid == nullptr || pHandle == nullptr) return -EINVAL;
    if (!uuidEquals(uuid, &kPulseFxDescriptor.uuid)) return -ENOENT;

    auto* ctx = new (std::nothrow) PulseFxEffectContext();
    if (ctx == nullptr) return -ENOMEM;

    *pHandle = &ctx->itfe;
    return 0;
}

int32_t pulsefx_lib_release(effect_handle_t handle) noexcept {
    if (handle == nullptr) return -EINVAL;
    auto* ctx = reinterpret_cast<PulseFxEffectContext*>(const_cast<effect_interface_s**>(handle));
    delete ctx;
    return 0;
}

int32_t pulsefx_lib_get_descriptor(const effect_uuid_t* uuid,
                                   effect_descriptor_t* pDescriptor) noexcept {
    if (uuid == nullptr || pDescriptor == nullptr) return -EINVAL;
    if (!uuidEquals(uuid, &kPulseFxDescriptor.uuid)) return -ENOENT;
    *pDescriptor = kPulseFxDescriptor;
    return 0;
}

} // namespace

extern "C" {
PULSEFX_EXPORT audio_effect_library_t AELI = {
    AUDIO_EFFECT_LIBRARY_TAG,
    EFFECT_LIBRARY_API_VERSION,
    "PulseFX CoreDSP",
    "shelt33r",
    pulsefx_lib_create,
    pulsefx_lib_release,
    pulsefx_lib_get_descriptor
};
} // extern "C"
