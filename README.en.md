[Русский](README.md) | **English**

<p align="center">
  <img src=".github/assets/icon.png" width="96" height="96" alt="PulseFX" />
</p>

# PulseFX

System-wide Android audio DSP processor powered by a native C++17 **`CoreDSP`** engine, the `DynamicsProcessing` API, and Jetpack Compose Material 3.

---

## Features

- **Native C++17 Engine (`CoreDSP`)**: parametric `BiquadEQ`, `Compressor`, `PeakLimiter`, `LoudnessMeter`, and lock-free `RingBuffer` bridged via `PulseDSP_CAPI` / `PulseFX_JNI`.
- **Dual Processing Backend**: supports native DSP (`NativeFxEngine`) and Android `DynamicsProcessingEngine` (`DynamicsProcessingMapper`) with safety guardrails (`SystemSafetyMonitor`).
- **Device Profiles & AutoEq**: automatic output detection (`AudioDeviceDetector`), per-device routing (`AudioDeviceRouter`), AutoEq preset parsing (`AutoEqParser`), and `ProfileManager`.
- **Metering & Session Tracking**: `StandardGrMeter`, `LoudnessMeter`, and `AudioSessionTracker`.
- **Optional Privileged Mode**: Root and Shizuku integration (`PulseFxRootService`, `PulseFxShizukuService`).
- **Material 3 UI**: `Home`, `Profiles`, `Root`, and `Settings` screens, artwork-derived backdrops (`ArtworkBackdropCache`), and bilingual RU/EN strings (`AppStrings`).

---

## Structure

```text
PulseFX/
├── CoreDSP/                  # C++17 DSP core + unit tests (ASan + UBSan)
│   ├── include/PulseDSP/
│   ├── src/
│   └── tests/
├── android/                  # Kotlin + Jetpack Compose Material 3 (API 28–35)
│   └── app/src/main/cpp/     # PulseFX_JNI.cpp
├── .github/workflows/
│   └── build-android.yml
├── SPEC.md
├── README.md                 # Documentation (RU)
└── README.en.md              # Documentation (EN)
```

---

## Build & Tests

Requires **JDK 17**, **Android SDK Platform 35**, **CMake 3.22.1**, and **NDK 27.1.12297006**.

```sh
# C++17 CoreDSP unit tests (ASan + UBSan)
g++ -std=c++17 -Wall -Wextra -Werror -fsanitize=address,undefined -fno-omit-frame-pointer \
  -ICoreDSP/include CoreDSP/src/*.cpp CoreDSP/tests/test_coredsp.cpp -o test_coredsp
./test_coredsp

# Android unit tests and release build
gradle -p android testDebugUnitTest assembleRelease
```

CI (`.github/workflows/build-android.yml`) runs only on `workflow_dispatch` or `v*` tags and produces `PulseFX-<versionName>-<short_sha>.apk` (artifact: `PulseFX-<versionName>-<short_sha>-apk`).
