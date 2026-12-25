# Security Policy

## Supported Versions

| Version | Supported |
| :--- | :---: |
| `1.0.x` | Yes |

## Reporting a Vulnerability

Please report security vulnerabilities responsibly by opening a private **Security Advisory** on GitHub:
https://github.com/OneShadowAK/ONE-READ/security/advisories/new

For general non-security bugs, use:
https://github.com/OneShadowAK/ONE-READ/issues

## Release & Update Integrity

- **Signed Update Manifests**: Official release manifests (`manifest.json`) are signed offline/in CI using an **Ed25519** private key stored exclusively in protected repository secrets. ONE READ embeds only the corresponding Ed25519 public verification key and refuses manifests whose signatures fail verification.
- **Asset Checksums**: Every release publishes `SHA256SUMS.txt` and per-asset SHA-256 digests embedded inside the signed `manifest.json`. Downloads failing checksum verification are rejected and deleted before installation.
- **Android APK Signing Identity**: Production APKs are signed with a dedicated release keystore stored outside the repository. ONE READ verifies that incoming update APKs match both `com.oneread.app` and the expected SHA-256 signing certificate fingerprint before launching Android's package installer.
- **No Embedded Secrets**: Signing keystores, passwords, API tokens, private keys, and personal databases are strictly excluded via `.gitignore` and never committed to Git or bundled into build artifacts.

## Privacy Guarantees

- 100% offline reading and local SQLite storage (`one-read.db`).
- Zero accounts, zero ads, and zero analytics or crash-tracking SDKs.
- Network requests occur only when users download optional Sherpa-ONNX voice models from `github.com/k2-fsa/sherpa-onnx` or check/download application updates from `github.com/OneShadowAK/ONE-READ`.

## Third-Party Voice Models

Voice weights are not bundled inside ONE READ binaries and remain governed by their upstream licenses (see `docs/VOICE_MODELS.md` and `docs/public-release/THIRD_PARTY_NOTICES.md`).
