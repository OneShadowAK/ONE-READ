#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

VERSION="${1:-1.0.0}"
OUT_DIR="$ROOT_DIR/dist"
mkdir -p "$OUT_DIR"

echo "Building ONE READ v${VERSION} Linux distributable (jpackage)..."
./gradlew :desktopApp:createDistributable --no-daemon --max-workers=2

APP_IMAGE="$ROOT_DIR/desktopApp/build/compose/binaries/main/app/OneRead"
if [[ ! -x "$APP_IMAGE/bin/OneRead" ]]; then
  echo "ERROR: Expected executable not found at $APP_IMAGE/bin/OneRead" >&2
  exit 1
fi

# Add clean launcher script inside the distributable folder
cat > "$APP_IMAGE/run-one-read.sh" <<'RUNEOF'
#!/usr/bin/env bash
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec "$HERE/bin/OneRead" "$@"
RUNEOF
chmod +x "$APP_IMAGE/run-one-read.sh"

# 1. Build portable .tar.gz archive
TAR_OUT="$OUT_DIR/one-read-v${VERSION}-linux-x64.tar.gz"
tar -czf "$TAR_OUT" -C "$ROOT_DIR/desktopApp/build/compose/binaries/main/app" OneRead
echo "Created Linux tarball: $TAR_OUT"

# 2. Build portable AppImage wrapping the jpackage app-image (preserves java.sql & native .so libs)
APPDIR="$(mktemp -d "${TMPDIR:-/tmp}/oneread-appdir.XXXXXX")"
trap 'rm -rf "$APPDIR"' EXIT

cp -a "$APP_IMAGE/." "$APPDIR/"

cat > "$APPDIR/AppRun" <<'APPRUNEOF'
#!/usr/bin/env bash
HERE="$(dirname "$(readlink -f "$0")")"
export LD_LIBRARY_PATH="$HERE/lib:$HERE/lib/runtime/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
exec "$HERE/bin/OneRead" "$@"
APPRUNEOF
chmod +x "$APPDIR/AppRun"

cat > "$APPDIR/one-read.desktop" <<'DESKEOF'
[Desktop Entry]
Type=Application
Version=1.0
Name=ONE READ
GenericName=Offline Reader & Audiobook Player
Comment=Read Your Way. Listen Naturally.
Exec=one-read %f
Icon=one-read
Terminal=false
Categories=Office;AudioVideo;
MimeType=application/epub+zip;application/pdf;text/plain;text/markdown;text/html;application/vnd.openxmlformats-officedocument.wordprocessingml.document;
StartupWMClass=com-oneread-desktop-MainKt
Keywords=ebook;epub;pdf;tts;audiobook;reader;hindi;
DESKEOF

cp "$ROOT_DIR/packaging/linux/one-read.png" "$APPDIR/one-read.png"
ln -sf "one-read.png" "$APPDIR/.DirIcon"

# Locate or fetch appimagetool cleanly (runs without FUSE via --appimage-extract-and-run)
TOOL=""
if command -v appimagetool >/dev/null 2>&1; then
  TOOL="$(command -v appimagetool)"
else
  CACHE_TOOL="$ROOT_DIR/.gradle/appimagetool-x86_64.AppImage"
  if [[ ! -x "$CACHE_TOOL" ]]; then
    echo "Downloading appimagetool-x86_64.AppImage (continuous release)..."
    mkdir -p "$ROOT_DIR/.gradle"
    curl -fL --retry 3 --retry-delay 2 \
      -o "${CACHE_TOOL}.tmp" \
      "https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage"
    chmod +x "${CACHE_TOOL}.tmp"
    mv -f "${CACHE_TOOL}.tmp" "$CACHE_TOOL"
  fi
  TOOL="$CACHE_TOOL"
fi

APPIMAGE_OUT="$OUT_DIR/one-read-v${VERSION}-linux-x86_64.AppImage"
rm -f "$APPIMAGE_OUT"
ARCH=x86_64 APPIMAGE_EXTRACT_AND_RUN=1 "$TOOL" --appimage-extract-and-run "$APPDIR" "$APPIMAGE_OUT" || \
  ARCH=x86_64 "$TOOL" "$APPDIR" "$APPIMAGE_OUT"
chmod +x "$APPIMAGE_OUT"

echo "Created Linux AppImage: $APPIMAGE_OUT"
ls -lh "$TAR_OUT" "$APPIMAGE_OUT"
