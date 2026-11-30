# <p align="center"><img src="art/icon.svg" alt="fWave"><br />fWave - сканер уровня сигнала</p>

Android Wi-Fi signal mapping prototype.

- Package: `com.ffps.fwave`
- Minimum Android: API 31
- Target SDK: 35
- ARCore-based motion tracking with a live camera preview.
- Current Wi-Fi RSSI sampling at approximately 2 Hz.
- A local 2D plot of collected signal samples.

## Prototype 0.0.1 scope

This build is intended to validate ARCore tracking and RSSI collection on a Samsung S23.

1. Grant camera permission and allow ARCore to install/update if requested.
2. Wait until tracking starts.
3. Stand near the access point and tap **Я возле точки доступа**.
4. Walk slowly through the room.
5. Tap **Я возле точки доступа** again to finish the pass.
6. Tap it once more to start another pass.

The current prototype keeps data in memory for the lifetime of the app. It does not yet persist sessions, reconstruct wall geometry, or perform full SLAM loop-closure optimization. The plot shows collected samples in the local coordinate frame; it is a diagnostic view, not a finished heatmap.

## Build

Open with Android Studio or run `gradle :app:assembleDebug`.

Release builds are produced by GitHub Actions and signed with repository secrets:
`KEYSTORE_BASE64`, `KEY_ALIAS`, `KEYSTORE_PASSWORD`, `KEY_PASSWORD`.

A commit on `main` containing `[release vX.Y.Z]` or a pushed tag `vX.Y.Z` creates a signed release APK named `fWave-X.Y.Z.apk`.

Prototype build refreshed for release v0.0.1.

## 0.0.2 test changes

- ARCore display geometry is updated for the actual screen rotation and dimensions before each frame.
- Each pass aligns its heading to the first pass and applies a linear loop-closure correction when the user finishes at the same physical starting point.


## 0.1.0
- New measurement controls, saved history, JSON export, configurable wall corner completion, diagnostics and update check.

- BuildConfig generation enabled for the in-app version display.

## 0.1.1
- Refined map overlay layout, compact START/STOP button, lower-right camera preview and centered start instructions.


## 0.1.2

- Исправлено расположение и перетаскивание окна камеры, RSSI и системные отступы.
- Обновлены подсказки, меню, системная светлая/тёмная тема и диалоги.
- Улучшено отображение журнала диагностики.


## 0.2.0

- Полностью обновлена оболочка на Jetpack Compose и Material 3.
- Системная светлая/тёмная тема и динамические цвета Android 12+.
- Карта, ARCore-превью, RSSI, статистика, настройки, история и диагностика интегрированы в Compose-интерфейс.
- Измерительная логика ARCore, RSSI и построения стен сохранена.
