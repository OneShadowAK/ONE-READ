# ONE READ

**Read Your Way. Listen Naturally.**

ONE READ is an offline-first ebook reader, document editor, and audiobook player for **Android**, **Linux desktop**, and **Windows desktop**. Open your own books and documents privately with zero mandatory accounts, zero ads, and full customization for visual reading and spoken narration.

---

## Key Features

- **Offline-First & Private**: All books, reading progress, bookmarks, notes, pronunciation rules, and backups remain stored locally on your device.
- **Flexible Reader**:
  - Switch between **Continuous Scrolling** (with auto-scroll and active-sentence centering) and **Paginated** reading (with single or two-page desktop spreads and aspect-ratio presets).
  - Choose from **12 built-in color themes** (Dark, Light, Black/OLED, Sepia, Mist, Sage, Azure, Blush, Lavender, Honey, Slate) plus System and Custom palettes.
  - Customize system, serif, sans-serif, Devanagari/bilingual fonts, or import your own `.ttf` / `.otf` fonts; adjust size, weight, Bold Reading Mode, margins, line height, letter spacing, indentation, and hyphenation.
  - **Dual-Layer Highlighting**: Keep the entire spoken sentence highlighted while moving an independent word-level highlight cleanly across the original text, with customizable colors, opacity, corner radius, and contrast.
- **Audio Narration & Voice Control**:
  - **ONE READ Offline TTS (Sherpa-ONNX)**: Download individual neural voices on demand across **Piper VITS**, **Matcha + Vocos**, **Kokoro**, **Kitten**, and **Supertonic 3**, supporting English and Hindi plus per-book voice preferences, speed, and duration-preserving pitch adjustment.
  - **Android System TTS (Android only)**: Use installed native Android text-to-speech engines and offline system voices (such as Google offline voices like `en-us-x-tpd-local` or Samsung TTS when installed on your device), with sequential utterance queuing, `onRangeStart` word highlighting when supported by the engine, and configurable paragraph pauses (`0–3000 ms`).
  - **Chinese Pinyin & Custom Pronunciation Dictionary**: Transform spoken pronunciation (e.g., novel names and cultivation terms) globally or per book while leaving displayed text untouched.
- **Built-In Document Editor & Library Tools**:
  - Create or paste notes and multi-chapter documents directly via the **`+`** menu (`New Text`, `Paste Text`, `Import Document`, `New Article`) with rich Markdown formatting, undo/redo, find/replace, autosave drafts, and chapter management.
- **Portable Backups (`.orbackup`)**: Export and restore your library metadata, progress, bookmarks, notes, collections, dictionaries, and settings across Android, Linux, and Windows.

---

## Supported Document Formats

| Format | Support Notes |
| :--- | :--- |
| **EPUB** | Chapters, table of contents, cover artwork, metadata |
| **PDF** | Text-layer extraction with page numbers (scanned image-only PDFs without a text layer do not include built-in OCR) |
| **TXT** | UTF-8, UTF-16, and Windows-1252 text files with chapter/paragraph detection |
| **Markdown (`.md`)** | Headings, lists, blockquotes, code blocks, and round-trip editing |
| **HTML** | Article cleanup with optional navigation/ad stripping and start-from-first-heading |
| **DOCX** | Word document paragraphs and metadata |
| **Clipboard & Share** | Paste directly or send text/documents into ONE READ on Android |

---

## Platform-Specific TTS Notes

- **Android (`arm64-v8a` & `armeabi-v7a`, Android 8.0+)**: Supports both downloadable **Sherpa-ONNX** neural voices and your device's installed **Android System TTS** engines. Background playback integrates with system media notifications, audio focus, and wired/Bluetooth headset buttons. Larger models (such as Kokoro or 44.1 kHz Supertonic 3) depend heavily on CPU speed; lighter Piper `Int8` voices or local Android System voices are recommended for older 32-bit devices.
- **Linux Desktop (`x86_64`)**: Uses downloadable offline **Sherpa-ONNX** neural models via PipeWire/PulseAudio/ALSA audio output. Native Android System TTS does not apply on desktop.
- **Windows Desktop (`x86_64`)**: Uses downloadable offline **Sherpa-ONNX** neural models via standard Windows audio drivers. Native Android System TTS does not apply on desktop.

---

## Downloads, Installation & Updates

- Official installers and checksums are published at [OneShadowAK/ONE-READ Releases](https://github.com/OneShadowAK/ONE-READ/releases/latest) (and mirrored/indexed at `OneShadowAK/ONE-READ-Releases`).
- Full source code (Apache-2.0): https://github.com/OneShadowAK/ONE-READ
- See [INSTALLATION.md](INSTALLATION.md) for platform setup and KDE Plasma desktop integration.
- See [UPDATE_GUIDE.md](UPDATE_GUIDE.md) for automatic update checks, Ed25519 verification, and upgrade behavior.
- See [SUPPORTED_PLATFORMS.md](SUPPORTED_PLATFORMS.md) for OS/architecture requirements.
- See [PRIVACY.md](PRIVACY.md) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for data and licensing details.

## Support & Bug Reports

Please report bugs, compatibility notes, or feature feedback at:
https://github.com/OneShadowAK/ONE-READ/issues
