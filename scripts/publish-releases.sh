#!/usr/bin/env bash
# Maakt voor elke APK in output/ een GitHub Release met de APK als bijlage.
# Draai dit op je EIGEN computer met de GitHub CLI (`gh auth login` eenmalig). Bestaande releases worden overgeslagen.
set -euo pipefail
cd "$(dirname "$0")/.."
REPO="${1:-Sjefke123/ServerDeck}"
for apk in output/*-release.apk; do
  ver=$(basename "$apk" | sed -E 's/^.*-([0-9]+\.[0-9]+\.[0-9]+)-release\.apk$/\1/')
  tag="v$ver"
  if gh release view "$tag" --repo "$REPO" >/dev/null 2>&1; then echo "overgeslagen: $tag bestaat al"; continue; fi
  notes=$(grep -F "| $ver |" output/VERSIES.md | awk -F'|' '{print $5}' | sed 's/^ *//')
  gh release create "$tag" "$apk" --repo "$REPO" --target main --title "$(basename "$apk" | sed -E 's/-[0-9.]+-release\.apk//') $ver" --notes "${notes:-Release $ver}"
  echo "gemaakt: $tag"
done
