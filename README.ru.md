[English](README.md) | **Русский**

# PulseFX
![PulseFX](.github/assets/header.png)

Системный DSP-аудиопроцессор для Android на базе нативного C++17 ядра **`CoreDSP`**, API `DynamicsProcessing` и Jetpack Compose Material 3.

---

## Возможности

- **Нативный C++17 движок (`CoreDSP`)**: параметрический `BiquadEQ`, `Compressor`, `PeakLimiter`, `PitchShifter` в реальном времени (Signalsmith Stretch), `LoudnessMeter` и lock-free `RingBuffer` через `PulseDSP_CAPI` и нативный ABI эффекта AudioFlinger (`AudioFlingerEffect`, `libpulsefx_effect.so`).
- **Модуль Magisk / KernelSU**: универсальный модуль системного аудиоэффекта для `arm64-v8a` и `armeabi-v7a` (`module/`) с поддержкой AML.
- **Гибкая архитектура обработки**: поддержка нативного модуля AudioFlinger (`NativeModuleEngine`) и системного `DynamicsProcessingEngine` (`DynamicsProcessingMapper`) с безопасным мониторингом (`SystemSafetyMonitor`).
- **Профили и AutoEq**: автоматическое определение аудиоустройства (`AudioDeviceDetector`), маршрутизация (`AudioDeviceRouter`), парсер пресетов AutoEq (`AutoEqParser`) и менеджер профилей (`ProfileManager`).
- **Замер уровня, сессии и интеграция**: `StandardGrMeter`, `LoudnessMeter`, `AudioSessionTracker`, `PulseFxBootReceiver` и плитка быстрых настроек (`PulseFxTileService`).
- **Интерфейс Material 3**: экраны `Home`, `Profiles`, `Root`, `Settings` и локализация RU/EN (`AppStrings`).

---

## Структура

```text
PulseFX/
├── CoreDSP/                  # C++17 DSP-ядро + unit-тесты (ASan + UBSan)
│   ├── include/
│   │   ├── PulseDSP/         # Заголовки CoreDSP и AudioFlingerEffectABI.h
│   │   └── third_party/      # Signalsmith Stretch (MIT)
│   ├── src/
│   └── tests/
├── module/                   # Модуль аудиоэффекта Magisk / KernelSU (arm64-v8a, armeabi-v7a)
│   ├── CMakeLists.txt
│   └── template/
├── android/                  # Kotlin + Jetpack Compose Material 3 (API 28–35)
├── .github/workflows/
│   ├── build-android.yml
│   └── build-module.yml
├── SPEC.md
├── README.md                 # Документация (EN)
└── README.ru.md              # Документация (RU)
```

---

## Сборка и тесты

Требуются **JDK 17**, **Android SDK Platform 35**, **CMake 3.22.1** и **NDK 27.1.12297006**.

```sh
# Тесты C++17 CoreDSP (ASan + UBSan)
g++ -std=c++17 -Wall -Wextra -Werror -fsanitize=address,undefined -fno-omit-frame-pointer \
  -ICoreDSP/include -isystem CoreDSP/include/third_party/signalsmith \
  CoreDSP/src/*.cpp CoreDSP/tests/test_coredsp.cpp -o test_coredsp
./test_coredsp

# Android unit-тесты и сборка
gradle -p android testDebugUnitTest assembleRelease
```

CI запускается вручную (`workflow_dispatch`) или по тегу `v*`:
- `.github/workflows/build-android.yml` → `PulseFX-<versionName>-<short_sha>.apk` (артефакт: `PulseFX-<versionName>-<short_sha>-apk`)
- `.github/workflows/build-module.yml` → `PulseFX-CoreDSP-Module-<versionName>-<short_sha>.zip` (артефакт: `PulseFX-CoreDSP-Module-<versionName>-<short_sha>-zip`)

При пуше тега `v*` оба workflow автоматически прикрепляют файлы к GitHub Release.
