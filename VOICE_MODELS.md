# ONE READ — Voice Models & Multi-Engine Comparison

ONE READ uses **Sherpa-ONNX v1.13.8** for 100% offline, CPU-only neural speech synthesis across **Piper VITS**, **Matcha + Vocos**, **Kokoro**, **Kitten Nano**, **Supertonic 3**, and optional Experimental **ZipVoice / Pocket TTS** models. Models are **not** bundled inside the APK or desktop packages; users download only desired voices in **Voice Studio**, with cryptographic SHA-256 verification against official `k2-fsa/sherpa-onnx` releases (`34` curated entries verified at `0` mismatches against GitHub Releases API).

> **Why Sherpa-ONNX v1.13.8?**
> Sherpa-ONNX v2.0+ removed built-in `espeak-ng` phonemization from `OfflineTts` (`--vits-data-dir` ignored). Pinning `v1.13.8` preserves self-contained offline English and Devanagari Hindi phonemization via `espeak-ng-data/` on Android, Linux, and Windows without requiring external OS binaries.

---

## Verified Curated Model Catalog

### Shared Vocoder Dependencies (Auto-Resolved & Shareable)
| Dependency ID | Archive / File | Size | Used By | Notes |
| :--- | :--- | :--- | :--- | :--- |
| `vocos-22khz-univ` | `vocos-22khz-univ.onnx` | 53.88 MB (51.39 MiB) | `matcha-icefall-en_US-ljspeech`, `matcha-icefall-zh-en` | Stored under `_shared_deps/vocos-22khz-univ/` and automatically repaired if missing |
| `vocos-24khz` | `vocos_24khz.onnx` | 54.16 MB (51.65 MiB) | Experimental ZipVoice | Stored under `_shared_deps/vocos-24khz/` |

### Default Recommended Models (`Int8` — Low Memory & Modest Hardware)
| Model ID | Engine | Language | Narrator Profile | Download Size | License | Notes |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `vits-piper-en_US-lessac-medium-int8` | Piper VITS | `en-US` | Female (`Lessac`) | 20.97 MB | MIT | Preserved default US female voice |
| `vits-piper-en_US-joe-medium-int8` | Piper VITS | `en-US` | Male (`Joe`) | 21.23 MB | MIT | Default US male voice |
| `vits-piper-hi_IN-priyamvada-medium-int8` | Piper VITS | `hi-IN` | Female (`Priyamvada`) | 21.10 MB | MIT | Default Hindi female Devanagari voice |
| `vits-piper-hi_IN-pratham-medium-int8` | Piper VITS | `hi-IN` | Male (`Pratham`) | 20.99 MB | MIT | Default Hindi male Devanagari voice |

### Expanded Curated Registry (`32` TTS Models)
- **Piper VITS US & UK Single-Speaker (`Int8`)**: `lessac-high-int8` (35.0 MB), `kristin` (20.9 MB), `amy` (21.0 MB), `hfc_female`, `cori-medium` & `cori-high`, `alba`, `jenny_dioco`, `ryan-medium` & `ryan-high`, `john`, `norman`, `hfc_male`, `alan` (UK Male).
- **Piper VITS Multi-Speaker Collections**: `vits-piper-en_US-libritts_r-medium-int8` (904 speakers), `vits-piper-en_GB-vctk-medium-int8` (109 UK speakers), `vits-vctk` (109 UK FP32 speakers).
- **Matcha + Vocos Flow-Matching**: `matcha-icefall-en_US-ljspeech` (76.8 MB + shared `vocos-22khz-univ.onnx`), `matcha-icefall-zh-en` (79.0 MB + shared `vocos-22khz-univ.onnx`).
- **Kokoro**: `kokoro-int8-en-v0_19` (11 documented EN speakers: `af`, `af_bella`, `af_nicole`, `af_sarah`, `af_sky`, `am_adam`, `am_michael`, `bf_emma`, `bf_isabella`, `bm_george`, `bm_lewis`), `kokoro-int8-multi-lang-v1_1` (bilingual ZH+EN speakers).
- **Kitten Nano**: `kitten-nano-en-v0_8-int8` (31.2 MB, 8 documented EN speakers: `expr-voice-2-m/f` through `expr-voice-5-m/f`).
- **Supertonic 3 Multilingual Int8**: `sherpa-onnx-supertonic-3-tts-int8-2026-05-11` (BigScience Open RAIL-M, 31 supported languages including `en` and `hi`, 10 speaker styles `sid 0..9`, 44.1 kHz output).
- **Hindi Int8 & Desktop FP32**: `priyamvada`, `pratham`, `rohan` (`Int8`), plus FP32 desktop variants (`lessac-medium`, `priyamvada-medium`, `pratham-medium`).
- **Experimental (Opt-In Toggle)**: `sherpa-onnx-zipvoice-distill-int8-zh-en-emilia` (`ZIPVOICE` + `vocos_24khz.onnx`) and `sherpa-onnx-pocket-tts-int8-2026-01-26` (`POCKET`, reference-audio-capable).

---

## Live Standardized 8-Part Sherpa-ONNX v1.13.8 Evaluation Results

Measured live end-to-end via `SherpaOnnxLiveBenchmarkTest` (`-DrunExpandedVoiceEval=true`, `numThreads = 2`, Arch Linux · Intel Core i5-1135G7 · 7.5 GiB RAM) across the 8-part test corpus (natural prose, dialogue, long-form novel prose, numbers/punctuation/abbreviations, multilingual/Pinyin names, Hindi Devanagari prose where applicable, speed scaling `0.85x/1.25x/1.5x`, and 5 consecutive paragraphs):

| Voice Model (`sid`) | Engine | Disk On-Disk | Load Time | RSS Delta | Sample Rate | First-Synth | Overall Corpus RTF | 5-Para Seq RTF |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Piper US Lessac (`0`, F)** | `VITS_PIPER` | 34.9 MB | 3,693 ms | +255.7 MB | 22,050 Hz | 2,187 ms | **0.499** | **0.465** |
| **Piper US Joe (`0`, M)** | `VITS_PIPER` | 34.9 MB | 3,101 ms | +184.5 MB | 22,050 Hz | 2,199 ms | **0.539** | **0.474** |
| **Piper UK Alan (`0`, M)** | `VITS_PIPER` | 35.0 MB | 3,708 ms | +163.7 MB | 22,050 Hz | 2,481 ms | **0.504** | **0.494** |
| **Matcha LJSpeech + Vocos (`0`)** | `MATCHA` | 139.3 MB | 2,977 ms | +148.8 MB | 22,050 Hz | 810 ms | **0.123** | **0.095** |
| **Kokoro EN v0.19 (`0`, `af`)** | `KOKORO` | 150.6 MB | 1,793 ms | +291.8 MB | 24,000 Hz | 13,509 ms | 2.742 | 2.565 |
| **Kitten Nano v0.8 (`1`, F)** | `KITTEN` | 43.5 MB | 1,125 ms | +94.3 MB | 24,000 Hz | 6,163 ms | **0.728** | **0.649** |
| **Supertonic 3 EN (`0`)** | `SUPERTONIC` | 138.6 MB | 967 ms | +136.3 MB | 44,100 Hz | 2,418 ms | **0.397** | **0.466** |
| **Piper HI Priyamvada (`0`, F)** | `VITS_PIPER` | 34.9 MB | 2,954 ms | +15.1 MB | 22,050 Hz | 3,353 ms | **0.349** | **0.282** |
| **Piper HI Pratham (`0`, M)** | `VITS_PIPER` | 34.9 MB | 1,718 ms | +150.8 MB | 22,050 Hz | 1,851 ms | **0.282** | **0.292** |
| **Supertonic 3 HI (`0`)** | `SUPERTONIC` | 138.6 MB | 721 ms | +302.3 MB | 44,100 Hz | 2,592 ms | **0.287** | **0.289** |

### Practical Takeaways
1. **Fastest Real-Time CPU Synthesis**: **Matcha LJSpeech + Vocos** ran at **0.095–0.123 RTF (~8×–10× faster than real-time)** once installed with shared `vocos-22khz-univ.onnx` automatically resolved, making it ideal alongside Piper `Int8` for gapless pre-synthesis.
2. **Best Multilingual 44.1 kHz Option**: **Supertonic 3 Int8** loaded in under `1 s` (`721–967 ms`), output `44,100 Hz` PCM, and ran reliably below real-time for both English (`0.397` RTF) and Hindi (`0.287` RTF).
3. **Lightweight Default Reliability**: Piper `Int8` models occupy only ~35 MB on disk, run consistently at `0.28–0.54` RTF on 2 CPU threads, and have deterministic phonetic alignment with Pronunciation Dictionary overrides.
4. **Heavy Transformer Trade-Off**: Kokoro `v0.19` (`2.74` RTF) and Kokoro `v1.1` (`2.23–2.25` RTF) exceed `1.0x` on 2 laptop CPU threads; they work best when `preloadNextParagraph` and `upcomingParagraphCount` pre-buffer segments in advance or on faster CPUs.
