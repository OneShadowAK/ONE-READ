# ONE READ — Installation Guide

**Read Your Way. Listen Naturally.**

Official installers and verification files (`SHA256SUMS.txt`, `manifest.json`, `manifest.json.sig`) are distributed on **Releases** at [OneShadowAK/ONE-READ](https://github.com/OneShadowAK/ONE-READ/releases/latest) and linked from `OneShadowAK/ONE-READ-Releases`.

---

## Android (`APK`)

**Requirements**: Android 8.0 (API 26) or newer (`arm64-v8a` or `armeabi-v7a`).

1. Download the official ONE READ APK from the latest release page.
2. Open the downloaded `.apk` file in your Android file manager or browser.
3. If prompted, enable **Install unknown apps** for that file manager/browser.
4. Confirm installation in Android's system package installer.

### Upgrading Android Without Losing Data
- Always install newer official ONE READ APKs signed with the same release certificate directly over your existing installation. Do **not** uninstall first.
- Your SQLite database, imported books, reading progress, bookmarks, notes, pronunciation dictionaries, and downloaded voices are preserved in private app storage.

---

## Linux (`AppImage` / Portable Archive)

**Requirements**: 64-bit x86 Linux with PipeWire or PulseAudio (`pipewire-pulse`), X11 or Wayland, and Noto/CJK/Devanagari system fonts recommended for multilingual text.

### AppImage Installation & KDE Plasma Launcher Integration
1. Download `one-read-v1.0.0-linux-x86_64.AppImage` from Releases.
2. Mark it executable:
   ```bash
   chmod +x one-read-v1.0.0-linux-x86_64.AppImage
   ```
3. Launch the AppImage once — ONE READ automatically registers the KDE Application Launcher entry (`ONE READ`), official icon, and document MIME associations under `~/.local/share/applications/` and `~/.local/share/icons/`.
4. Once registered, open the **KDE Application Launcher**, search for **ONE READ**, launch it, or pin it to your Task Manager.

### Linux Data Preservation & Uninstallation
- Your books, reading progress, database (`one-read.db`), settings, backups, and downloaded voice models live under `$XDG_DATA_HOME/one-read` (default `~/.local/share/one-read/`). Cache lives under `~/.cache/one-read/`.
- Removing the AppImage or desktop entry **never** deletes `~/.local/share/one-read/`.

---

## Windows (`Windows 10 / 11 x64`)

1. Download the official Windows installer (`one-read-v1.0.0-windows-x64.msi`) or portable package (`one-read-v1.0.0-windows-x64-portable.zip`) from Releases.
2. Verify its SHA-256 checksum against the release `SHA256SUMS.txt` file if desired.
3. Run the installer, follow the setup steps (Start Menu shortcut and uninstall entry are created automatically), and launch **ONE READ**.

### Windows Data Preservation & Uninstallation
- Your library, reading progress, settings, models, and database reside under `%LOCALAPPDATA%\ONE READ\`.
- Upgrading via a newer installer closes any running instance (when prompted) and preserves `%LOCALAPPDATA%\ONE READ\`.

---

## Post-Install Voice Setup

ONE READ keeps installer sizes modest by not bundling large neural voice weights:
- **Android**: Open **Voice Studio** to either use your installed **Android System TTS** voices immediately (no download needed if already present on the phone) or download offline **Sherpa-ONNX** neural models on demand.
- **Linux & Windows**: Open **Voice Studio** and download any English or Hindi **Sherpa-ONNX** voice model directly from the verified in-app catalog.
