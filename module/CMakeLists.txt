cmake_minimum_required(VERSION 3.22.1)
project("pulsefx_effect" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

get_filename_component(COREDSP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../CoreDSP" ABSOLUTE)

if(NOT EXISTS "${COREDSP_DIR}/include/PulseDSP/DSPPipeline.hpp")
    message(FATAL_ERROR "CoreDSP not found at ${COREDSP_DIR}")
endif()

add_library(pulsefx_effect SHARED
    "${COREDSP_DIR}/src/BiquadEQ.cpp"
    "${COREDSP_DIR}/src/Compressor.cpp"
    "${COREDSP_DIR}/src/DSPPipeline.cpp"
    "${COREDSP_DIR}/src/PeakLimiter.cpp"
    "${COREDSP_DIR}/src/PitchShifter.cpp"
    "${COREDSP_DIR}/src/AudioFlingerEffect.cpp"
)

target_include_directories(pulsefx_effect PRIVATE
    "${COREDSP_DIR}/include"
)

target_include_directories(pulsefx_effect SYSTEM PRIVATE
    "${COREDSP_DIR}/include/third_party/signalsmith"
)

target_compile_options(pulsefx_effect PRIVATE
    -O3
    -Wall
    -Wextra
    -Werror
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -fno-math-errno
    -fno-trapping-math
    -DNDEBUG
)

if(ANDROID_ABI STREQUAL "armeabi-v7a")
    target_compile_options(pulsefx_effect PRIVATE -mfpu=neon)
endif()

target_link_options(pulsefx_effect PRIVATE
    -Wl,--exclude-libs,ALL
    -Wl,--gc-sections,-s
    -Wl,-z,max-page-size=16384
)

# Note: Android NDK toolchain passes -DANDROID_STL=c++_static.
# No external shared dependencies needed other than bionic libc/libm.
