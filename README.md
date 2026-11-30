# fWave

Android Wi-Fi signal mapping prototype.

- Package: `com.ffps.fwave`
- Minimum Android: API 31
- Target: API 35
- ARCore-based motion tracking and Wi-Fi RSSI sampling.

## Build

Open with Android Studio or run `./gradlew assembleDebug`.

Release builds are produced by GitHub Actions and signed with repository secrets:
`KEYSTORE_BASE64`, `KEY_ALIAS`, `KEYSTORE_PASSWORD`, `KEY_PASSWORD`.
