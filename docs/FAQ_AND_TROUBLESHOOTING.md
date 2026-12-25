# FAQ & Troubleshooting

## Speech & Audio

**Q: Why do I hear pauses on slower Android devices with heavy neural models?**  
Some large transformer models (like Kokoro) synthesize slower than real-time on modest mobile CPUs. Try **Piper Int8** (`Lessac`, `Joe`, `Priyamvada`, `Pratham`), **Matcha + Vocos**, or switch to **Android System TTS** on Android for hardware-integrated offline speech.

**Q: A model says `INCOMPLETE` or `Missing vocoder ONNX file`.**  
Open **Voice Studio** and click **Repair Missing Files** (or **Settings → Retry Model Validation**). Shared dependencies such as `vocos-22khz-univ.onnx` are automatically downloaded and verified without deleting other installed voices.

**Q: How do I fix mispronounced Chinese names or cultivation terminology?**  
Go to **Voice Studio → Pinyin & Rules**, add a replacement rule (e.g., `Qin Ming → Chin Ming`), and audition **Play Original** vs **Play Corrected**. Visual text in the reader stays completely unchanged.

**Q: No audio plays on Arch Linux.**  
Confirm PipeWire or PulseAudio is running (`pactl info`). Java Sound outputs through the default desktop sink.

## Updates & Installation

**Q: Android refuses to install the `v1.0.0` release APK over an older debug build.**  
Export your library via **Settings → Backup & Restore (.orbackup)**, uninstall the debug APK, install the signed `v1.0.0` release APK, and import your `.orbackup` file.

**Q: Update check fails with `signature verification failed`.**  
The downloaded manifest did not match ONE READ's embedded Ed25519 public key (possible proxy tampering or incomplete upload). ONE READ safely aborts the update; wait a moment and retry, or check [GitHub Releases](https://github.com/OneShadowAK/ONE-READ/releases/latest) manually.

**Q: My AppImage didn't appear in KDE Plasma's application menu.**  
Launch the AppImage once from your file manager or terminal; ONE READ automatically creates `~/.local/share/applications/one-read.desktop` and refreshes `kbuildsycoca6`/`update-desktop-database`.

## Privacy & Backups

**Q: Does ONE READ upload my books or reading progress anywhere?**  
No. Everything lives locally in SQLite (`one-read.db`). Network requests occur only when you download a voice model or check for signed updates on GitHub Releases.
