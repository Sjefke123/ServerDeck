#!/usr/bin/env bash
# Bouwt, test en publiceert een nieuwe ServerDeck-release: tests -> ondertekende APK -> output/ -> update.json (SHA-256).
# Gebruik: scripts/release.sh   (versie komt uit android/app/build.gradle.kts; verhoog versionCode/versionName eerst)
set -euo pipefail
cd "$(dirname "$0")/.."
G=android/app/build.gradle.kts
CODE=$(grep -oP 'versionCode = \K\d+' "$G"); NAME=$(grep -oP 'versionName = "\K[^"]+' "$G")
[ -f android/keystore.properties ] || { echo "android/keystore.properties ontbreekt (ondertekening) — zie docs/INSTALLATIE.md"; exit 1; }
# een uitgave altijd vers compileren, nooit met resten van een eerdere bouw
(cd android && ./gradlew --no-daemon -Pkotlin.incremental=false :app:testDebugUnitTest :app:compileReleaseKotlin --rerun :app:assembleRelease)
APK="output/ServerDeck-${NAME}-release.apk"
cp android/app/build/outputs/apk/release/app-release.apk "$APK"
SHA=$(sha256sum "$APK" | cut -d' ' -f1)
printf '{"versionCode":%s,"versionName":"%s","apk":"%s","sha256":"%s","notes":"%s"}\n' "$CODE" "$NAME" "$APK" "$SHA" "${1:-}" > output/update.json
echo "Klaar: $APK (build $CODE, sha256 $SHA). Vergeet niet output/VERSIES.md bij te werken en te pushen."
