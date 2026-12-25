#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

echo "Building ONE READ Android Debug & Release APKs..."
./gradlew :androidApp:assembleDebug :androidApp:assembleRelease --no-daemon

echo "APKs built:"
ls -lh androidApp/build/outputs/apk/debug/*.apk androidApp/build/outputs/apk/release/*.apk
