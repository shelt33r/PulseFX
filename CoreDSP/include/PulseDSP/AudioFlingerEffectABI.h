#pragma once

#include <stddef.h>
#include <stdint.h>

// Self-contained binary-compatible subset of AOSP <hardware/audio_effect.h>
// and <system/audio.h>. Android NDK r27 does not ship hardware/audio_effect.h,
// and keeping this self-contained also allows host g++ compilation for CoreDSP
// unit tests.

#ifdef __cplusplus
extern "C" {
#endif

#if defined(__GNUC__) || defined(__clang__)
#define PULSEFX_EXPORT __attribute__((visibility("default")))
#else
#define PULSEFX_EXPORT
#endif

#define AUDIO_EFFECT_LIBRARY_TAG 0x41454C54u // 'A', 'E', 'L', 'T'
#define EFFECT_LIBRARY_API_VERSION 0x00030000u
#define EFFECT_CONTROL_API_VERSION 0x00020000u
#define EFFECT_STRING_LEN_MAX 64

// Effect flags
#define EFFECT_FLAG_TYPE_INSERT 0x00000000u
#define EFFECT_FLAG_INSERT_LAST (2u << 3) // 0x00000010u

// Buffer access modes
#define EFFECT_BUFFER_ACCESS_WRITE 0u
#define EFFECT_BUFFER_ACCESS_READ 1u
#define EFFECT_BUFFER_ACCESS_ACCUMULATE 2u

// Buffer config mask flags
#define EFFECT_CONFIG_BUFFER 0x01u
#define EFFECT_CONFIG_SMP_RATE 0x02u
#define EFFECT_CONFIG_CHANNELS 0x04u
#define EFFECT_CONFIG_FORMAT 0x08u
#define EFFECT_CONFIG_ACC_MODE 0x10u

// Audio formats (from <system/audio.h>)
#define AUDIO_FORMAT_PCM_16_BIT 0x00000001u
#define AUDIO_FORMAT_PCM_FLOAT 0x00000005u

// Audio channel masks (from <system/audio.h>)
#define AUDIO_CHANNEL_OUT_FRONT_LEFT 0x01u
#define AUDIO_CHANNEL_OUT_FRONT_RIGHT 0x02u
#define AUDIO_CHANNEL_OUT_STEREO (AUDIO_CHANNEL_OUT_FRONT_LEFT | AUDIO_CHANNEL_OUT_FRONT_RIGHT)

// Command codes (from <hardware/audio_effect.h>)
enum {
    EFFECT_CMD_INIT = 0,
    EFFECT_CMD_SET_CONFIG = 1,
    EFFECT_CMD_RESET = 2,
    EFFECT_CMD_ENABLE = 3,
    EFFECT_CMD_DISABLE = 4,
    EFFECT_CMD_SET_PARAM = 5,
    EFFECT_CMD_SET_PARAM_DEFERRED = 6,
    EFFECT_CMD_SET_PARAM_COMMIT = 7,
    EFFECT_CMD_GET_PARAM = 8,
    EFFECT_CMD_SET_DEVICE = 9,
    EFFECT_CMD_SET_VOLUME = 10,
    EFFECT_CMD_SET_AUDIO_MODE = 11,
    EFFECT_CMD_GET_CONFIG = 14,
    EFFECT_CMD_OFFLOAD = 20
};

typedef struct effect_uuid_s {
    uint32_t timeLow;
    uint16_t timeMid;
    uint16_t timeHiAndVersion;
    uint16_t clockSeq;
    uint8_t node[6];
} effect_uuid_t;

#ifdef __cplusplus
static_assert(sizeof(effect_uuid_t) == 16, "effect_uuid_t must be 16 bytes");
#endif

typedef struct effect_descriptor_s {
    effect_uuid_t type;
    effect_uuid_t uuid;
    uint32_t apiVersion;
    uint32_t flags;
    uint16_t cpuLoad;
    uint16_t memoryUsage;
    char name[EFFECT_STRING_LEN_MAX];
    char implementor[EFFECT_STRING_LEN_MAX];
} effect_descriptor_t;

typedef struct audio_buffer_s {
    size_t frameCount;
    union {
        void* raw;
        float* f32;
        int32_t* s32;
        int16_t* s16;
        uint8_t* u8;
    };
} audio_buffer_t;

typedef struct buffer_provider_s {
    int32_t (*getBuffer)(void* cookie, audio_buffer_t* buffer);
    int32_t (*releaseBuffer)(void* cookie, audio_buffer_t* buffer);
    void* cookie;
} buffer_provider_t;

typedef struct buffer_config_s {
    audio_buffer_t buffer;
    uint32_t samplingRate;
    uint32_t channels;
    buffer_provider_t bufferProvider;
    uint8_t format;
    uint8_t accessMode;
    uint16_t mask;
} buffer_config_t;

typedef struct effect_config_s {
    buffer_config_t inputCfg;
    buffer_config_t outputCfg;
} effect_config_t;

// Header of AOSP effect_param_t without flexible array member (strict C++17).
typedef struct effect_param_header_s {
    int32_t status;
    uint32_t psize;
    uint32_t vsize;
} effect_param_header_t;

#ifdef __cplusplus
static_assert(sizeof(effect_param_header_t) == 12, "effect_param_header_t must be 12 bytes");
#endif

struct effect_interface_s;
typedef const struct effect_interface_s* const* effect_handle_t;

struct effect_interface_s {
    int32_t (*process)(effect_handle_t self, audio_buffer_t* inBuffer, audio_buffer_t* outBuffer);
    int32_t (*command)(effect_handle_t self,
                       uint32_t cmdCode,
                       uint32_t cmdSize,
                       void* pCmdData,
                       uint32_t* replySize,
                       void* pReplyData);
    int32_t (*get_descriptor)(effect_handle_t self, effect_descriptor_t* pDescriptor);
    int32_t (*process_reverse)(effect_handle_t self, audio_buffer_t* inBuffer, audio_buffer_t* outBuffer);
};

typedef struct audio_effect_library_s {
    uint32_t tag;
    uint32_t version;
    const char* name;
    const char* implementor;
    int32_t (*create_effect)(const effect_uuid_t* uuid,
                             int32_t sessionId,
                             int32_t ioId,
                             effect_handle_t* pHandle);
    int32_t (*release_effect)(effect_handle_t handle);
    int32_t (*get_descriptor)(const effect_uuid_t* uuid, effect_descriptor_t* pDescriptor);
} audio_effect_library_t;

// Shared PulseFX CoreDSP Effect UUIDs
// EFFECT_TYPE_UUID: a6f07e40-8b2d-11ef-9a21-0242ac120002
static const effect_uuid_t PULSEFX_EFFECT_TYPE_UUID = {
    0xa6f07e40u,
    0x8b2du,
    0x11efu,
    0x9a21u,
    {0x02u, 0x42u, 0xacu, 0x12u, 0x00u, 0x02u}
};

// EFFECT_UUID: b8e4c190-8b2d-11ef-9a21-0242ac120002
static const effect_uuid_t PULSEFX_EFFECT_UUID = {
    0xb8e4c190u,
    0x8b2du,
    0x11efu,
    0x9a21u,
    {0x02u, 0x42u, 0xacu, 0x12u, 0x00u, 0x02u}
};

// PulseFX Parameter ID protocol (Little-Endian, 4-byte int32_t param ID)
enum {
    PULSEFX_PARAM_GLOBAL_BYPASS = 0x0001,        // int32 (0/1)
    PULSEFX_PARAM_PREAMP_DB = 0x0002,            // float (-12..+12)
    PULSEFX_PARAM_COMP_BYPASS = 0x0003,          // int32 (0/1)
    PULSEFX_PARAM_COMP_PRESET = 0x0004,          // int32 (0..3)
    PULSEFX_PARAM_COMP_PARAMS = 0x0005,          // float[5]: thresholdDb, ratio, attackMs, releaseMs, mix
    PULSEFX_PARAM_COMP_MAKEUP_DB = 0x0006,       // float
    PULSEFX_PARAM_COMP_SIDECHAIN_HPF_HZ = 0x0007,// float
    PULSEFX_PARAM_COMP_OUTPUT_DB = 0x0008,       // float
    PULSEFX_PARAM_EQ_BYPASS = 0x0009,            // int32 (0/1)
    PULSEFX_PARAM_EQ_BAND_SINGLE = 0x000A,       // int32 bandIndex + float gainDb (8 bytes)
    PULSEFX_PARAM_EQ_ALL_BANDS = 0x000B,         // float[10] (40 bytes)
    PULSEFX_PARAM_POST_EQ_OUTPUT_DB = 0x000C,    // float
    PULSEFX_PARAM_STEREO_WIDTH = 0x000D,         // float (0..2)
    PULSEFX_PARAM_LIMITER_ENABLED = 0x000E,      // int32 (0/1)
    PULSEFX_PARAM_REQUEST_FADE = 0x000F,         // int32 (1)
    PULSEFX_PARAM_BASS_MONO_HZ = 0x0010,         // float (0 = off, 60..200 Hz)
    PULSEFX_PARAM_BALANCE_DB = 0x0011,           // float (-6..+6 dB)
    PULSEFX_PARAM_CROSSFEED = 0x0012,            // float (0..1)
    PULSEFX_PARAM_AUTO_GAIN_MATCH = 0x0013,      // int32 (0/1)
    PULSEFX_PARAM_PITCH_SEMITONES = 0x0014,      // float (-12..+12)

    PULSEFX_PARAM_GET_COMP_GR_DB = 0x0100,       // GET: float (<= 0.0f)
    PULSEFX_PARAM_GET_SAMPLE_RATE = 0x0101,      // GET: float
    PULSEFX_PARAM_GET_ZERO_CPU_BYPASS = 0x0102,  // GET: int32 (0/1)
    PULSEFX_PARAM_GET_API_VERSION = 0x0103,      // GET: int32 (1)
    PULSEFX_PARAM_GET_ENABLED = 0x0104           // GET: int32 (0/1)
};

#define PULSEFX_EFFECT_API_VERSION 2

// Standard AOSP exported symbol name: EFFECT_LIBRARY_INFO_SYM == AELI
PULSEFX_EXPORT extern audio_effect_library_t AELI;

#ifdef __cplusplus
}
#endif
