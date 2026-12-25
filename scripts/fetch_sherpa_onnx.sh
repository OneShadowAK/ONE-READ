#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

echo "Verifying/fetching official Sherpa-ONNX v1.13.8 artifacts (with built-in espeak-ng phonemization)..."
mkdir -p \
  third_party/maven/com/k2fsa/sherpa/onnx/sherpa-onnx-android/1.13.8 \
  third_party/maven/com/k2fsa/sherpa/onnx/sherpa-onnx-jvm/1.13.8 \
  third_party/maven/com/k2fsa/sherpa/onnx/sherpa-onnx-native-linux-x64/1.13.8 \
  third_party/maven/com/k2fsa/sherpa/onnx/sherpa-onnx-native-win-x64/1.13.8

BASE="https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8"

fetch_verified() {
  local dest="$1"
  local url="$2"
  local expected
  expected="$(grep "  $dest$" third_party/maven/SHA256SUMS | awk '{print $1}')"

  if [[ -f "$dest" && -n "$expected" ]]; then
    local actual
    actual="$(sha256sum "$dest" | awk '{print $1}')"
    if [[ "$actual" == "$expected" ]]; then
      return 0
    fi
    echo "Checksum mismatch for $dest; re-downloading cleanly..."
    rm -f "$dest"
  fi

  if [[ ! -f "$dest" ]]; then
    echo "Downloading $(basename "$dest")..."
    local tmp="${dest}.tmp"
    rm -f "$tmp"
    curl -fL --retry 3 --retry-delay 2 -A "OneRead/1.0" -o "$tmp" "$url"
    mv -f "$tmp" "$dest"
  fi
}

fetch_verified \
  "third_party/maven/com/k2fsa/sherpa/onnx/sherpa-onnx-android/1.13.8/sherpa-onnx-android-1.13.8.aar" \
  "$BASE/sherpa-onnx-1.13.8.aar"

fetch_verified \
  "third_party/maven/com/k2fsa/sherpa/onnx/sherpa-onnx-jvm/1.13.8/sherpa-onnx-jvm-1.13.8.jar" \
  "$BASE/sherpa-onnx-jvm-1.13.8.jar"

fetch_verified \
  "third_party/maven/com/k2fsa/sherpa/onnx/sherpa-onnx-native-linux-x64/1.13.8/sherpa-onnx-native-linux-x64-1.13.8.jar" \
  "$BASE/sherpa-onnx-native-lib-linux-x64-1.13.8.jar"

fetch_verified \
  "third_party/maven/com/k2fsa/sherpa/onnx/sherpa-onnx-native-win-x64/1.13.8/sherpa-onnx-native-win-x64-1.13.8.jar" \
  "$BASE/sherpa-onnx-native-lib-win-x64-1.13.8.jar"

sha256sum -c third_party/maven/SHA256SUMS
echo "All Sherpa-ONNX v1.13.8 artifacts verified."
