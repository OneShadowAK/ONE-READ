#!/usr/bin/env python3
"""
Generate SHA256SUMS.txt, canonical manifest.json, and Ed25519 signature manifest.json.sig
for ONE READ public releases.

Accepts Ed25519 private key via:
  --private-key-file /path/to/update_ed25519.key   (PEM PKCS#8 or raw Base64 32-byte seed)
  or ONEREAD_UPDATE_SIGNING_KEY env var            (PEM PKCS#8 or raw Base64 32-byte seed)
"""

import argparse
import base64
import datetime as dt
import hashlib
import json
import os
import re
import sys
from pathlib import Path

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def load_private_key(raw: str) -> Ed25519PrivateKey:
    text = raw.strip()
    if "BEGIN" in text:
        key = serialization.load_pem_private_key(text.encode("utf-8"), password=None)
        if not isinstance(key, Ed25519PrivateKey):
            raise ValueError("PEM private key is not an Ed25519 key")
        return key
    seed = base64.b64decode("".join(text.split()))
    if len(seed) != 32:
        raise ValueError(f"Expected 32-byte Ed25519 seed, got {len(seed)} bytes")
    return Ed25519PrivateKey.from_private_bytes(seed)


def classify_asset(filename: str):
    low = filename.lower()
    if low.endswith(".apk"):
        arch = "arm64-v8a" if "arm64" in low else ("armeabi-v7a" if "armv7" in low or "armeabi" in low else "universal")
        return ("android", arch, "apk", "Android 8.0+")
    if low.endswith(".appimage"):
        arch = "arm64-v8a" if ("aarch64" in low or "arm64" in low) else "x86_64"
        return ("linux", arch, "appimage", "Linux x86_64")
    if low.endswith(".tar.gz") and "linux" in low:
        return ("linux", "x86_64", "tar.gz", "Linux x86_64")
    if low.endswith(".msi"):
        return ("windows", "x86_64", "msi", "Windows 10/11 x64")
    if low.endswith(".exe") and "windows" in low:
        return ("windows", "x86_64", "exe", "Windows 10/11 x64")
    if low.endswith(".zip") and "windows" in low:
        return ("windows", "x86_64", "zip", "Windows 10/11 x64 (Java 17+)")
    return None


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", required=True, help="Release semver (e.g. 1.0.0 or v1.0.0)")
    parser.add_argument("--artifacts-dir", required=True, help="Directory containing release binaries")
    parser.add_argument("--out-dir", required=True, help="Directory to write manifest.json, .sig, SHA256SUMS.txt")
    parser.add_argument("--repo", default="OneShadowAK/ONE-READ", help="GitHub owner/repo")
    parser.add_argument("--channel", default="STABLE", choices=["STABLE", "BETA"])
    parser.add_argument("--mandatory", action="store_true")
    parser.add_argument("--min-supported-version", default=None)
    parser.add_argument("--release-notes-file", default=None)
    parser.add_argument("--android-cert-sha256", default=os.environ.get("ONEREAD_ANDROID_CERT_SHA256", ""))
    parser.add_argument("--private-key-file", default=None)
    args = parser.parse_args()

    clean_version = re.sub(r"^[vV]", "", args.version.strip())
    tag = f"v{clean_version}"
    artifacts_dir = Path(args.artifacts_dir)
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    raw_key = None
    if args.private_key_file:
        raw_key = Path(args.private_key_file).read_text(encoding="utf-8")
    else:
        raw_key = os.environ.get("ONEREAD_UPDATE_SIGNING_KEY")
    if not raw_key:
        print("ERROR: Missing Ed25519 private key (--private-key-file or ONEREAD_UPDATE_SIGNING_KEY).", file=sys.stderr)
        return 1

    private_key = load_private_key(raw_key)

    release_notes = ""
    if args.release_notes_file and Path(args.release_notes_file).is_file():
        release_notes = Path(args.release_notes_file).read_text(encoding="utf-8").strip()
    else:
        release_notes = f"ONE READ {tag} official cross-platform release."

    files = sorted(p for p in artifacts_dir.iterdir() if p.is_file())
    assets = []
    sum_lines = []
    base_url = f"https://github.com/{args.repo}/releases/download/{tag}"

    for f in files:
        meta = classify_asset(f.name)
        if meta is None:
            continue
        platform, arch, pkg_type, min_os = meta
        digest = sha256_file(f)
        size_bytes = f.stat().st_size
        sum_lines.append(f"{digest}  {f.name}")
        assets.append({
            "platform": platform,
            "arch": arch,
            "packageType": pkg_type,
            "fileName": f.name,
            "downloadUrl": f"{base_url}/{f.name}",
            "sizeBytes": size_bytes,
            "sha256": digest,
            "minOsVersion": min_os,
        })

    if not assets:
        print(f"ERROR: No recognized release binaries found in {artifacts_dir}", file=sys.stderr)
        return 1

    published_at = dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")
    manifest = {
        "schemaVersion": 1,
        "version": clean_version,
        "channel": args.channel,
        "publishedAt": published_at,
        "mandatory": bool(args.mandatory),
        "minSupportedVersion": args.min_supported_version,
        "releaseNotes": release_notes,
        "releaseUrl": f"https://github.com/{args.repo}/releases/tag/{tag}",
        "androidCertSha256": args.android_cert_sha256.strip().lower() or None,
        "assets": assets,
    }

    manifest_bytes = (json.dumps(manifest, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
    sig_bytes = private_key.sign(manifest_bytes)
    sig_b64 = base64.b64encode(sig_bytes).decode("ascii") + "\n"

    manifest_path = out_dir / "manifest.json"
    sig_path = out_dir / "manifest.json.sig"
    sums_path = out_dir / "SHA256SUMS.txt"

    manifest_path.write_bytes(manifest_bytes)
    sig_path.write_text(sig_b64, encoding="utf-8")
    sums_path.write_text("\n".join(sum_lines) + "\n", encoding="utf-8")

    # Sanity self-verify before exiting
    private_key.public_key().verify(sig_bytes, manifest_bytes)
    print(f"Generated signed manifest for {tag} ({len(assets)} assets): {manifest_path}, {sig_path}, {sums_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
