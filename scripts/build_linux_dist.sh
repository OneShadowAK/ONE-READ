#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

echo "Building ONE READ Linux runnable distribution..."
./gradlew :desktopApp:createDistributable --no-daemon

DIST_DIR="$ROOT_DIR/desktopApp/build/compose/binaries/main/app/OneRead"
OUT_ARCHIVE="$ROOT_DIR/dist/one-read-linux-x64.tar.gz"
mkdir -p "$ROOT_DIR/dist"

# Add a clean launcher script inside the distributable folder
cat > "$DIST_DIR/run-one-read.sh" <<'RUNEOF'
#!/usr/bin/env bash
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec "$HERE/bin/OneRead" "$@"
RUNEOF
chmod +x "$DIST_DIR/run-one-read.sh"

tar -czf "$OUT_ARCHIVE" -C "$ROOT_DIR/desktopApp/build/compose/binaries/main/app" OneRead
echo "Created Linux distributable archive: $OUT_ARCHIVE"
ls -lh "$OUT_ARCHIVE"
