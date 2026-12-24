#!/usr/bin/env bash
# Packs the engine sources into app/src/main/assets/runtime_template.zip.
# The editor uses this template to export a game as a complete Android Gradle project (build it with `gradle assembleRelease`
# or push it to GitHub: the included workflow builds the APK). Run it again whenever the engine sources change (CI does it).
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=app/src/main/assets/runtime_template.zip
mkdir -p app/src/main/assets
rm -f "$OUT"
zip -qr "$OUT" . \
  -x "tests/*" "docs/*" ".git/*" "*/build/*" "build/*" ".gradle/*" "*.zip" "*.o" "app/src/main/assets/game/*" "local.properties" "*.apk" "*.aab" ".idea/*"
echo "template written: $OUT ($(du -h "$OUT" | cut -f1))"
