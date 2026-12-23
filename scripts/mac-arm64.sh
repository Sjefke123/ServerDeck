#!/usr/bin/env bash
# Maakt van de Intel-app de versie voor Macs met een Apple-chip. GitHub geeft dit project geen Mac met Apple-chip, daarom gebeurt het op een Intel-Mac:
# de onderdelen die per processor verschillen (Java, het startprogramma en de tekenbibliotheek) worden vervangen door de officiële arm64-uitvoering.
# Gebruik (op een Mac, na ./gradlew createDistributable):  mac-arm64.sh <map van een arm64-JDK van dezelfde versie> <uitvoer.dmg>
set -euo pipefail
ARM=$1; OUT=$2; [ ! -d "$ARM/Contents/Home" ] || ARM="$ARM/Contents/Home"; cd "$(dirname "$0")/.."; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
cp -R desktop/build/compose/binaries/main/app/ServerDeck.app "$T/ServerDeck.app"; APP="$T/ServerDeck.app/Contents"
file "$ARM/bin/java" | grep -q arm64 || { echo "$ARM is geen arm64-JDK"; exit 1; }

# Java: dezelfde onderdelen als in de Intel-app
MODS=$("$APP/runtime/Contents/Home/bin/java" --list-modules 2>/dev/null | cut -d@ -f1 | paste -sd, - || true)
[ -n "$MODS" ] || MODS=$(sed -n 's/^MODULES="\(.*\)"/\1/p' "$APP/runtime/Contents/Home/release" | tr ' ' ',')
rm -rf "$APP/runtime/Contents/Home"
"$JAVA_HOME/bin/jlink" --module-path "$ARM/jmods" --add-modules "$MODS" --strip-debug --no-header-files --no-man-pages --strip-native-commands --output "$APP/runtime/Contents/Home"
[ ! -f "$APP/runtime/Contents/MacOS/libjli.dylib" ] || cp -f "$APP/runtime/Contents/Home/lib/libjli.dylib" "$APP/runtime/Contents/MacOS/libjli.dylib"

# Startprogramma
(cd "$T" && "$JAVA_HOME/bin/jmod" extract --dir jp "$ARM/jmods/jdk.jpackage.jmod"); cp -f "$T/jp/classes/jdk/jpackage/internal/resources/jpackageapplauncher" "$APP/MacOS/ServerDeck"; chmod 755 "$APP/MacOS/ServerDeck"

# Tekenbibliotheek (Skiko), dezelfde versie
JAR=$(find ~/.gradle -name 'skiko-awt-runtime-macos-arm64-*.jar' | head -1); [ -n "$JAR" ] || { echo "Skiko voor arm64 ontbreekt"; exit 1; }
rm -f "$APP"/app/libskiko-macos-x64.dylib*; unzip -o -q "$JAR" 'libskiko-macos-arm64.dylib*' -d "$APP/app"

# Er mag niets voor Intel achterblijven, en alles waar de app naar verwijst moet er zijn
machos() { find "$T/ServerDeck.app" -type f | while IFS= read -r f; do case "$(file -b "$f")" in *Mach-O*) echo "$f" ;; esac; done; }
BAD=0; while IFS= read -r f; do lipo -archs "$f" | grep -qw arm64 || { echo "nog Intel: ${f#"$T"/}"; BAD=1; }; done < <(machos)
while IFS= read -r j; do [ -f "$APP/app/$j" ] || { echo "ontbreekt: $j"; BAD=1; }; done < <(sed -n 's/^app\.classpath=\$APPDIR\///p' "$APP/app/ServerDeck.cfg")
[ $BAD = 0 ]

# Apple-chips weigeren programma's zonder handtekening. Dit is de anonieme soort, zonder betaald Apple-account; van binnen naar buiten.
xattr -cr "$T/ServerDeck.app"
while IFS= read -r f; do codesign --verify "$f" 2>/dev/null || codesign --force --sign - "$f"; done < <(machos)
codesign --force --sign - "$APP/runtime"; codesign --force --sign - "$T/ServerDeck.app"; codesign --verify --deep --strict --verbose=2 "$T/ServerDeck.app"
mkdir "$T/dmg"; mv "$T/ServerDeck.app" "$T/dmg/"; ln -s /Applications "$T/dmg/Applications"; rm -f "$OUT"
# De virusscanner van macOS houdt een net gekoppelde schijfkopie soms vast ("Resource busy"): dan opnieuw, en anders zonder te koppelen.
for i in 1 2 3; do hdiutil create -volname ServerDeck -srcfolder "$T/dmg" -fs HFS+ -format UDZO -ov "$OUT" && break; echo "poging $i mislukt"; sleep 5; done
[ -s "$OUT" ] || { hdiutil makehybrid -hfs -hfs-volume-name ServerDeck -o "$T/plat.dmg" "$T/dmg"; hdiutil convert "$T/plat.dmg" -format UDZO -ov -o "$OUT"; }
hdiutil verify "$OUT"; ls -l "$OUT"
