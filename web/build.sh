#!/usr/bin/env bash
# Builds the Kotlin/JS engine bridge and assembles the static app into web/dist/.
# Requires JDK 21 and the Android SDK (set ANDROID_HOME) (see README.md).
# The output is a static site: serve web/dist from any web server (GitHub Pages deploys it).
set -euo pipefail
WEB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$WEB_DIR/.." && pwd)"

cd "$ROOT"
./gradlew :web-bridge:jsBrowserProductionWebpack

BUNDLE_DIR="$WEB_DIR/bridge/build/kotlin-webpack/js/productionExecutable"
rm -rf "$WEB_DIR/dist"
mkdir -p "$WEB_DIR/dist"
cp "$BUNDLE_DIR/game2048-engine.js" "$WEB_DIR/dist/"
cp "$WEB_DIR/index.html" "$WEB_DIR/style.css" "$WEB_DIR/app.js" "$WEB_DIR/store.js" "$WEB_DIR/dist/"
cp "$WEB_DIR/icon-192.png" "$WEB_DIR/icon-512.png" "$WEB_DIR/apple-touch-icon.png" "$WEB_DIR/dist/"
cp -r "$WEB_DIR/icons" "$WEB_DIR/dist/"
# Fonts: ClearSans and Font Awesome are shared with the Android build; Roboto is web-only.
mkdir -p "$WEB_DIR/dist/fonts"
cp "$ROOT/android/src/main/assets/fonts/"*.ttf "$ROOT/android/src/main/assets/fonts/"LICENSE-*.txt "$WEB_DIR/dist/fonts/"
cp "$WEB_DIR/fonts/"* "$WEB_DIR/dist/fonts/"
# Version stamp on the page's own files, so a browser never mixes a cached old file with a new build.
VERSION="$(cat "$WEB_DIR/dist/game2048-engine.js" "$WEB_DIR/dist/app.js" "$WEB_DIR/dist/store.js" "$WEB_DIR/dist/style.css" | sha256sum | cut -c1-12)"
sed -i -e "s|href=\"style.css\"|href=\"style.css?v=$VERSION\"|" \
  -e "s|src=\"game2048-engine.js\"|src=\"game2048-engine.js?v=$VERSION\"|" \
  -e "s|src=\"app.js\"|src=\"app.js?v=$VERSION\"|" "$WEB_DIR/dist/index.html"
sed -i -e "s|from './store.js'|from './store.js?v=$VERSION'|" "$WEB_DIR/dist/app.js"
echo "Built $WEB_DIR/dist (version $VERSION)"
echo "Serve locally with: python3 tools/serve_web.py --bind 127.0.0.1 8000"
