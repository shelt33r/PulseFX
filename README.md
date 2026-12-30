**English** | [Русский](README.ru.md)

# PulseFX
![PulseFX](.github/assets/header.png)

System-wide Android audio DSP processor powered by a native C++17 **`CoreDSP`** engine, the `DynamicsProcessing` API, and Jetpack Compose Material 3.

---

## Features

- **Native C++17 Engine (`CoreDSP`)**: parametric `BiquadEQ`, `Compressor`, `PeakLimiter`, real-time `PitchShifter` (Signalsmith Stretch), `LoudnessMeter`, and lock-free `RingBuffer` exposed via `PulseDSP_CAPI` and the native AudioFlinger effect ABI (`AudioFlingerEffect`, `libpulsefx_effect.so`).
- **Magisk / KernelSU Audio Module**: universal `arm64-v8a` & `armeabi-v7a` system-wide audio effect module (`module/`) with AML support.
- **Dual Processing Backend**: supports the native AudioFlinger module (`NativeModuleEngine`) and Android `DynamicsProcessingEngine` (`DynamicsProcessingMapper`) with safety guardrails (`SystemSafetyMonitor`).
- **Device Profiles & AutoEq**: automatic output detection (`AudioDeviceDetector`), per-device routing (`AudioDeviceRouter`), AutoEq preset parsing (`AutoEqParser`), and `ProfileManager`.
- **Metering, Session Tracking & Integration**: `StandardGrMeter`, `LoudnessMeter`, `AudioSessionTracker`, `PulseFxBootReceiver`, and Quick Settings tile (`PulseFxTileService`).
- **Material 3 UI**: `Home`, `Profiles`, `Root`, and `Settings` screens with bilingual EN/RU strings (`AppStrings`).

---

## Structure

```text
PulseFX/
├── CoreDSP/                  # C++17 DSP core + unit tests (ASan + UBSan)
│   ├── include/
│   │   ├── PulseDSP/         # CoreDSP headers & AudioFlingerEffectABI.h
│   │   └── third_party/      # Signalsmith Stretch (MIT)
│   ├── src/
│   └── tests/
├── module/                   # Magisk / KernelSU AudioFlinger effect module (arm64-v8a, armeabi-v7a)
│   ├── CMakeLists.txt
│   └── template/
├── android/                  # Kotlin + Jetpack Compose Material 3 (API 28–35)
├── .github/workflows/
│   ├── build-android.yml
│   └── build-module.yml
├── SPEC.md
├── README.md                 # Documentation (EN)
└── README.ru.md              # Documentation (RU)
```

---

## Build & Tests

Requires **JDK 17**, **Android SDK Platform 35**, **CMake 3.22.1**, and **NDK 27.1.12297006**.

```sh
# C++17 CoreDSP unit tests (ASan + UBSan)
g++ -std=c++17 -Wall -Wextra -Werror -fsanitize=address,undefined -fno-omit-frame-pointer \
  -ICoreDSP/include -isystem CoreDSP/include/third_party/signalsmith \
  CoreDSP/src/*.cpp CoreDSP/tests/test_coredsp.cpp -o test_coredsp
./test_coredsp

# Android unit tests and release build
gradle -p android testDebugUnitTest assembleRelease
```

CI runs only on `workflow_dispatch` or `v*` tags:
- `.github/workflows/build-android.yml` → `PulseFX-<versionName>-<short_sha>.apk` (artifact: `PulseFX-<versionName>-<short_sha>-apk`)
- `.github/workflows/build-module.yml` → `PulseFX-CoreDSP-Module-<versionName>-<short_sha>.zip` (artifact: `PulseFX-CoreDSP-Module-<versionName>-<short_sha>-zip`)

Both workflows automatically attach their outputs to the GitHub Release on `v*` tags.
