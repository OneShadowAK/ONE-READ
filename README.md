# ONE READ

**Read Your Way. Listen Naturally.**

ONE READ is a personal, offline-first reading, writing, and audiobook application built with Kotlin Multiplatform and Compose Multiplatform for **Android**, **Linux desktop (Arch Linux KDE Plasma)**, and **Windows desktop (x64)**.

## Core Principles

- **100% Personal & Offline-First**: No mandatory accounts, no backend servers, no ads, and no analytics or telemetry.
- **Read Your Way**: Continuous scrolling (auto-scroll & sentence centering) or paginated single/two-page spreads, aspect-ratio presets (`9:16`, `16:9`, `16:10`, `4:3`, `Custom`), 12 curated themes + System + Custom colors, custom `.ttf`/`.otf` font import, Bold Reading Mode, hyphenation control, full Devanagari/Hindi Unicode rendering, and simultaneous dual-layer sentence + word highlighting.
- **Listen Naturally (Coexisting Dual Providers)**:
  - **ONE READ Offline TTS (Sherpa-ONNX v1.13.8)**: Self-contained offline neural synthesis (`VITS-Piper`, `Matcha + Vocos`, `Kokoro`, `Kitten`, `Supertonic 3`, plus experimental `ZipVoice` & `Pocket TTS`) across English and Hindi, WSOLA duration-preserving pitch scaling (`0.70x–1.45x`), per-book voice overrides, reversible **Chinese Pinyin & Pronunciation Dictionary** pipeline, bounded adaptive look-ahead, and persistent audio output.
  - **Android System TTS**: Optional native Android `TextToSpeech` provider supporting installed local engines (such as Google `en-us-x-tpd-local` / `en-us-x-tpc-local` or Samsung TTS), bounded sequential `QUEUE_ADD` scheduling, `onRangeStart` word highlighting (with clear approximate fallback), non-blocking `playSilence` paragraph delays, and Media3 lock-screen/headset integration.
- **Write & Edit Anywhere**: Built-in Plus (`+`) menu (`New Text`, `Paste Text`, `Import Document`, `New Article`) and multi-chapter Rich Markdown Editor with undo/redo, find/replace, autosave draft recovery, chapter split/merge/reorder, and Library sync preserving reading progress.
- **Cross-Platform Transfer**: Portable `.orbackup` v3 archives (backwards-compatible with v1 & v2) moving library metadata, reading progress, bookmarks, notes, collections, voice configs, per-book voice overrides, pronunciation dictionaries, and editor documents/drafts between Android, Linux, and Windows.
- **Cryptographically Signed Auto-Update**: Built-in **Update Center** fetching `manifest.json` + `manifest.json.sig` from GitHub Releases, verifying Ed25519 signatures (via Bouncy Castle on Android API 26+, Linux, and Windows) and SHA-256 digests before launching verified platform installers (Android certificate-checked `FileProvider` APK installer, Linux atomic `$APPIMAGE` replacement, Windows `.msi` handoff).

## Repository Layout & Setup

- Restore Sherpa-ONNX v1.13.8 binaries (SHA-256 verified against `third_party/maven/SHA256SUMS`):
  ```bash
  ./scripts/fetch_sherpa_onnx.sh
  ```
- `core-database` — SQLDelight local SQLite **v7** schema (`1.sqm`–`6.sqm`), repository, Android/Linux/Windows/macOS storage paths.
- `document-engine` — Format parsers (`EPUB`, `PDF`, `TXT`, `MD`, `HTML`, `DOCX`), lazy chapter loading, language detection, English/Hindi sentence segmentation, reversible `PronunciationPipeline`, `WordTokenMapper`, and `PinyinTestCorpus`.
- `model-catalog` — Verified 34-entry Sherpa-ONNX registry (2 vocoder dependencies + 32 TTS entries), atomic multi-dependency downloader with HTTP `Range` resume & SHA-256 verification.
- `speech-engine` — Sherpa-ONNX v1.13.8 JNI wrappers (Android & Linux/Windows JVM), `AndroidSystemTtsBackend`, `SystemTtsQueueManager`, `AudioDspProcessor`, `WordTimingAligner`, `AndroidMedia3AudioPlayer`, `LinuxJvmAudioPlayer`, `AudiobookPlaybackController`, and `TtsPipelineDiagnostics`.
- `update-manager` — Shared Ed25519 + SHA-256 verified update engine, SemVer 2.0.0 comparator, HTTPS redirect-safe transport, and asset selector.
- `shared` — Compose Multiplatform UI, Reader, Speech Settings, Reader Appearance Studio, Pronunciation Studio, Voice Studio, Rich Text Editor, Diagnostics Screen, Update Center, `.orbackup` v3 manager, and MVVM controller.
- `androidApp` — Android app, Adaptive icon, Splash screen, SAF pickers, shake/screen-on/headset listeners, `FileProvider` update installer, R8 shrinking, production release signing, and Media3 `MediaSessionService`.
- `desktopApp` — Compose Desktop app for Linux and Windows x64, shortcuts, icons (`icon.png`/`icon.ico`), first-launch KDE Plasma desktop integration, AppImage self-update, and packaging scripts.

## Documentation

- **User & Release Guides**: [docs/INSTALLATION.md](docs/INSTALLATION.md) · [docs/USER_GUIDE.md](docs/USER_GUIDE.md) · [docs/VOICE_MODELS.md](docs/VOICE_MODELS.md) · [docs/AUTO_UPDATE_AND_SECURITY.md](docs/AUTO_UPDATE_AND_SECURITY.md) · [docs/FAQ_AND_TROUBLESHOOTING.md](docs/FAQ_AND_TROUBLESHOOTING.md)
- **Public Notices & Policies**: [docs/public-release/SUPPORTED_PLATFORMS.md](docs/public-release/SUPPORTED_PLATFORMS.md) · [docs/public-release/PRIVACY.md](docs/public-release/PRIVACY.md) · [docs/public-release/THIRD_PARTY_NOTICES.md](docs/public-release/THIRD_PARTY_NOTICES.md) · [docs/public-release/UPDATE_GUIDE.md](docs/public-release/UPDATE_GUIDE.md)
- **Engineering & Security**: [ARCHITECTURE.md](ARCHITECTURE.md) · [BUILD.md](BUILD.md) · [TESTING.md](TESTING.md) · [VOICE_MODELS.md](VOICE_MODELS.md) · [CHANGELOG.md](CHANGELOG.md) · [SECURITY.md](SECURITY.md) · [LICENSE](LICENSE)
- **Official Releases**: https://github.com/OneShadowAK/ONE-READ/releases/latest
