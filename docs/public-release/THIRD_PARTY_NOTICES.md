# Third-Party Notices & Open Source Licenses

ONE READ bundles or depends on the following open-source libraries and optional downloadable voice models. Each component remains subject to its respective upstream license.

---

## Core Runtime & Application Libraries

| Component | Purpose | License | Upstream Project |
| :--- | :--- | :--- | :--- |
| **Kotlin & Kotlin Multiplatform / Coroutines / Serialization / DateTime** | Cross-platform language runtime & async/JSON/date utilities | Apache License 2.0 | https://github.com/JetBrains/kotlin |
| **Compose Multiplatform** | Cross-platform UI toolkit (Android, Linux, Windows) | Apache License 2.0 | https://github.com/JetBrains/compose-multiplatform |
| **SQLDelight** | Local SQLite schema, migrations, and driver bindings | Apache License 2.0 | https://github.com/cashapp/sqldelight |
| **Koin** | Lightweight dependency injection utilities | Apache License 2.0 | https://github.com/InsertKoinIO/koin |
| **AndroidX (Core, Activity, Lifecycle, SplashScreen) & Media3** | Android platform UI, foreground playback service, MediaSession | Apache License 2.0 | https://github.com/androidx/androidx |
| **Sherpa-ONNX (v1.13.8)** | Offline neural speech synthesis runtime & native JNI libs | Apache License 2.0 | https://github.com/k2-fsa/sherpa-onnx |
| **Apache PDFBox / pdfbox-android** | PDF text-layer parsing | Apache License 2.0 | https://pdfbox.apache.org / https://github.com/TomRoush/PdfBox-Android |
| **jsoup** | HTML document parsing and boilerplate cleanup | MIT License | https://jsoup.org |
| **commonmark-java** | Markdown document parsing | BSD 2-Clause License | https://github.com/commonmark/commonmark-java |
| **Apache Commons Compress** | `.tar.bz2` / archive extraction for downloaded voice packages | Apache License 2.0 | https://commons.apache.org/proper/commons-compress |
| **Bouncy Castle (`bcprov-jdk18on` 1.80)** | Pure-Java Ed25519 update manifest signature verification (Android API 26+ & JVM) | MIT License | https://www.bouncycastle.org |
| **xerial sqlite-jdbc** (transitive via SQLDelight JVM) | Desktop SQLite native driver | Apache License 2.0 | https://github.com/xerial/sqlite-jdbc |

---

## Optional Downloadable Voice Models (Not Bundled in App Packages)

Voice weights are downloaded individually on demand inside Voice Studio under their respective upstream model licenses:

| Model Family | Upstream License | Reference |
| :--- | :--- | :--- |
| **Piper VITS Voices (`en_US`, `en_GB`, `hi_IN`, `LibriTTS-R`)** | MIT License (with `CC-BY-4.0 / MIT` dataset notice for `jenny_dioco`, `MPL-2.0` where specified by catalog metadata) | https://github.com/rhasspy/piper |
| **Kokoro (`v0.19`, `v1.1`)** | Apache License 2.0 | https://huggingface.co/hexgrad/Kokoro-82M |
| **Kitten Nano (`v0.8`)** | Apache License 2.0 | https://huggingface.co/KittenML/kitten-tts-nano-0.8 |
| **Matcha Icefall + Vocos** | Apache License 2.0 | https://github.com/k2-fsa/icefall |
| **Supertonic 3 Multilingual Int8** | OpenRAIL-M (BigScience) | https://huggingface.co/Supertone/supertonic-3/blob/main/LICENSE |
| **ZipVoice Distill** (Opt-In Experimental) | Apache License 2.0 | https://github.com/k2-fsa/ZipVoice |
| **Pocket TTS** (Opt-In Experimental) | Apache License 2.0 | https://github.com/k2-fsa/sherpa-onnx |

> Note: Check each model card directly inside **Voice Studio** before redistributing or using downloaded weights outside personal listening.
