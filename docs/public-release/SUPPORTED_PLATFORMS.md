# Supported Platforms & Hardware Guidance

**Read Your Way. Listen Naturally.**

| Platform | Architecture | Minimum Version | Packaging Target |
| :--- | :--- | :--- | :--- |
| **Android** | `arm64-v8a`, `armeabi-v7a` | Android 8.0 (API 26) | Standalone signed `.apk` |
| **Linux Desktop** | `x86_64` | Modern glibc Linux (`Arch Linux KDE Plasma`, Ubuntu, Fedora, etc.) with PipeWire or PulseAudio | Portable `AppImage` (with KDE desktop integration) / `.tar.gz` |
| **Windows Desktop** | `x64` (`AMD64`) | Windows 10 / 11 (64-bit) | Standalone Windows installer (when built in release pipeline) / portable ZIP |

---

## TTS Provider Support by Platform

| Provider | Android | Linux (`x86_64`) | Windows (`x64`) | Notes |
| :--- | :---: | :---: | :---: | :--- |
| **ONE READ Offline TTS (Sherpa-ONNX)** | Yes | Yes | Yes | Requires downloading chosen voice packages once in Voice Studio. Large transformer/diffusion voices (`Kokoro`, `Supertonic 3`) require stronger CPUs; lighter `Piper Int8` or `Matcha` voices work best on modest hardware. |
| **Android System TTS** | Yes | No | No | Uses Android's built-in `TextToSpeech` service and installed voices (e.g., Google offline or Samsung voices). Exact word-level `onRangeStart` callbacks depend on the selected Android engine; otherwise approximate timing is used. |

---

## Hardware & Document Notes

- **PDF Support**: ONE READ reads embedded digital text layers cleanly. Scanned image-only PDFs without a text layer are detected explicitly and are not OCR-processed.
- **CPU & Memory**: On 8 GB laptops and budget Android devices (`armeabi-v7a`), keeping single synthesis worker / `2–3` CPU threads and enabling **Low-Memory Mode** for large voices helps avoid thermal throttling and excessive RAM usage.
- **Voice Weights Not Bundled**: App downloads contain the reader, editor, and TTS runtime only; neural voice files are downloaded separately on demand inside Voice Studio so app packages remain small.
