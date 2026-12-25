# Privacy Policy — ONE READ

**Effective for ONE READ v1.0.0**

ONE READ is designed from the ground up as a local, offline-first personal reading and audiobook application.

## 1. Data We Do Not Collect

- ONE READ does **not** require user accounts, logins, or cloud sync.
- ONE READ does **not** include analytics SDKs, crash-reporting trackers, behavioral telemetry, or advertising networks.
- ONE READ does **not** upload your books, documents, notes, bookmarks, reading history, pronunciation dictionaries, or editor drafts to any ONE READ server.

## 2. Local Data Storage

All application content is stored locally on your own device:
- **Android**: Inside private app storage managed by Android.
- **Linux**: Inside `~/.local/share/one-read/` (or `$XDG_DATA_HOME/one-read`) and cache inside `~/.cache/one-read/`.
- **Windows**: Inside `%LOCALAPPDATA%\ONE READ\`.

Deleting or uninstalling an executable on desktop does not remove your saved local user folder unless you delete that folder yourself. On Android, using `adb install -r` or standard APK upgrades preserves app data; standard Android uninstall removes private app storage unless exported first via `.orbackup`.

## 3. Optional Network Connections

ONE READ makes outbound HTTPS requests **only** in the following user-relevant cases:
1. **Voice Model Downloads (User-Initiated)**: When you explicitly tap **Download** in Voice Studio, ONE READ downloads requested model archives and checksum-verified dependencies directly from official `k2-fsa/sherpa-onnx` GitHub Releases (`github.com`).
2. **Application Update Checks (Configurable)**: When update checking is enabled in **Settings → Update Center**, ONE READ retrieves the Ed25519-signed public release manifest (`manifest.json` + `manifest.json.sig`) and optional user-approved update package from `https://github.com/OneShadowAK/ONE-READ/releases/latest/download/`. No personal identifiers or reading data are sent in update requests.

## 4. Platform Text-to-Speech Engines (Android System TTS)

If you select **Android System TTS**, ONE READ passes text sentences locally over Android's IPC API to the system TTS engine you selected in Android Settings / Voice Studio (for example, Google Speech Recognition & Synthesis or Samsung TTS).
- Local/offline system voices synthesize speech on-device.
- If you explicitly choose a **Network** system voice in your device's TTS catalog, that system service handles synthesis according to its own operating system privacy terms. ONE READ marks offline vs. network availability directly in the voice selector whenever exposed by Android.

## 5. Diagnostic Exports

Diagnostics logs exported via **Copy Diagnostics** or **Export Diagnostics** record engine timings, model IDs, and error codes strictly without logging full book/document contents or private reading text.

## 6. Contact

For privacy questions or issue reports, open an issue at:
https://github.com/OneShadowAK/ONE-READ/issues
