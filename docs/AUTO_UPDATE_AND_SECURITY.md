# Auto-Update & Security Architecture

ONE READ verifies every update cryptographically **before** installing anything.

## Verification Pipeline

1. **HTTPS Only**: `HttpUpdateTransport` enforces `https://` on initial requests and every redirect hop (maximum 6 redirects).
2. **Ed25519 Manifest Signature**:
   - The updater downloads `manifest.json` and `manifest.json.sig` from `https://github.com/OneShadowAK/ONE-READ/releases/latest/download/`.
   - Using Bouncy Castle (`Ed25519Signer`), it verifies the raw Base64 Ed25519 signature over the **exact raw bytes** of `manifest.json` against the public key embedded inside `UpdateConfig.EMBEDDED_ED25519_PUBLIC_KEY_B64`.
   - Verification works identically on Android API 26+, Linux, and Windows (no dependency on API 33+ platform Ed25519 providers).
3. **Channel, Downgrade & Mandatory Enforcement**:
   - **Stable** ignores beta manifests; **Beta** accepts both Beta and Stable.
   - Version strings follow SemVer 2.0.0; versions `<=` the installed version are ignored (no silent downgrades).
   - Mandatory updates (`mandatory: true` or `currentVersion < minSupportedVersion`) cannot be permanently skipped.
4. **SHA-256 & File Size Check**:
   - Downloaded assets stream to a `.part` temporary file, are checked against both declared `sizeBytes` and lowercase hex `sha256`, and are deleted immediately on mismatch.
5. **Platform Installer Verification**:
   - **Android**: Inspects the downloaded APK via `PackageManager`, confirming matching `packageName` and release certificate SHA-256 (`0d571d417d83736f641abf9c840517044314ff7c0a41bc20f74dc367543a98b2`), then hands off to Android's package installer via `FileProvider`.
   - **Linux AppImage**: Stages in the same directory as `$APPIMAGE`, marks executable, performs an atomic rename, updates the user-space KDE `.desktop` launcher, and relaunches cleanly.
   - **Windows**: Launches `msiexec /i` for verified `.msi` updates and exits gracefully so locked libraries can upgrade.

## Privacy Guarantees
- Zero telemetry, zero analytics, zero mandatory accounts, zero user document uploads.
- Only **Settings → Update Center** (when enabled, toggleable off) and explicit user voice-model downloads connect to the internet (`github.com`).
- To report a security issue privately, see [../SECURITY.md](../SECURITY.md).
