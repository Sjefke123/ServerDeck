#!/usr/bin/env bash
# Proeft install.sh op een Mac, zoals een gebruiker het doet: installeren (over de vorige uitgave heen), starten, nog een keer,
# een kapotte download, een versie die niet start, de terugval naar de Intel-versie en verwijderen.
# Gebruik: test-mac.sh <map met installatiebestanden> <map voor schermfoto's>    VORIGE=<adres van de vorige uitgave>
set -uo pipefail
DIST=$(cd "$1" && pwd); mkdir -p "$2"; SHOTS=$(cd "$2" && pwd); cd "$(dirname "$0")/.."; BAD=0; T=$(mktemp -d); WANT=$(cat "$DIST/version.txt"); BIN=/Applications/ServerDeck.app/Contents/MacOS/ServerDeck; DMG=ServerDeck-macos-intel.dmg
ok() { echo "[OK]   $*"; }; bad() { echo "[FOUT] $*"; BAD=$((BAD + 1)); }
inst() { SERVERDECK_BASE="$1" bash install.sh ${2:-} 2>&1 | grep -vE '^ *#|^$'; return "${PIPESTATUS[0]}"; }
version() { "$BIN" --version 2>/dev/null | tail -1; }
cat > "$T/w.swift" <<'SW'
import CoreGraphics
import Foundation
let all = CGWindowListCopyWindowInfo([.optionOnScreenOnly, .excludeDesktopElements], kCGNullWindowID) as? [[String: Any]] ?? []
exit(all.contains { ($0[kCGWindowOwnerName as String] as? String) == "ServerDeck" && ($0[kCGWindowLayer as String] as? Int) == 0 } ? 0 : 1)
SW
swiftc -o "$T/window" "$T/w.swift" || exit 1
starts() { open /Applications/ServerDeck.app; for _ in $(seq 45); do "$T/window" && break; sleep 1; done; sleep 8; screencapture -x "$SHOTS/$1.png"; "$T/window"; }
quit() { pkill -f "$BIN"; sleep 2; }

echo "===== macOS $(sw_vers -productVersion) ($(uname -m)) ====="; OLD=""
if [ -n "${VORIGE:-}" ]; then if inst "$VORIGE" > "$T/out" 2>&1; then OLD=$(version); echo "vorige uitgave: $OLD"; mkdir -p ~/.serverdeck; echo bewaard > ~/.serverdeck/proef.txt; else cat "$T/out"; bad "vorige uitgave installeren"; fi; fi
inst "file://$DIST"; R=$?; [ $R = 0 ] && [ "$(version)" = "$WANT" ] && ok "installeren${OLD:+ over $OLD heen}: $WANT" || bad "installeren (code $R, versie $(version))"
[ -z "$OLD" ] || { [ "$(cat ~/.serverdeck/proef.txt)" = bewaard ] && ok "eigen gegevens zijn bewaard" || bad "eigen gegevens zijn weg"; }
starts mac && ok "starten, venster open" || bad "het venster gaat niet open"; quit
inst "file://$DIST" > "$T/out"; R=$?; [ $R = 0 ] && [ "$(version)" = "$WANT" ] && ok "nog een keer installeren" || { cat "$T/out"; bad "nog een keer installeren (code $R)"; }
mkdir "$T/kapot"; head -c 3000000 "$DIST/$DMG" > "$T/kapot/$DMG"; cp "$DIST/SHA256SUMS" "$T/kapot"
inst "file://$T/kapot" > "$T/out"; R=$?; [ $R != 0 ] && grep -q "download is damaged" "$T/out" && [ "$(version)" = "$WANT" ] && ok "kapotte download geweigerd, oude versie werkt nog" || { cat "$T/out"; bad "kapotte download (code $R)"; }
mkdir -p "$T/app/ServerDeck.app/Contents/MacOS" "$T/stuk"; printf '#!/bin/sh\nexit 3\n' > "$T/app/ServerDeck.app/Contents/MacOS/ServerDeck"; chmod 755 "$T/app/ServerDeck.app/Contents/MacOS/ServerDeck"; hdiutil create -quiet -srcfolder "$T/app" "$T/stuk/$DMG"; (cd "$T/stuk" && shasum -a 256 "$DMG" > SHA256SUMS)
inst "file://$T/stuk" > "$T/out"; R=$?; [ $R != 0 ] && grep -q "nothing was changed" "$T/out" && [ "$(version)" = "$WANT" ] && ok "versie die niet start geweigerd, oude versie werkt nog" || { cat "$T/out"; bad "versie die niet start (code $R)"; }
# Doe alsof dit een Apple-chip is waarop de Apple-chip-versie niet wil starten: dan hoort hij zelf de Intel-versie te pakken
mkdir "$T/bin"; printf '#!/bin/sh\n[ "$1" = -m ] && echo arm64 || exec /usr/bin/uname "$@"\n' > "$T/bin/uname"; chmod 755 "$T/bin/uname"
PATH="$T/bin:$PATH" inst "file://$DIST" > "$T/out"; R=$?; [ $R = 0 ] && grep -q "macos-arm64.dmg" "$T/out" && grep -q "Installing the Intel version" "$T/out" && [ "$(version)" = "$WANT" ] && ok "terugval van Apple-chip- naar Intel-versie" || { cat "$T/out"; bad "terugval naar Intel (code $R)"; }
touch ~/.serverdeck/blijft; inst "" --uninstall > "$T/out"; R=$?; [ $R = 0 ] && [ ! -e "$BIN" ] && [ -e ~/.serverdeck/blijft ] && ok "verwijderen, instellingen blijven" || { cat "$T/out"; bad "verwijderen (code $R)"; }
rm -rf "$T"; echo "===== $BAD fout ====="; [ $BAD = 0 ]
