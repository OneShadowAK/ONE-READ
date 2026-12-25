# Changelog — ONE READ Releases

All notable user-facing changes for official public releases of **ONE READ** are documented here.

---

## [1.0.0] — 2026-12-26 (Official First Stable Release)

### Highlights
- **Apache-2.0 Open Source & Signed Auto-Update**: Public source at `OneShadowAK/ONE-READ`, signed release binaries with `SHA256SUMS.txt` and Ed25519-verified `manifest.json` / `manifest.json.sig`, in-app **Update Center**, Android certificate-verified `FileProvider` APK updates, Linux AppImage with first-launch KDE Plasma desktop integration and atomic self-update, and Windows `.msi` / portable ZIP releases.
- **Cross-Platform Offline Reader**:
  - Continuous scrolling and paginated reading modes (single/two-page spreads, aspect-ratio presets, adjustable reading width and margins).
  - 12 built-in visual themes (Dark, Light, Black/OLED, Sepia, Mist, Sage, Azure, Blush, Lavender, Honey, Slate) plus System and custom color pickers.
  - Custom `.ttf` / `.otf` font import, Bold Reading Mode, font weights, line/paragraph/letter spacing, first-line indentation, and optional hyphenation.
  - Broad format support: `EPUB`, text-layer `PDF`, `TXT`, `Markdown`, `HTML`, `DOCX`, and Clipboard/Android Share.
- **Dual-Layer Highlighting**:
  - Simultaneous active-sentence background highlight and word-level foreground highlight synced to audio playback, with independent toggles, colors, opacity, corner radius, contrast, and auto-scroll.
- **Offline Audiobook Narration**:
  - **ONE READ Offline TTS (Sherpa-ONNX)** supporting downloadable verified voice models (`Piper VITS`, `Matcha + Vocos`, `Kokoro`, `Kitten`, `Supertonic 3`, and opt-in experimental models) across English and Hindi, WSOLA pitch adjustment, per-book voice overrides, and atomic multi-file download verification.
  - **Android System TTS** (Android only) supporting installed native engines and offline device voices, sequential utterance queuing, `onRangeStart` word highlighting where supported by the engine, and lock-screen / headset media controls.
  - Configurable **Paragraph Transition Delay** (`0–3000 ms`, default `0 ms`), chapter transition delay, sleep timer, and repeat controls.
- **Chinese Pinyin & Custom Pronunciation Dictionary**:
  - Global and per-book rules (Exact, Phrase, Whole-Word matching, JSON import/export) that adjust spoken synthesis input while keeping displayed text unchanged.
- **Built-In Document Editor & Portable Backups**:
  - `+` Creation menu (`New Text`, `Paste Text`, `Import Document`, `New Article`), multi-chapter Markdown editor with undo/redo, find/replace, autosave drafts, and `.orbackup` portable archive export/restore.
