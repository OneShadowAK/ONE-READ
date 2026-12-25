# Changelog

## [1.0.0] - 2026-12-26

### Added
- **Open-Source Public Release (Apache-2.0)**: Published full source code at `https://github.com/OneShadowAK/ONE-READ` with `LICENSE`, `SECURITY.md`, comprehensive `docs/` user guides, and multi-platform releases via GitHub Actions (Node.js 24-native workflows).
- **Ed25519 Signed Auto-Update System (`:update-manager`)**: Added Bouncy Castle Ed25519 manifest signature verification (supporting Android API 26+, Linux, and Windows), SHA-256 binary integrity checks, SemVer downgrade rejection, `Update Center` in Settings, non-intrusive startup update prompts, Android certificate-verified `FileProvider` APK installer, Linux atomic `$APPIMAGE` replacement + relaunch, and Windows `.msi` handoff.
- **SQLite Migration `6.sqm` (v6 → v7)**: Persists `auto_check_updates`, `update_channel`, `dismissed_update_version`, and `last_update_check_ms` in `ReadingSettings`.
- **Production Packaging & Icons**: Added R8 shrinking + external release signing config for Android, multi-resolution `icon.ico` (`16x16`–`256x256`) and `icon.png` (`512x512`) for desktop, `scripts/build_linux_appimage.sh`, and first-launch user-space KDE Plasma desktop entry/icon integration (`LinuxDesktopIntegration`).
- **Independent Android System TTS Provider**: Added coexisting `Android System TTS` provider (`SystemTtsBackend`, `AndroidSystemTtsBackend`, `SystemTtsQueueManager`) alongside `ONE READ Offline TTS (Sherpa-ONNX)`.
  - Dynamically discovers installed Android TTS engines and voices, prioritizing installed offline voices (`en-us-x-tpd-local`, `en-us-x-tpc-local`, Samsung offline English male, other installed offline English voices) without hardcoding presence.
  - Persistent single `TextToSpeech` lifecycle reused across sentences, paragraphs, chapters, and previews.
  - Bounded 4-utterance `QUEUE_ADD` look-ahead, safe long-text splitting with preserved character offsets, non-blocking `playSilence` paragraph transition delay (`0–3000 ms`, default `0 ms`), `onRangeStart` word highlight sync + approximate fallback, Media3 lock-screen/notification bridge (`OneReadMediaService`), and dedicated diagnostics section.
- **SQLite Migration `5.sqm` (v5 → v6)**: Persists `speech_provider`, `system_tts_engine_package`, `system_tts_voice_id`, `system_tts_voice_name`, and `system_tts_locale` in `SpeechSettings`.
- **Separated Buffer & Supertonic 3 Diagnostics**: Separated pending synthesis jobs, active synthesis jobs, ready segments, buffered audio duration (`ms`), hardware underruns (`AudioTrack.getUnderrunCount()`), and per-segment monotonic trace timestamps (`TtsPipelineDiagnostics`), plus `12–18s` hysteresis look-ahead (`25s` ceiling, low-memory backoff) and `AndroidAudioPlayer` `THREAD_PRIORITY_AUDIO` ring-buffer tuning.

## [2.2.1] - 2026-11-29 (Internal Pre-Release Milestone)

### Fixed & Added (TTS Latency Investigation & Pipeline Architecture)
- Persistent pre-warm (`prewarmSelectedVoice`), incremental 4-paragraph initial queue slicing, compiled regex LRU cache in `PronunciationPipeline`, persistent `SourceDataLine` / `AudioTrack` reuse, and real-time `DiagnosticsScreen`.

## [2.2.0] - 2026-11-28 (Internal Pre-Release Milestone)

### Added & Fixed
- Atomic multi-dependency `ModelDownloadManager` (`QUEUED → DOWNLOADING → VERIFYING → EXTRACTING → INSTALLING → READY`), 34-entry verified Sherpa-ONNX v1.13.8 catalog, Matcha + `vocos-22khz-univ.onnx` repair, player Model+Voice selectors, Linux `java.sql` runtime fix, Windows portable packaging, and `.orbackup` v3 (`3.sqm`, `4.sqm`).

## [2.1.0] - 2026-11-28 (Internal Pre-Release Milestone)

### Added
- Simultaneous dual-layer Sentence + Word highlighting (`WordTokenMapper` + `WordTimingAligner`, `2.sqm`).

## [2.0.0] - 2026-11-28 (Internal Pre-Release Milestone)

### Added
- 6-category Speech & Playback Settings, 12-theme Reader Appearance Studio, Chinese Pinyin Pronunciation Studio, Plus (`+`) Rich Markdown Editor (`1.sqm`, `.orbackup` v2).

## [1.0.0-alpha] - 2026-11-28

### Added
- 7-module Kotlin Multiplatform architecture, document parsers (`TXT`, `MD`, `HTML`, `EPUB`, `PDF`, `DOCX`), offline Sherpa-ONNX v1.13.8 TTS, and initial `.orbackup` v1.
