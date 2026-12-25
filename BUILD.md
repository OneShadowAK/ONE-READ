# ONE READ — Build & Development Guide

## Prerequisites

### Common
- **JDK**: OpenJDK 17 or 21 (builds target JVM 17 bytecode)
- **Gradle Wrapper**: Included (`./gradlew`, configured for Gradle 8.13)
- **Sherpa-ONNX v1.13.8 Binaries**: Large `.aar` / `.jar` binary dependencies (`66 MB` total across Android, JVM, Linux x64, and Windows x64) are **excluded from Git** and restored automatically from official `k2-fsa/sherpa-onnx` v1.13.8 releases using SHA-256 verification:
  ```bash
  ./scripts/fetch_sherpa_onnx.sh
  ```
  All checksums are pinned in `third_party/maven/SHA256SUMS` and Maven `.pom` files are tracked in Git.
- **Memory Recommendation (7.5–8 GB RAM hosts)**: Pass `--no-daemon --max-workers=2` and run one Gradle invocation at a time.

### Android
- Android SDK Platform 36 (`compileSdk = 36`, `targetSdk = 36`, `minSdk = 26`) via `ANDROID_HOME` or local `local.properties` (`sdk.dir=...`, excluded from Git).

### Arch Linux (KDE Plasma)
- OpenJDK 17 or 21 (`jdk21-openjdk` / `jdk17-openjdk`)
- PipeWire / PulseAudio (`pipewire-pulse` or `pulseaudio`) for `javax.sound.sampled` audio output
- Standard fonts (`noto-fonts`, `noto-fonts-cjk`, Devanagari via `Noto Sans Devanagari` / `Noto Serif Devanagari`)

### Windows x64
- **Portable ZIP build (cross-built cleanly on Linux or Windows)**: Produces `OneRead-1.0.0-windows-x64-portable.zip` bundling `sherpa-onnx-native-win-x64-1.13.8.jar`, `skiko-awt-runtime-windows-x64`, `sqlite-jdbc`, and `OneRead.bat`.
- **Native `.msi` / `.exe` installer**: Configured in `desktopApp/build.gradle.kts` (`TargetFormat.Msi`, `TargetFormat.Exe`); built on a Windows x64 host with WiX Toolset / `jpackage`.

---

## Build & Test Commands

### 1. Run Offline Unit & Integration Tests
```bash
./gradlew --no-daemon --max-workers=2 :core-database:jvmTest :document-engine:jvmTest :model-catalog:jvmTest :speech-engine:jvmTest :speech-engine:testDebugUnitTest :update-manager:jvmTest :shared:jvmTest
```

### 2. Run Live Sherpa-ONNX Evaluations (Requires Network Access)
```bash
./gradlew --no-daemon --max-workers=2 :speech-engine:jvmTest -DrunExpandedVoiceEval=true --tests "*evaluates expanded v1_13_8 catalogue with standardized 8-part corpus"
./gradlew --no-daemon --max-workers=2 :speech-engine:jvmTest -DrunTtsBenchmark=true --tests "com.oneread.speech.SherpaOnnxLiveBenchmarkTest"
./gradlew --no-daemon --max-workers=2 :speech-engine:jvmTest -DrunPinyinAudioTest=true --tests "com.oneread.speech.SherpaOnnxLiveBenchmarkTest"
./gradlew --no-daemon --max-workers=2 :speech-engine:jvmTest -DrunSupertonicMatrix=true --tests "com.oneread.speech.Supertonic3InvestigationTest"
```

### 3. Build Android APKs (R8 + Production Release Signing)
Release signing reads from environment variables (`ONEREAD_KEYSTORE_PATH`, `ONEREAD_KEYSTORE_PASSWORD`, `ONEREAD_KEY_ALIAS`, `ONEREAD_KEY_PASSWORD`) or external `keystore.properties`, falling back to debug signing only when no release keystore is configured locally.
```bash
./gradlew --no-daemon --max-workers=2 :androidApp:assembleDebug :androidApp:assembleRelease
```
Outputs:
- `androidApp/build/outputs/apk/debug/androidApp-debug.apk`
- `androidApp/build/outputs/apk/release/androidApp-release.apk`

### 4. Run or Package Desktop App (Arch Linux KDE Plasma)
```bash
./gradlew :desktopApp:run --no-daemon --max-workers=2
./scripts/build_linux_appimage.sh 1.0.0
```
Outputs:
- Runnable bundle: `desktopApp/build/compose/binaries/main/app/OneRead/bin/OneRead`
- Portable AppImage (with first-launch KDE Plasma integration & self-update): `dist/one-read-v1.0.0-linux-x86_64.AppImage`
- Portable tarball: `dist/one-read-v1.0.0-linux-x64.tar.gz`

### 5. Build Windows x64 Portable Package & Native Installer
```bash
./gradlew --no-daemon --max-workers=2 -PtargetOs=windows :desktopApp:packageWindowsPortable
```
Output:
- `desktopApp/build/distributions/OneRead-1.0.0-windows-x64-portable.zip`

On Windows x64 (uses `desktopApp/src/jvmMain/resources/icon.ico`):
```bat
gradlew.bat --no-daemon --max-workers=2 -PtargetOs=windows :desktopApp:packageExe :desktopApp:packageMsi
```

### 6. Generate Signed Release Manifest (CI & Release Maintainers)
```bash
python3 scripts/generate_signed_manifest.py \
  --version 1.0.0 \
  --artifacts-dir ./dist \
  --out-dir ./dist \
  --repo OneShadowAK/ONE-READ \
  --private-key-file /path/to/update_ed25519.key
```
Generates `manifest.json`, `manifest.json.sig` (raw Base64 Ed25519 signature over `manifest.json` bytes), and `SHA256SUMS.txt`.
