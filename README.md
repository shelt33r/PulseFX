**Русский** | [English](README.en.md)

<p align="center">
  <img src=".github/assets/icon.png" width="96" height="96" alt="PulseFX" />
</p>

# PulseFX

Системный DSP-аудиопроцессор для Android на базе нативного C++17 ядра **`CoreDSP`**, API `DynamicsProcessing` и Jetpack Compose Material 3.

---

## Возможности

- **Нативный C++17 движок (`CoreDSP`)**: параметрический `BiquadEQ`, `Compressor`, `PeakLimiter`, `LoudnessMeter` и lock-free `RingBuffer` через `PulseDSP_CAPI` / `PulseFX_JNI`.
- **Гибкая архитектура обработки**: поддержка нативного движка (`NativeFxEngine`) и системного `DynamicsProcessingEngine` (`DynamicsProcessingMapper`) с безопасным мониторингом (`SystemSafetyMonitor`).
- **Профили и AutoEq**: автоматическое определение аудиоустройства (`AudioDeviceDetector`), маршрутизация (`AudioDeviceRouter`), парсер пресетов AutoEq (`AutoEqParser`) и менеджер профилей (`ProfileManager`).
- **Замер уровня и GR**: `StandardGrMeter`, `LoudnessMeter`, отслеживание активных аудиосессий (`AudioSessionTracker`).
- **Привилегированный режим (опционально)**: интеграция с Root и Shizuku (`PulseFxRootService`, `PulseFxShizukuService`).
- **Интерфейс Material 3**: экраны `Home`, `Profiles`, `Root`, `Settings`, фоны из обложек (`ArtworkBackdropCache`) и локализация RU/EN (`AppStrings`).

---

## Структура

```text
PulseFX/
├── CoreDSP/                  # C++17 DSP-ядро + unit-тесты (ASan + UBSan)
│   ├── include/PulseDSP/
│   ├── src/
│   └── tests/
├── android/                  # Kotlin + Jetpack Compose Material 3 (API 28–35)
│   └── app/src/main/cpp/     # PulseFX_JNI.cpp
├── .github/workflows/
│   └── build-android.yml
├── SPEC.md
├── README.md                 # Документация (RU)
└── README.en.md              # Документация (EN)
```

---

## Сборка и тесты

Требуются **JDK 17**, **Android SDK Platform 35**, **CMake 3.22.1** и **NDK 27.1.12297006**.

```sh
# Тесты C++17 CoreDSP (ASan + UBSan)
g++ -std=c++17 -Wall -Wextra -Werror -fsanitize=address,undefined -fno-omit-frame-pointer \
  -ICoreDSP/include CoreDSP/src/*.cpp CoreDSP/tests/test_coredsp.cpp -o test_coredsp
./test_coredsp

# Android unit-тесты и сборка
gradle -p android testDebugUnitTest assembleRelease
```

В CI (`.github/workflows/build-android.yml`) сборка запускается вручную (`workflow_dispatch`) или по тегу `v*`. Имя артефакта: `PulseFX-<versionName>-<short_sha>-apk`.
