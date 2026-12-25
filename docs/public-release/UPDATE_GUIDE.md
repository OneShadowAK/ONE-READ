# ONE READ — Update & Upgrade Guide

**Read Your Way. Listen Naturally.**

ONE READ is designed to notify you cleanly when a new release is published while keeping upgrades safe, verifiable, and non-destructive to your books, progress, settings, and voice models.

---

## Update Channels

- **Stable (Default)**: Recommended releases tested across supported platforms.
- **Beta (Opt-In)**: Early preview builds intended for testing upcoming features. Experimental beta releases are never pushed automatically to users on the Stable channel.

---

## How Automatic Update Checks & Verification Work

When checking for updates (on startup in the background without interrupting reading/playback, or manually via **Settings → Update Center**):
1. ONE READ compares your installed semantic version (`major.minor.patch`) against the public `manifest.json` hosted at `https://github.com/OneShadowAK/ONE-READ/releases/latest/download/manifest.json`.
2. It matches your exact operating system (`android`, `linux`, `windows`) and CPU architecture/ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`).
3. Every downloaded update package is verified against:
   - **SHA-256 content checksum** (protects against corrupt or interrupted downloads).
   - **Ed25519 manifest signature (`manifest.json.sig`)** verified via Bouncy Castle against the public key bundled inside ONE READ (protects against tampered manifests or unauthenticated packages on Android API 26+, Linux, and Windows).
4. Optional updates can be postponed (**Later**) without blocking playback; critical **mandatory** updates display a persistent reminder after startup while letting active reading or audiobook playback continue safely until you choose to restart/install.

---

## Platform-Specific Upgrade Behavior

### Android (`.apk`)
- ONE READ downloads the verified compatible APK and launches Android's system package installer for your explicit confirmation (ordinary Android apps cannot silently install APKs without user approval).
- Android validates that the incoming APK uses the same application ID (`com.oneread.app`) and release signing certificate SHA-256 (`0d571d417d83736f641abf9c840517044314ff7c0a41bc20f74dc367543a98b2`) before applying the update in place, preserving your SQLite database, imported books, and models.

### Linux (`AppImage`)
- ONE READ downloads the verified compatible `.AppImage` to a temporary staging file, checks its SHA-256 digest and manifest signature, sets executable permissions (`chmod +x`), replaces the target AppImage atomically without corrupting a running process image, preserves your desktop `.desktop` integration, and keeps `~/.local/share/one-read/` completely intact.

### Windows (`x64` Installer)
- ONE READ downloads the verified compatible Windows installer, checks its SHA-256 digest and signature, closes the running ONE READ window cleanly when upgrading locked binaries, hands off to the standard Windows installer (handling UAC/administrator prompts if needed for your install directory), and preserves `%LOCALAPPDATA%\ONE READ\`.

---

## Manual Backup Recommendation

Although ONE READ upgrades use forward-safe SQLite schema migrations and preserve user directories, you can create a portable `.orbackup` snapshot anytime from **Settings → Backup & Restore (.orbackup)**.
