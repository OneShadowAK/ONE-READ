# ONE READ — Testing & Verification Report

## 1. Automated Unit & Integration Test Suites

All Gradle offline unit and integration suites across every module pass (`BUILD SUCCESSFUL`):
```bash
./gradlew --no-daemon --max-workers=2 :core-database:jvmTest :document-engine:jvmTest :model-catalog:jvmTest :speech-engine:jvmTest :speech-engine:testDebugUnitTest :update-manager:jvmTest :shared:jvmTest
```

| Module | Test Suite | Tests | Skipped | Failures / Errors | Verified Scope |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `core-database` | `OneReadRepositoryTest` | 5 | 0 | 0 | SQLite persistence across reopen, cascade deletes, reading progress & settings persistence, lossless `1.sqm`–`6.sqm` migrations (v1 → v7) |
| `document-engine` | `DocumentEngineTest` | 7 | 0 | 0 | English & Hindi sentence splitting, TXT/MD/HTML/EPUB/DOCX/PDF parsing, scanned-PDF detection |
| `document-engine` | `PronunciationPipelineTest` | 3 | 0 | 0 | Reversible dictionary precedence (`BOOK > GLOBAL`), Whole-Word vs Phrase, footnote/instruction hiding, `WordTokenMapper` offsets for Pinyin & Hindi Devanagari |
| `model-catalog` | `ModelCatalogTest` | 4 | 0 | 0 | Curated 32-TTS + 2-dependency registry, multilingual `VoiceProfileResolver`, and `ModelFileInspector` |
| `model-catalog` | `ModelDownloadManagerTest` | 2 | 0 | 0 | Offline `HttpServer` integration test of atomic state machine (`QUEUED→DOWNLOADING→VERIFYING→EXTRACTING→INSTALLING→READY`), HTTP `Range` resume, SHA-256 verification, and isolated Matcha + Vocos repair |
| `shared` | `SharedCoreTest` | 6 | 0 | 0 | Pagination & spreads, `.orbackup` v1/v2/v3 export & restore, `DocumentEditorService` drafts/split/merge, HTML filtering |
| `update-manager` | `UpdateManagerTest` | 6 | 0 | 0 | SemVer 2.0.0 parsing/downgrade block, channel filter, OS/arch/package selector, Python-generated Ed25519 signature verification & tamper rejection, SHA-256 mismatch rejection, Android cert mismatch rejection, `minSupportedVersion` mandatory escalation |
| `speech-engine` | `SpeechEngineTest` | 9 | 0 | 0 | WAV LRU pruning, WSOLA pitch shift, `WordTimingAligner`, `AudiobookPlaybackController` lifecycle state machine, generation/epoch guards, per-book voice overrides, `TtsPipelineDiagnostics` |
| `speech-engine` | `GaplessPlaybackPerformanceTest` | 5 | 0 | 0 | Duration-based `12–18s` hysteresis band (`HYST_BENCH`), separated queue telemetry, multi-paragraph gapless PCM scheduling (`GAPLESS_BENCH medianGap=0ms p95Gap=0ms`) |
| `speech-engine` | `AndroidSystemTtsPipelineTest` | 6 | 0 | 0 | Deterministic fake-backend tests covering engine init reuse, dynamic priority sorting (`en-us-x-tpd-local` > `tpc-local` > Samsung offline EN male > offline EN > network), DB persistence across reopen, bounded `QUEUE_ADD` look-ahead, unique utterance IDs, `splitForSpeechLength`, pause/resume/rapid-skip/seek/chapter/voice flush, non-blocking `playSilence` paragraph delay, `onRangeStart` + error recovery, and zero Sherpa interference |
| `speech-engine` | `AndroidSherpaCallbackTest` | 2 | 0 | 0 | Android JNI callback signature compatibility (`SherpaAndroidTtsCallback`) for `armeabi-v7a` & `arm64-v8a` |

**Offline automated summary:** **61 total tests (`55` executed and passed, `6` property-gated live benchmarks skipped by default, `0` failures, `0` errors)**.

Gated live-model suites skipped in offline runs:
- `SherpaOnnxLiveBenchmarkTest`: 3 tests (enabled with `-DrunTtsBenchmark=true`, `-DrunPinyinAudioTest=true`, `-DrunExpandedVoiceEval=true`).
- `Supertonic3InvestigationTest`: 2 tests (enabled with `-DrunSupertonicMatrix=true`).
- `TtsLatencyDiagnosticTest`: 1 test (enabled with `-DrunLatencyDiag=true`).

---

## 2. Live Linux Host Benchmarks (Supertonic 3 & 7-Model Evaluation)

### Supertonic 3 Thread & Worker Matrix (`Supertonic3InvestigationTest`, `-DrunSupertonicMatrix=true`)
Executed `2/2` tests cleanly (`0` failures) on Arch Linux (`x86_64`, Intel Core i5-1135G7):
- **200-paragraph continuous run (`ST3_200P_LINUX`, `threads=3`, `workers=1`)**: `warmInit=1495ms`, `firstAudio=957ms`, `pending=0`, `ready=326`, `completed=326`, `bufAudioMs=1154821`, `starved=0`, `hwUnderruns=0`, `gaps=[0, 0, 0, 0, 0, 0]`, `rss=430.3 MB`.
- **Thread sweep (`workers=1`)**: `threads=1` RTF `0.358` (`99.3%` CPU), `threads=2` RTF **`0.235`** (`221.2%` CPU), `threads=3` RTF `0.280` (`337.6%` CPU), `threads=4` RTF `0.282` (`450.4%` CPU).
- **Worker sweep (`threads=2`)**: `workers=1` `aggRtf=0.244` / `592.2 MB` RSS, `workers=2` `aggRtf=0.230` / `843.3 MB` RSS, `workers=3` `aggRtf=0.227` / `1039.5 MB` RSS (`590%` CPU). Single synthesis worker remains default for balanced RAM/thermals.

---

## 3. Build & Packaging Verification

| Artifact | Command | Verified Size / Result |
| :--- | :--- | :--- |
| **Android Debug APK** | `./gradlew --no-daemon --max-workers=2 :androidApp:assembleDebug` | `86M` (`androidApp/build/outputs/apk/debug/androidApp-debug.apk`) |
| **Android Release APK (R8, Signed)** | `./gradlew --no-daemon --max-workers=2 :androidApp:assembleRelease` | `60M` (`androidApp/build/outputs/apk/release/androidApp-release.apk`, signed `0d571d41...a98b2`, includes `arm64-v8a` & `armeabi-v7a`) |
| **Linux Desktop App** | `./gradlew --no-daemon --max-workers=2 :desktopApp:createDistributable` | Runnable directory (`desktopApp/build/compose/binaries/main/app/OneRead`) |
| **Windows x64 Portable ZIP** | `./gradlew --no-daemon --max-workers=2 -PtargetOs=windows :desktopApp:packageWindowsPortable` | `111M` (`desktopApp/build/distributions/OneRead-1.0.0-windows-x64-portable.zip`) |

> **Honest Pending Verification Items Before `v1.0.0` Public Publish**:
> 1. **Physical Android (32-bit `armeabi-v7a` device)**: Device was disconnected from USB (`adb devices -l` empty) during recent builds; live device testing of **Android System TTS (`en-us-x-tpd-local`)**, updated Supertonic 3 tuning, release signing key upgrade flow, and `@Voice` comparison remain **pending physical hardware verification**.
> 2. **Linux AppImage & Windows Native Installer**: AppImage packaging (`appimagetool`) + KDE auto-integration and Windows native `.exe`/`.msi` runtime execution on Windows remain to be implemented/validated in Stage 3+.
