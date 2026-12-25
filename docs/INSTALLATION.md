# Installation Guide — ONE READ v1.0.0

Download official signed binaries from [GitHub Releases](https://github.com/OneShadowAK/ONE-READ/releases/latest) (also indexed at [ONE-READ-Releases](https://github.com/OneShadowAK/ONE-READ-Releases)).

## Android (8.0+ / API 26+)

1. Download **`one-read-v1.0.0-android.apk`** (universal build bundling `arm64-v8a` and `armeabi-v7a`).
2. Verify SHA-256 digest against `SHA256SUMS.txt` if desired:
   ```bash
   sha256sum -c SHA256SUMS.txt --ignore-missing
   ```
3. Open the APK on your device and approve installation from your browser or file manager.
4. Official release certificate SHA-256 fingerprint:
   `0d571d417d83736f641abf9c840517044314ff7c0a41bc20f74dc367543a98b2`

> **Upgrading from an earlier debug build**: Android requires matching signing keys for in-place upgrades. Export a `.orbackup` backup first inside **Settings → Backup & Restore**, uninstall the old debug APK, install the signed `v1.0.0` release APK, and restore your `.orbackup` archive.

## Linux (x86_64 — Arch Linux, KDE Plasma, Ubuntu, Fedora)

### Recommended: AppImage
1. Download **`one-read-v1.0.0-linux-x86_64.AppImage`**.
2. Make it executable and launch it:
   ```bash
   chmod +x one-read-v1.0.0-linux-x86_64.AppImage
   ./one-read-v1.0.0-linux-x86_64.AppImage
   ```
3. On first launch, ONE READ registers a user-space desktop launcher and icon at:
   - `~/.local/share/applications/one-read.desktop`
   - `~/.local/share/icons/hicolor/256x256/apps/one-read.png`
   (Never touches system directories. Supports in-app atomic AppImage self-updates!)

### Alternative: Portable Tarball
```bash
tar -xzf one-read-v1.0.0-linux-x64.tar.gz
./OneRead/run-one-read.sh
```

> Ensure PipeWire/PulseAudio (`pipewire-pulse` or `pulseaudio`) and Noto/Devanagari fonts (`noto-fonts`, `noto-fonts-cjk`) are installed for audio playback and multilingual rendering.

## Windows (10 / 11 x64)

### Recommended: MSI Installer
1. Download **`one-read-v1.0.0-windows-x64.msi`**.
2. Double-click to install (per-user install, no administrator privileges required, bundles JVM runtime and native libraries).
3. Launch **ONE READ** from the Start Menu.

### Alternative: Portable ZIP (Requires Java 17+)
1. Download and extract **`one-read-v1.0.0-windows-x64-portable.zip`**.
2. Double-click `OneRead.bat` (or place a Windows x64 JRE under `.\jre\`).

## Data Locations

| Platform | Database, Library, Models & Backups | Audio Cache |
| :--- | :--- | :--- |
| **Android** | App-private `filesDir/` & `databases/one-read.db` | `cacheDir/tts_audio/` |
| **Linux** | `$XDG_DATA_HOME/one-read` (`~/.local/share/one-read`) | `$XDG_CACHE_HOME/one-read/tts_audio` |
| **Windows** | `%LOCALAPPDATA%\ONE READ` | `%LOCALAPPDATA%\ONE READ\Cache\tts_audio` |
