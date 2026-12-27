# PulseFX — Product & Technical Specification

**Application ID:** `dev.shelt33r.pulsefx`  
**Platform:** Android (`minSdk 28`, `targetSdk 35`, `compileSdk 35`)  
**ABIs:** `arm64-v8a`, `armeabi-v7a`  
**Core Engine:** Native C++17 `CoreDSP/` (`-Wall -Wextra -Werror`, C API via `PulseDSP_CAPI.h`, JNI via `PulseFX_JNI.cpp`)  
**UI Stack:** Kotlin + Jetpack Compose Material 3 (bilingual RU/EN via `AppStrings.kt`)

---

## 1. Goals & Architecture

PulseFX is a system-wide Android audio DSP processor combining a lock-free C++17 DSP pipeline (`CoreDSP/`) with Android's `DynamicsProcessing` API and optional privileged capture/routing (Root / Shizuku).

```mermaid
flowchart LR
    Session["AudioSessionTracker /\nSystemAudioCaptureBridge"] --> Mode{"Processing Mode"}
    Mode -- Native --> Core["CoreDSP (C++17 JNI)\nBiquadEQ → Compressor → PeakLimiter"]
    Mode -- System --> DP["DynamicsProcessingEngine\n(DynamicsProcessingMapper)"]
    Core --> Meter["LoudnessMeter /\nStandardGrMeter"]
    DP --> Meter
    Router["AudioDeviceRouter /\nProfileManager (AutoEq)"] --> Mode
```

---

## 2. Core Modules

### 2.1 Native C++17 Core (`CoreDSP/`)
- `BiquadEQ`: Parametric biquad equalizer bands.
- `Compressor`: Real-time dynamics compressor with gain-reduction telemetry.
- `PeakLimiter`: True-peak / ceiling limiter preventing clipping.
- `LoudnessMeter`: Loudness monitoring.
- `DSPPipeline`: End-to-end lock-free processing graph.
- `RingBuffer`: Lock-free audio ring buffer.
- `PulseDSP_CAPI.h` / `.cpp`: Stable C handle API consumed by `PulseFX_JNI.cpp`.

### 2.2 Android Application (`android/`)
- **Audio Engine:** `PulseFxService`, `PulseFxController`, `NativeFxEngine`, `DynamicsProcessingEngine`, `DynamicsProcessingMapper`, `SystemAudioCaptureBridge`, `AudioSessionTracker`, `StandardGrMeter`, `SystemSafetyMonitor`, `DSPSettings`.
- **Media & Profiles:** `PulseNotificationListener`, `SystemMediaObserver`, `AudioDeviceDetector`, `AudioDeviceRouter`, `AutoEqParser`, `ProfileManager`.
- **Privileged Access:** `PrivilegeManager`, `PulseFxRootService`, `PulseFxShizukuService`.
- **Compose UI:** `HomeScreen`, `ProfilesScreen`, `RootScreen`, `SettingsScreen`, `DspControls`, `CommonComponents`, `ArtworkBackdropCache`, `UiPreferencesManager`.

---

## 3. Testing & CI/CD

- **Native Tests:** `CoreDSP/tests/test_coredsp.cpp` compiled with `g++ -std=c++17 -Wall -Wextra -Werror -fsanitize=address,undefined`.
- **Android Tests:** JVM unit tests (`gradle -p android testDebugUnitTest`). No `androidTest` or emulator required.
- **Workflow:** `.github/workflows/build-android.yml`
  - **Triggers:** `workflow_dispatch` (optional `version_name`, `version_code`) and `push: tags: ['v*']`.
  - **Output File:** `PulseFX-<versionName>-<short_sha>.apk`
  - **Artifact Name:** `PulseFX-<versionName>-<short_sha>-apk`
  - **Build Variants:** `assembleRelease` signed with temporary debug keystore if release secrets are absent.
