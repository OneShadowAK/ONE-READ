# ONE READ — Architecture

## 1. Module Dependency Graph

```text
androidApp ──┐
             ├──▶ shared ──┬──▶ speech-engine ──┬──▶ model-catalog ──▶ core-database
desktopApp ──┘             │                    └──▶ document-engine ──▶ core-database
                           ├──▶ update-manager (Ed25519 + SHA-256 via Bouncy Castle)
                           ├──▶ document-engine ──▶ core-database
                           ├──▶ model-catalog ──▶ core-database
                           └──▶ core-database
```

All platform-specific APIs (`android.*`, `android.speech.tts.TextToSpeech`, `javax.sound.*`, `pdfbox-android` vs `pdfbox` 3.x, Sherpa-ONNX Android AAR vs Linux/Windows native JNI JARs, XDG/Windows/Android directories, font file `Typeface` loading) are isolated behind `expect`/`actual` classes or module interfaces. Shared desktop code has zero Android dependencies.

## 2. Technology Stack

| Layer | Technology | Rationale |
| :--- | :--- | :--- |
| **Language & Concurrency** | Kotlin Multiplatform 2.2.21, Coroutines & Flow | Single shared domain/UI codebase for Android, Linux JVM, and Windows JVM |
| **UI** | Compose Multiplatform 1.9.3 + Material 3 | Native Skia rendering on Linux (X11/Wayland), Windows, and Android Canvas; 12 themes + System + Custom; imported `.ttf`/`.otf` fonts |
| **Persistence** | SQLDelight 2.1.0 + SQLite (WAL + FK, v7 schema + `1.sqm`–`6.sqm`) | Compile-time verified SQL, lossless migrations v1→v7, reactive Flow queries; desktop builds bundle `java.sql` module |
| **Auto-Update & Verification** | `:update-manager` + Bouncy Castle `bcprov-jdk18on:1.80` (Ed25519) | Cross-platform raw-byte Ed25519 manifest signature check (works on Android API 26+, Linux, Windows) + SHA-256 binary digest & Android signing cert verification |
| **Offline Neural TTS** | Sherpa-ONNX v1.13.8 (`VITS-Piper`, `Matcha + Vocos`, `Kokoro`, `Kitten`, `Supertonic 3`, `ZipVoice`, `Pocket TTS`) | Self-contained `espeak-ng-data/` phonemization + multi-file ONNX synthesis offline on CPU |
| **Android Native System TTS** | `SystemTtsBackend` / `AndroidSystemTtsBackend` / `SystemTtsQueueManager` | Optional independent Android provider wrapping a persistent `TextToSpeech` instance with dynamic engine/voice discovery, `QUEUE_ADD` bounded look-ahead (`4` utterances), long-text splitting, `playSilence` paragraph delays, and `onRangeStart` word highlighting |
| **DSP Audio** | `AudioDspProcessor` (WSOLA overlap-add pitch shifter) | Duration-preserving pitch scaling (`0.70x–1.45x`), trailing pauses, trailing natural-silence measurement, volume normalization, chapter chime |
| **Android Audio & Sensors** | AndroidX Media3 (`MediaSessionService`), persistent `AudioTrack` + `AudioManager` focus/ducking, `SensorManager`, `AudioDeviceCallback` | Background playback, lock-screen/headset controls, audio focus recovery, shake gesture, screen-on auto-pause (`OneReadMediaService` shared cleanly across both Sherpa-ONNX and Android System TTS) |
| **Desktop Audio** | `javax.sound.sampled.SourceDataLine` (`LinuxJvmAudioPlayer`) | Direct PCM output via PipeWire/PulseAudio/ALSA (Linux) and WASAPI/DirectSound Java Sound mixer (Windows) |
| **PDF Parsing** | `pdfbox-android` 2.0.27.0 (Android), `pdfbox` 3.0.8 (Desktop) | Temp-file-backed paged extraction; explicit scanned-PDF detection |
| **EPUB / HTML / MD / DOCX** | `ZipFile` + `JSoup` 1.18.3, `CommonMark` 0.27.0, streaming `SAXParser` | Lightweight, bounded-memory parsing shared via `commonJvmMain` |

## 3. Data & Storage Architecture

### Storage Locations
- **Android**:
  - Database: `context.getDatabasePath("one-read.db")`
  - Imported copies, covers & fonts: `filesDir/books/`, `filesDir/covers/`, `filesDir/fonts/`
  - Voice models & shared dependencies: `filesDir/models/` (including `_shared_deps/`)
  - Audio WAV cache: `cacheDir/tts_audio/`
  - External imports: Android Storage Access Framework (`OpenDocument`), copied safely to app-private `books/` / `fonts/`.
- **Arch Linux**:
  - XDG Data (`$XDG_DATA_HOME/one-read`, default `~/.local/share/one-read`): `one-read.db`, `books/`, `covers/`, `fonts/`, `models/`, `backups/`
  - XDG Cache (`$XDG_CACHE_HOME/one-read/tts_audio`, default `~/.cache/one-read/tts_audio`)
- **Windows x64**:
  - Data (`%LOCALAPPDATA%\ONE READ`, falling back to `%APPDATA%\ONE READ` or `%USERPROFILE%\AppData\Local\ONE READ`): `one-read.db`, `books/`, `covers/`, `fonts/`, `models/`, `backups/`
  - Cache (`%LOCALAPPDATA%\ONE READ\Cache\tts_audio`): synthesized WAV cache

### SQLite Migrations (`1.sqm` → `6.sqm`, Schema v7)
- **`1.sqm` (v1 → v2)**: Preserves v1 user data; adds extended Reader/Appearance columns plus `SpeechSettings`, `RepeatConfiguration`, `SleepTimerConfiguration`, `VoiceConfiguration`, `VoiceFavorites`, `PronunciationDictionary`, `PronunciationEntry`, `EditorDocument`, `EditorChapter`, and `TextDraft`.
- **`2.sqm` (v2 → v3)**: Adds dual-layer sentence + word highlight customization columns to `ReadingSettings` and `SpeechSettings`.
- **`3.sqm` (v3 → v4)**: Adds `BookVoicePreference` table (optional per-book model/speaker overrides), adds `missing_dependencies` & `active_stage_detail` to `ModelRegistry`, and adds pre-synthesis/concurrency toggles to `ReadingSettings`.
- **`4.sqm` (v4 → v5)**: Adds `continuous_narration_mode` (default `1`) and resets untouched legacy default pause timers to `0 ms`.
- **`5.sqm` (v5 → v6)**: Adds `speech_provider` (default `'SHERPA_ONNX'`), `system_tts_engine_package`, `system_tts_voice_id`, `system_tts_voice_name`, and `system_tts_locale` to `SpeechSettings`.
- **`6.sqm` (v6 → v7)**: Adds `auto_check_updates`, `update_channel`, `dismissed_update_version`, and `last_update_check_ms` to `ReadingSettings`.

## 4. Speech Providers, Model Installation & Playback State Machines

### Atomic Multi-Dependency Installer (`ModelDownloadManager`)
```text
QUEUED ─▶ DOWNLOADING (HTTP Range resume + premature-EOF check)
       ─▶ VERIFYING (SHA-256 against VerifiedModelCatalog)
       ─▶ EXTRACTING (clean staging dir: .staging/<modelId>)
       ─▶ INSTALLING (resolve shared deps e.g. vocos-22khz-univ.onnx → validate via ModelFileInspector → atomic move)
       ─▶ READY (or INCOMPLETE with missing_dependencies + one-click Repair Missing Files, or ERROR)
```

### Authoritative Playback Lifecycle (`AudiobookPlaybackController`)
- **States (`PlaybackLifecycleState`)**: `IDLE → LOADING → BUFFERING → PLAYING ⇄ PAUSED → STOPPING → STOPPED` (plus `ERROR`).
- **Coexisting Providers (`SpeechProvider`)**:
  - **`SHERPA_ONNX`**: Persistent `OfflineTts` engine, lock-free residency check, bounded `1..3` synthesis worker support (default `1` worker, `2–3` threads), duration-based adaptive look-ahead hysteresis (`8s` min / `12–18s` normal band / `25s` max ceiling with low-memory backoff), persistent `AudioTrack` (`THREAD_PRIORITY_AUDIO`, `~1.0s` buffer) on Android, and persistent `SourceDataLine` on Desktop.
  - **`ANDROID_SYSTEM_TTS`**: Android-only provider powered by `SystemTtsQueueManager` + `AndroidSystemTtsBackend`. Maintains a single persistent `TextToSpeech` instance, splits inputs exceeding `maxSpeechInputLength()`, submits up to `4` sequential `QUEUE_ADD` utterances with unique IDs (`or_u:...`), uses non-blocking `playSilence()` for configured paragraph delays (`0–3000 ms`, default `0 ms`), tracks `onRangeStart` word offsets (or clear `ACOUSTIC_APPROXIMATE` fallback when unsupported), and syncs with `OneReadMediaService`.
- **Separated Diagnostics (`TtsPipelineDiagnostics`)**: Tracks `pendingSynthesisJobs`, `currentlySynthesizingJobs`, `completedAudioSegments`, `readyToPlaySegments`, `totalBufferedAudioMs`, hardware underruns, queue starvations, and System TTS inter-utterance gap percentiles (`avg`, `median`, `p95`, `max`) separately from artificial paragraph delay and engine synthesis latency.

## 5. Reversible Pronunciation & Dual-Layer Highlighting

1. **Reversible Display Separation**: Paragraph text and original sentence/word character offsets (`WordToken`) are computed before text normalization or pronunciation dictionary substitution so visual highlighting stays aligned across Chinese Pinyin names (`Qin Ming`, `Li Weiyi`) and Hindi Devanagari text for both Sherpa-ONNX and Android System TTS.
2. **Per-Paragraph Recomposition Isolation**: `ReaderScreen` renders simultaneous rounded-rectangle Sentence + Word highlights only inside the active paragraph without recomposing the entire document.

## 6. Built-in Editor & Portable Backup (`.orbackup` v3)

- **Portable Backup (`.orbackup` v3)**: ZIP archive containing `manifest.json` (`version = 3`, backwards-compatible with `v1` and `v2`) serializing books, progress, bookmarks, notes, collections, reading/speech settings, voice configs/favorites, per-book voice overrides, pronunciation dictionaries/entries, editor documents/chapters/drafts, and optional source/cover/model payloads verified by `contentHash`.
