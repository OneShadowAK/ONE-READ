# Voice Models Guide — ONE READ

ONE READ keeps app binaries compact by downloading neural voice models on demand in **Voice Studio** from official **Sherpa-ONNX v1.13.8** releases.

> See the root engineering reference [../VOICE_MODELS.md](../VOICE_MODELS.md) for the complete 34-entry registry table and Linux benchmark numbers.

## Recommended Starter Voices

| Language | Female | Male | Approx. Download |
| :--- | :--- | :--- | :--- |
| **English (US)** | `Lessac (Int8)` | `Joe (Int8)` | ~21 MB each |
| **Hindi (हिन्दी)** | `Priyamvada (Int8)` | `Pratham (Int8)` | ~21 MB each |

## Other Supported Families
- **Matcha + Vocos** (`matcha-icefall-en_US-ljspeech`, `matcha-icefall-zh-en`) — ultra-fast CPU synthesis (~0.10 RTF on modern laptops). Shared `vocos-22khz-univ.onnx` dependency is downloaded automatically once and reused.
- **Kokoro** (`v0.19` English 11 speakers, `v1.1` multilingual ZH+EN) — high-quality neural voices (best on faster CPUs or with paragraph preloading).
- **Kitten Nano** (`v0.8` Int8) — compact 8-speaker English model.
- **Supertonic 3 Multilingual Int8** — 44.1 kHz, 31 languages including English & Hindi, 10 speaker styles.
- **Experimental (Opt-In)** — `ZipVoice` & `Pocket TTS` behind the **Show experimental models** toggle in Settings.

## Installation Safety & Repair
- Every download runs atomically: `QUEUED → DOWNLOADING (HTTP Range resume) → VERIFYING (SHA-256) → EXTRACTING → INSTALLING → READY`.
- If a model is missing a shared vocoder or dependency, ONE READ marks it `INCOMPLETE` (never falsely `READY`) and provides a one-click **Repair Missing Files** button without affecting other installed models.
